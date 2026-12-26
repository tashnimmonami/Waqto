package com.tashnimmonami.waqto.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.waqto
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!updated && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val result = goAsync()
        val app = context.applicationContext
        app.waqto.scope.launch {
            try {
                val options = app.waqto.settings.current()
                if (updated) app.waqto.updater.clearDownloads()
                // An update ends the running service, so tracking the user left on continues.
                if ((updated || options.resumeOnBoot) && options.requestedTracking && Permissions.usage(app)) {
                    TrackingService.requestStart(app)
                }
            } finally {
                result.finish()
            }
        }
    }
}
