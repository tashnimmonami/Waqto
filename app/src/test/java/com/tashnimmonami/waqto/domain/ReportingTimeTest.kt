package com.tashnimmonami.waqto.domain

import com.tashnimmonami.waqto.data.TimerFormat
import com.tashnimmonami.waqto.service.timerText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportingTimeTest {
    @Test
    fun aSessionSplitsAtMidnightAndKeepsItsFullDuration() {
        val reporting = ReportingTime(ZoneId.of("UTC"), 0)
        val start = timestamp("2026-12-26T23:55:00Z")
        val end = timestamp("2026-12-27T00:10:00Z")
        val parts = reporting.split(start, end).toList()
        assertEquals(listOf(5L, 10L), parts.map { (it.end - it.start) / 60_000 })
        assertEquals(end - start, parts.sumOf { it.end - it.start })
        assertEquals(parts[0].end, parts[1].start)
    }

    @Test
    fun earlyMorningBelongsToPriorReportingDayWithCustomReset() {
        val reporting = ReportingTime(ZoneId.of("Asia/Kolkata"), 4 * 60 + 30)
        assertEquals(LocalDate.parse("2026-12-25"), reporting.dayAt(timestamp("2026-12-25T22:59:59Z")))
        assertEquals(LocalDate.parse("2026-12-26"), reporting.dayAt(timestamp("2026-12-25T23:00:00Z")))
    }

    @Test
    fun daylightSavingDaysHaveTwentyThreeOrTwentyFiveRealHours() {
        val reporting = ReportingTime(ZoneId.of("America/New_York"), 0)
        for ((date, hours) in listOf("2026-03-08" to 23, "2026-11-01" to 25)) {
            val day = LocalDate.parse(date)
            val start = reporting.startOf(day)
            val end = reporting.startOf(day.plusDays(1))
            val buckets = reporting.hourly(day, listOf(start to end))
            assertEquals(hours, buckets.size)
            assertEquals(hours * 3_600_000L, buckets.sum())
        }
    }

    @Test
    fun elapsedClockDetectsManualWallClockChanges() {
        val start = ClockSample(50_000, 10_000)
        assertFalse(ClockSample(56_000, 16_000).jumpsFrom(start))
        assertTrue(ClockSample(44_000, 16_000).jumpsFrom(start))
        assertEquals(58_000L, start.projectedWall(18_000))
    }

    @Test
    fun timerFormatsTwoAndThreeFieldDurations() {
        assertEquals("00:01", timerText(1_400, TimerFormat.Automatic))
        assertEquals("59:59", timerText(3_599_999, TimerFormat.Automatic))
        assertEquals("01:00:00", timerText(3_600_000, TimerFormat.Automatic))
        assertEquals("60:00", timerText(3_600_000, TimerFormat.Minutes))
        assertEquals("00:00:00", timerText(-10, TimerFormat.Hours))
    }

    private fun timestamp(value: String) = Instant.parse(value).toEpochMilli()
}
