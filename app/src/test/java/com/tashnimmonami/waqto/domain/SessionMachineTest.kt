package com.tashnimmonami.waqto.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMachineTest {
    @Test
    fun measuresOneSecondThirtySecondsAndSeveralMinutes() {
        val machine = SessionMachine(eligible = { true })
        machine.send(1_000, EventKind.Resume, "short")
        machine.send(2_000, EventKind.Resume, "medium")
        machine.send(32_000, EventKind.Resume, "long")
        machine.send(212_000, EventKind.Pause, "long")
        machine.settle(213_000)
        val sessions = machine.drainSessions()
        assertEquals(listOf(1_000L, 30_000L, 180_000L), sessions.map { it.end - it.session.start })
        assertTrue(sessions.all { it.session.countsOpening })
    }

    @Test
    fun samePackageActivityHandoffAndStalePausesDoNotOpenTwice() {
        val machine = SessionMachine(eligible = { true })
        machine.send(1_000, EventKind.Resume, "app", "One")
        machine.send(1_300, EventKind.Pause, "app", "One")
        machine.send(1_450, EventKind.Resume, "app", "Two")
        machine.send(2_000, EventKind.Pause, "app", "One")
        machine.settle(2_500)
        assertNotNull(machine.active)
        assertTrue(machine.drainSessions().isEmpty())
        machine.send(3_000, EventKind.Pause, "app", "Two")
        machine.settle(3_500)
        val session = machine.drainSessions().single()
        assertEquals(1_000L, session.session.start)
        assertEquals(3_000L, session.end)
    }

    @Test
    fun rapidAppSwitchesChooseOneForegroundAndDoNotOverlap() {
        val machine = SessionMachine(eligible = { true })
        machine.send(10, EventKind.Resume, "a")
        machine.send(20, EventKind.Resume, "b")
        machine.send(25, EventKind.Pause, "a")
        machine.send(30, EventKind.Resume, "a")
        machine.send(40, EventKind.Resume, "b")
        machine.finish(60)
        val rows = machine.drainSessions()
        assertEquals(listOf("a", "b", "a", "b"), rows.map { it.session.pkg })
        assertEquals(listOf(10L, 10L, 10L, 20L), rows.map { it.end - it.session.start })
        assertTrue(rows.zipWithNext().all { (left, right) -> left.end <= right.session.start })
    }

    @Test
    fun unfinishedHomeSwipeReturnsToTheAppThatStayedResumed() {
        val machine = SessionMachine(eligible = { it != "launcher" })
        machine.send(100_000, EventKind.Resume, "app", "Main")
        machine.send(160_000, EventKind.Resume, "launcher", "Home")
        machine.send(161_000, EventKind.Pause, "launcher", "Home")
        machine.settle(161_300)
        assertNull(machine.active)
        machine.settle(161_500)
        assertEquals("app", machine.active?.pkg)
        assertEquals(161_000L, machine.active?.start)
        assertEquals(false, machine.active?.countsOpening)

        machine.send(170_000, EventKind.Resume, "launcher", "Home")
        machine.send(171_000, EventKind.Pause, "launcher", "Home")
        machine.send(180_000, EventKind.Pause, "app", "Main")
        machine.settle(181_000)
        assertNull(machine.active)
        assertEquals(listOf(60_000L, 9_000L, 9_000L), machine.drainSessions().map { it.end - it.session.start })
    }

    @Test
    fun finishedHomeSwipeAndAppSwitchDoNotReturnToTheOldApp() {
        val machine = SessionMachine(eligible = { it != "launcher" })
        machine.send(1_000, EventKind.Resume, "app", "Main")
        machine.send(5_000, EventKind.Resume, "launcher", "Home")
        machine.send(5_600, EventKind.Pause, "app", "Main")
        machine.send(9_000, EventKind.Pause, "launcher", "Home")
        machine.settle(10_000)
        assertNull(machine.active)

        machine.send(11_000, EventKind.Resume, "app", "Main")
        machine.send(15_000, EventKind.Resume, "launcher", "Home")
        machine.send(16_000, EventKind.Pause, "launcher", "Home")
        machine.send(16_200, EventKind.Resume, "other", "Main")
        machine.settle(17_000)
        assertEquals("other", machine.active?.pkg)
        assertEquals(listOf("app", "app"), machine.drainSessions().map { it.session.pkg })
    }

    @Test
    fun turningTheScreenOffForgetsTheCoveredApp() {
        val machine = SessionMachine(eligible = { it != "launcher" })
        machine.send(1_000, EventKind.Resume, "app", "Main")
        machine.send(5_000, EventKind.Resume, "launcher", "Home")
        machine.send(6_000, EventKind.Pause, "launcher", "Home")
        machine.send(6_100, EventKind.ScreenOff)
        machine.send(9_000, EventKind.ScreenOn)
        machine.settle(10_000)
        assertNull(machine.active)
        assertEquals(4_000L, machine.drainSessions().single().let { it.end - it.session.start })
    }

    @Test
    fun ignoredSurfacesEndRecordingWithoutCreatingSessions() {
        val machine = SessionMachine(eligible = { it == "app" })
        machine.send(50, EventKind.Resume, "app")
        machine.send(70, EventKind.Resume, "launcher")
        machine.send(90, EventKind.Resume, "excluded")
        assertNull(machine.active)
        assertEquals("app", machine.drainSessions().single().session.pkg)
    }

    @Test
    fun lockAndScreenOffCloseUsageAndCountUnlockOnlyOnce() {
        val machine = SessionMachine(eligible = { true })
        machine.send(100, EventKind.Resume, "app")
        machine.send(200, EventKind.ScreenOff)
        machine.send(205, EventKind.Lock)
        machine.send(400, EventKind.Resume, "app")
        assertNull(machine.active)
        assertFalse(machine.interactive)
        machine.send(900, EventKind.ScreenOn)
        machine.send(920, EventKind.Unlock)
        machine.send(920, EventKind.Unlock)
        machine.send(930, EventKind.Resume, "app")
        assertEquals(930L, machine.active?.start)
        assertEquals(200L, machine.drainSessions().single().end)
        assertEquals(listOf(920L), machine.drainUnlocks())
    }

    @Test
    fun appResumedBeforeKeyguardDismissalStartsAtUnlock() {
        val machine = SessionMachine(eligible = { it == "app" })
        machine.send(100, EventKind.Resume, "app", "Main")
        machine.send(200, EventKind.ScreenOff)
        machine.send(210, EventKind.Lock)
        machine.send(900, EventKind.ScreenOn)
        machine.send(910, EventKind.Resume, "app", "Main")
        assertNull(machine.active)

        machine.send(950, EventKind.Unlock)

        assertEquals(950L, machine.active?.start)
        assertEquals(200L, machine.drainSessions().single().end)
        assertEquals(listOf(950L), machine.drainUnlocks())
    }

    @Test
    fun appPausedWhileLockedIsNotRestoredAtUnlock() {
        val machine = SessionMachine(eligible = { true })
        machine.send(210, EventKind.Lock)
        machine.send(910, EventKind.Resume, "app", "Main")
        machine.send(930, EventKind.Pause, "app", "Main")
        machine.send(950, EventKind.Unlock)

        assertNull(machine.active)
        assertTrue(machine.drainSessions().isEmpty())
    }

    @Test
    fun checkpointRestoresPendingPauseAndClosesAtItsOriginalTime() {
        val original = SessionMachine(eligible = { true })
        original.send(100, EventKind.Resume, "app", "Activity")
        original.send(240, EventKind.Pause, "app", "Activity")
        val restored = SessionMachine(original.active, original.interactive, original.locked,
            original.activeActivity(), original.displayEnd(), eligible = { true })
        restored.settle(1_000)
        assertEquals(240L, restored.drainSessions().single().end)
    }

    @Test
    fun reportingBoundaryKeepsSessionOriginAndDoesNotCountAnOpeningAgain() {
        val machine = SessionMachine(eligible = { true })
        machine.send(1_000, EventKind.Resume, "app")
        machine.carryAcross(2_000)
        val first = machine.drainSessions().single()
        val active = checkNotNull(machine.active)
        assertEquals(first.session.id, active.id)
        assertEquals(1_000L, active.origin)
        assertEquals(2_000L, active.start)
        assertFalse(active.countsOpening)
        val live = TrackingState(active = active, clock = ClockSample(2_100, 5_000))
        assertEquals(1_400L, live.currentMillis(5_300))
        assertEquals(400L, live.activeMillisSince(2_000, 5_300))
    }

    @Test
    fun closingBeforeStartCannotCreateNegativeDuration() {
        val machine = SessionMachine(eligible = { true })
        machine.send(100, EventKind.Resume, "app")
        machine.finish(20)
        assertTrue(machine.drainSessions().isEmpty())
    }

    @Test
    fun overlapDeduplicatesAndAdmitsDelayedEventsInOrder() {
        val cursor = EventCursor(1_000)
        val first = ActivityEvent(1_500, EventKind.Resume, "a")
        val late = ActivityEvent(1_900, EventKind.Pause, "a")
        val next = ActivityEvent(2_100, EventKind.Resume, "b")
        assertEquals(listOf(first), cursor.advance(listOf(first, first), 2_000))
        assertEquals(listOf(late, next), cursor.advance(listOf(next, late, first), 2_500))
        assertEquals(emptyList<ActivityEvent>(), cursor.advance(listOf(first, late, next), 3_000))
    }

    @Test
    fun noEventBeforeConsentIsAccepted() {
        val cursor = EventCursor(10_000)
        val earlier = ActivityEvent(9_999, EventKind.Resume, "app")
        val later = ActivityEvent(10_000, EventKind.Resume, "app")
        assertEquals(listOf(later), cursor.advance(listOf(earlier, later), 12_000))
    }

    private fun SessionMachine.send(at: Long, kind: EventKind, pkg: String = "", activity: String = "") {
        accept(ActivityEvent(at, kind, pkg, activity), "live")
    }
}
