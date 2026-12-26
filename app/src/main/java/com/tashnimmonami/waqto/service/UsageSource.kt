package com.tashnimmonami.waqto.service

import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import com.tashnimmonami.waqto.domain.ActivityEvent
import com.tashnimmonami.waqto.domain.EventKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class UsageSource(context: Context) {
    private val manager = context.getSystemService(UsageStatsManager::class.java)
    suspend fun read(from: Long, through: Long): List<ActivityEvent> = withContext(Dispatchers.IO) {
        if (from > through) return@withContext emptyList()
        val events = if (Build.VERSION.SDK_INT >= 35) {
            val query = UsageEventsQuery.Builder(from, through + 1).setEventTypes(
                UsageEvents.Event.ACTIVITY_RESUMED, UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.SCREEN_INTERACTIVE, UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.KEYGUARD_HIDDEN,
                UsageEvents.Event.DEVICE_SHUTDOWN,
            ).build()
            manager.queryEvents(query)
        } else {
            manager.queryEvents(from, through + 1)
        } ?: return@withContext emptyList()

        val event = UsageEvents.Event()
        buildList {
            while (events.getNextEvent(event)) {
                val kind = when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> EventKind.Resume
                    UsageEvents.Event.ACTIVITY_PAUSED -> EventKind.Pause
                    UsageEvents.Event.SCREEN_INTERACTIVE -> EventKind.ScreenOn
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> EventKind.ScreenOff
                    UsageEvents.Event.KEYGUARD_SHOWN -> EventKind.Lock
                    UsageEvents.Event.KEYGUARD_HIDDEN -> EventKind.Unlock
                    UsageEvents.Event.DEVICE_SHUTDOWN -> EventKind.Shutdown
                    else -> continue
                }
                add(ActivityEvent(event.timeStamp, kind, event.packageName.orEmpty(), event.className.orEmpty()))
            }
        }
    }
}
