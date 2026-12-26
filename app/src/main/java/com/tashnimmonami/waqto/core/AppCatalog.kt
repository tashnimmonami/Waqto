package com.tashnimmonami.waqto.core

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AppIdentity(val pkg: String, val label: String, val game: Boolean = false)

class AppCatalog(private val context: Context) {
    private val pm = context.packageManager
    val lowRam = context.getSystemService(ActivityManager::class.java).isLowRamDevice
    @Volatile private var pressureUntil = 0L
    /** Expires on its own, because Android does not report when memory pressure ends. */
    val underMemoryPressure get() = SystemClock.elapsedRealtime() < pressureUntil
    private val labels = LruCache<String, AppIdentity>(96)
    private val icons = object : LruCache<String, Bitmap>(if (lowRam) 180_000 else 420_000) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    suspend fun identity(pkg: String): AppIdentity = withContext(Dispatchers.IO) {
        labels.get(pkg) ?: lookup(pkg).also { labels.put(pkg, it) }
    }

    private fun lookup(pkg: String): AppIdentity = try {
        val app = pm.getApplicationInfo(pkg, 0)
        AppIdentity(pkg, pm.getApplicationLabel(app).toString(), app.category == ApplicationInfo.CATEGORY_GAME)
    } catch (_: PackageManager.NameNotFoundException) {
        AppIdentity(pkg, pkg)
    }

    suspend fun installed(): List<AppIdentity> = withContext(Dispatchers.IO) {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
            .map { lookup(it.activityInfo.packageName) }
            .filter { it.pkg != context.packageName }
            .sortedBy { it.label.lowercase() }
    }

    suspend fun launcherPackages(): Set<String> = withContext(Dispatchers.IO) {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            // Settings declares a negative-priority fallback home, which is not a launcher.
            .filter { it.priority >= 0 }
            .mapTo(mutableSetOf()) { it.activityInfo.packageName }
    }

    suspend fun icon(pkg: String): Bitmap? = withContext(Dispatchers.IO) {
        if (underMemoryPressure) return@withContext null
        try {
            icons.get(pkg) ?: pm.getApplicationIcon(pkg).let { drawable: Drawable ->
                drawable.toBitmap(72, 72).also { icons.put(pkg, it) }
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: OutOfMemoryError) {
            icons.evictAll()
            markMemoryPressure()
            null
        }
    }

    @Suppress("DEPRECATION") // Older Android versions still dispatch running-memory trim levels.
    fun trim(level: Int) {
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            icons.trimToSize(icons.maxSize() / 2)
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            markMemoryPressure()
            icons.evictAll()
            labels.evictAll()
        }
    }

    fun foreground() {
        pressureUntil = 0L
    }

    private fun markMemoryPressure() {
        pressureUntil = SystemClock.elapsedRealtime() + PRESSURE_MS
    }

    private companion object {
        const val PRESSURE_MS = 5 * 60_000L
    }
}
