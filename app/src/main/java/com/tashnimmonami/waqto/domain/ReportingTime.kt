package com.tashnimmonami.waqto.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class ReportingTime(val zone: ZoneId, val resetMinute: Int) {
    fun dayAt(time: Long): LocalDate {
        val localDay = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        return if (time < startOf(localDay)) localDay.minusDays(1) else localDay
    }

    fun startOf(day: LocalDate): Long =
        day.atTime(resetMinute / 60, resetMinute % 60).atZone(zone).toInstant().toEpochMilli()

    fun split(start: Long, end: Long): Sequence<DaySlice> = sequence {
        var cursor = start
        while (cursor < end) {
            val day = dayAt(cursor)
            val next = minOf(end, startOf(day.plusDays(1)))
            check(next > cursor)
            yield(DaySlice(day.toEpochDay(), cursor, next))
            cursor = next
        }
    }

    fun hourly(day: LocalDate, spans: List<Pair<Long, Long>>): LongArray {
        val start = startOf(day)
        val end = startOf(day.plusDays(1))
        val hour = 3_600_000L
        val bins = LongArray(((end - start + hour - 1) / hour).toInt())
        for ((from, to) in spans) {
            var cursor = maxOf(start, from)
            while (cursor < minOf(end, to)) {
                val bin = ((cursor - start) / hour).toInt()
                val next = minOf(end, to, start + (bin + 1) * hour)
                bins[bin] += next - cursor
                cursor = next
            }
        }
        return bins
    }
}

data class DaySlice(val day: Long, val start: Long, val end: Long)

data class ClockSample(val wall: Long, val elapsed: Long) {
    fun projectedWall(nowElapsed: Long) = wall + (nowElapsed - elapsed).coerceAtLeast(0)
    fun jumpsFrom(previous: ClockSample): Boolean =
        kotlin.math.abs(wall - previous.projectedWall(elapsed)) > 2_000
}

fun durationText(ms: Long): String {
    val minutes = ms.coerceAtLeast(0) / 60_000
    val seconds = ms.coerceAtLeast(0) / 1_000
    return when {
        minutes >= 60 -> "${minutes / 60}h ${minutes % 60}m"
        minutes > 0 -> "${minutes}m"
        seconds > 0 -> "${seconds}s"
        else -> "0m"
    }
}
