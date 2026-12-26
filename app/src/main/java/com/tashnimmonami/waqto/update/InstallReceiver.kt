package com.tashnimmonami.waqto.update

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.tashnimmonami.waqto.waqto

/** Receives results from Android's package installer. It is not exported. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = context.waqto.updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                try {
                    context.startActivity(checkNotNull(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: ActivityNotFoundException) {
                    updater.installEnded("Android’s installer is unavailable on this device.")
                } catch (_: RuntimeException) {
                    updater.installEnded("Android declined to open its installer.")
                }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> updater.installEnded(null)
            PackageInstaller.STATUS_FAILURE_STORAGE -> updater.installEnded("There isn’t enough free storage for the update.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                updater.installEnded("This update can’t be installed over the current version.")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> updater.installEnded("Android or a device policy blocked the update.")
            else -> updater.installEnded("Android could not install the update.")
        }
    }
}
