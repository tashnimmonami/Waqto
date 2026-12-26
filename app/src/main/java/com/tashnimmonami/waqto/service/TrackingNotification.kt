package com.tashnimmonami.waqto.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.ui.MainActivity

class TrackingNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(TRACKING_CHANNEL, "Screen-time tracking", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(GOAL_CHANNEL, "Usage reminders", NotificationManager.IMPORTANCE_DEFAULT),
        ))
    }

    fun tracking(paused: Boolean, timerShown: Boolean): Notification =
        NotificationCompat.Builder(context, TRACKING_CHANNEL)
            .setSmallIcon(R.drawable.ic_clock)
            .setContentTitle("Waqto")
            .setContentText(if (paused) "Screen-time tracking is paused." else "Screen-time tracking is active.")
            .setContentIntent(open())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_clock, if (paused) "Resume" else "Pause",
                action(if (paused) TrackingService.RESUME else TrackingService.PAUSE, 1))
            .addAction(R.drawable.ic_clock, if (timerShown) "Hide timer" else "Show timer",
                action(TrackingService.TOGGLE_TIMER, 2))
            .addAction(R.drawable.ic_clock, "Stop", action(TrackingService.STOP, 3))
            .build()

    fun update(paused: Boolean, timerShown: Boolean) {
        manager.notify(ID, tracking(paused, timerShown))
    }

    fun reminder(id: Int, message: String) {
        manager.notify(id, NotificationCompat.Builder(context, GOAL_CHANNEL)
            .setSmallIcon(R.drawable.ic_clock)
            .setContentTitle("Waqto reminder")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setAutoCancel(true)
            .setContentIntent(open())
            .build())
    }

    private fun open() = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(action: String, code: Int) = PendingIntent.getService(
        context, code, Intent(context, TrackingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val ID = 21
        private const val TRACKING_CHANNEL = "tracking"
        private const val GOAL_CHANNEL = "reminders"
    }
}
