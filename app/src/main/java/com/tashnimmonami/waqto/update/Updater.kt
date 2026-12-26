package com.tashnimmonami.waqto.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import com.tashnimmonami.waqto.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data object NoRelease : UpdateState
    data class Available(val release: Release) : UpdateState
    data class Downloading(val release: Release, val percent: Int) : UpdateState
    data class Ready(val release: Release, val file: File, val startInstall: Boolean) : UpdateState
    data class Installing(val release: Release) : UpdateState
    data class Failed(val message: String) : UpdateState
}

/** Contacts GitHub only when the user checks for or downloads an update. No usage data is sent. */
class Updater(
    private val context: Context,
    private val scope: CoroutineScope,
    private val feed: String = BuildConfig.RELEASE_FEED,
) {
    private val folder = File(context.cacheDir, "updates")
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutableState.asStateFlow()

    fun check() = work(UpdateState.Checking) {
        val connection = open(feed)
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        val release = connection.use {
            when (it.responseCode) {
                HttpURLConnection.HTTP_OK -> Release.parse(it.inputStream.bufferedReader().use { body -> body.readLimited() })
                HttpURLConnection.HTTP_NOT_FOUND -> null
                HttpURLConnection.HTTP_FORBIDDEN, 429 -> throw UpdateException("GitHub is limiting requests. Try again in an hour.")
                else -> throw UpdateException("GitHub returned an error (${it.responseCode}). Try again later.")
            }
        }
        when {
            release == null -> UpdateState.NoRelease
            Release.isNewer(release.version, BuildConfig.VERSION_NAME) -> UpdateState.Available(release)
            else -> UpdateState.UpToDate
        }
    }

    fun download(release: Release) = work(UpdateState.Downloading(release, 0)) {
        val target = File(folder, "waqto-update.apk")
        folder.mkdirs()
        if (release.size !in 1..MAX_APK_BYTES) throw UpdateException("The update has an unexpected size.")
        if (!target.exists() || !matches(target, release)) {
            target.delete()
            open(release.apkUrl).use { connection ->
                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    throw UpdateException("The update could not be downloaded (${connection.responseCode}).")
                }
                connection.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            scope.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > release.size) throw UpdateException("The download is larger than expected.")
                            output.write(buffer, 0, count)
                            mutableState.value = UpdateState.Downloading(release, (total * 100 / release.size).toInt())
                        }
                    }
                }
            }
        }
        try {
            if (!matches(target, release)) throw UpdateException("The download is incomplete or damaged. Try again.")
            verifyPackage(target)
        } catch (error: UpdateException) {
            target.delete()
            throw error
        }
        UpdateState.Ready(release, target, startInstall = true)
    }

    /** Android shows its own confirmation and rejects an APK signed by anyone else. */
    fun install(ready: UpdateState.Ready) = work(UpdateState.Installing(ready.release)) {
        val installer = context.packageManager.packageInstaller
        val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(ready.file.length())
        }
        val id = installer.createSession(parameters)
        installer.openSession(id).use { session ->
            session.openWrite("waqto", 0, ready.file.length()).use { output ->
                ready.file.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            // The installer adds its result to this explicit intent, so it has to be mutable.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
        }
        UpdateState.Installing(ready.release)
    }

    internal fun installEnded(message: String?) {
        val installing = mutableState.value as? UpdateState.Installing
        val file = File(folder, "waqto-update.apk")
        mutableState.value = when {
            message != null -> UpdateState.Failed(message)
            installing != null && file.exists() -> UpdateState.Ready(installing.release, file, startInstall = false)
            else -> UpdateState.Idle
        }
    }

    fun installStarted(ready: UpdateState.Ready) {
        mutableState.compareAndSet(ready, ready.copy(startInstall = false))
    }

    fun clearDownloads() {
        folder.deleteRecursively()
    }

    private fun work(start: UpdateState, action: suspend () -> UpdateState) {
        val before = mutableState.value
        if (before is UpdateState.Checking || before is UpdateState.Downloading || before is UpdateState.Installing) return
        mutableState.value = start
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    action()
                } catch (error: UpdateException) {
                    UpdateState.Failed(error.message.orEmpty())
                } catch (_: JSONException) {
                    UpdateState.Failed("The release information could not be read.")
                } catch (_: IOException) {
                    UpdateState.Failed("Waqto could not finish. Check your internet connection and free storage, then try again.")
                } catch (_: RuntimeException) {
                    UpdateState.Failed("Android could not start the update.")
                }
            }
            // A fast installer response can arrive first and must not be replaced.
            mutableState.compareAndSet(mutableState.value.takeIf { it.javaClass == start.javaClass } ?: return@launch, result)
        }
    }

    private fun open(address: String): HttpURLConnection {
        val url = URL(address)
        if (url.protocol != "https" && !BuildConfig.DEBUG) throw UpdateException("The update address is not secure.")
        return (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "Waqto")
        }
    }

    private inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
        block(this)
    } finally {
        disconnect()
    }

    private fun java.io.Reader.readLimited(): String {
        val text = StringBuilder()
        val buffer = CharArray(8_192)
        while (true) {
            val count = read(buffer)
            if (count < 0) return text.toString()
            text.appendRange(buffer, 0, count)
            if (text.length > MAX_FEED_CHARS) throw UpdateException("The release information is too large.")
        }
    }

    private fun matches(file: File, release: Release): Boolean {
        if (file.length() != release.size) return false
        val expected = release.sha256 ?: return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex() == expected
    }

    /** Gives a clear reason before Android would refuse the file. */
    @Suppress("DEPRECATION") // The replacement flags type needs API 33.
    private fun verifyPackage(file: File) {
        val manager = context.packageManager
        val update = manager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw UpdateException("The download is not a valid Android app.")
        val installed = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        if (update.packageName != context.packageName) throw UpdateException("The download is a different app, so it was removed.")
        if (update.longVersionCode <= installed.longVersionCode) {
            throw UpdateException("The published file is not newer than the installed version.")
        }
        val trusted = installed.signers()
        val offered = update.signers()
        if (trusted.isNotEmpty() && offered.isNotEmpty() && trusted.none(offered::contains)) {
            throw UpdateException("The update is signed with a different key, so Android can’t install it over this version.")
        }
    }

    private fun PackageInfo.signers(): Set<String> {
        val info = signingInfo ?: return emptySet()
        val signatures = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        return signatures.orEmpty().mapTo(mutableSetOf()) { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex() }
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private class UpdateException(message: String) : Exception(message)

    private companion object {
        const val MAX_APK_BYTES = 100L * 1024 * 1024
        const val MAX_FEED_CHARS = 1024 * 1024
    }
}
