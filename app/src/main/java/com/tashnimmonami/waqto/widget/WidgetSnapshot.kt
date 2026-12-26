package com.tashnimmonami.waqto.widget

import android.content.Context
import android.graphics.Bitmap
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.waqto
import java.time.Instant
import kotlinx.coroutines.flow.first

internal data class WidgetApp(val name: String, val duration: Long, val icon: Bitmap?)

/** Recorded usage for the current reporting day. A session in progress appears once it ends. */
internal data class WidgetSnapshot(
    val total: Long,
    val yesterday: Long?,
    val openings: Long,
    val unlocks: Long,
    val goal: Long,
    val hours: List<WidgetHour>,
    val apps: List<WidgetApp>,
    val status: TrackingStatus,
    val accent: Int,
) {
    companion object {
        const val MAX_APPS = 6

        suspend fun load(context: Context): WidgetSnapshot {
            val graph = context.waqto
            val dao = graph.repository.dao
            val options = graph.settings.current()
            val reporting = options.reporting()
            val today = reporting.dayAt(System.currentTimeMillis())
            val day = today.toEpochDay()
            val start = reporting.startOf(today)
            val days = dao.observeDays(day - 1, day).first()
            val hours = dao.observeHours(day, start, reporting.startOf(today.plusDays(1)), null).first().map {
                val local = Instant.ofEpochMilli(start + it.slot * 3_600_000L).atZone(reporting.zone)
                WidgetHour(local.hour * 60 + local.minute, it.total)
            }
            val apps = dao.observeApps(day, day).first().take(MAX_APPS).map {
                WidgetApp(it.label?.ifBlank { null } ?: graph.catalog.identity(it.pkg).label, it.duration, graph.catalog.icon(it.pkg))
            }
            val current = days.find { it.day == day }
            return WidgetSnapshot(
                total = current?.duration ?: 0,
                yesterday = days.find { it.day == day - 1 }?.duration,
                openings = current?.openings ?: 0,
                unlocks = dao.observeUnlocks(day, day).first().firstOrNull()?.count ?: 0,
                goal = (dao.goal()?.minutes ?: 0) * 60_000L,
                hours = hours,
                apps = apps,
                status = graph.state.value.status,
                accent = AccentColors.readableOn(options.accentColor, context.getColor(R.color.widget_card)),
            )
        }
    }
}
