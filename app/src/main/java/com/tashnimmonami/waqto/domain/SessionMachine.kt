package com.tashnimmonami.waqto.domain

import java.util.UUID

enum class EventKind { Resume, Pause, ScreenOn, ScreenOff, Lock, Unlock, Shutdown }

data class ActivityEvent(
    val at: Long,
    val kind: EventKind,
    val pkg: String = "",
    val activity: String = "",
)

data class OpenSession(
    val id: String,
    val pkg: String,
    val start: Long,
    val countsOpening: Boolean,
    val source: String,
    val origin: Long = start,
)

data class ClosedSession(val session: OpenSession, val end: Long)

class SessionMachine(
    var active: OpenSession? = null,
    var interactive: Boolean = true,
    var locked: Boolean = false,
    activity: String = "",
    pauseAt: Long? = null,
    private val eligible: (String) -> Boolean,
) {
    private data class Pause(val at: Long)

    private var topActivity = activity
    private var pending: Pause? = pauseAt?.let(::Pause)
    private var resumeWhileLocked: ActivityEvent? = null
    private val closed = mutableListOf<ClosedSession>()
    private val unlocks = mutableListOf<Long>()

    /** Activities reported as resumed and not yet paused, by package and class, with the newest last. */
    private val resumed = mutableListOf<Pair<String, String>>()
    private var uncoveredAt: Long? = null

    init {
        active?.let { if (activity.isNotEmpty() && pauseAt == null) resumed += it.pkg to activity }
    }

    fun accept(event: ActivityEvent, source: String) {
        val pause = pending
        val continuation = event.kind == EventKind.Resume && event.pkg == active?.pkg &&
            pause != null && event.at - pause.at in 0..ACTIVITY_HANDOFF_MS
        if (pause != null && event.at >= pause.at && !continuation &&
            (event.kind != EventKind.Pause || event.at - pause.at > ACTIVITY_HANDOFF_MS)
        ) {
            close(pause.at)
        }
        uncoveredAt?.let { if (event.at - it > ACTIVITY_HANDOFF_MS) returnToUncovered(it, source) }
        when (event.kind) {
            EventKind.Resume -> {
                if (!interactive) return
                if (locked) {
                    resumeWhileLocked = event
                    return
                }
                uncoveredAt = null
                resumed -= event.pkg to event.activity
                resumed += event.pkg to event.activity
                if (active?.pkg != event.pkg) {
                    close(event.at)
                    if (eligible(event.pkg)) {
                        active = OpenSession(UUID.randomUUID().toString(), event.pkg, event.at, true, source)
                    }
                }
                topActivity = event.activity
                pending = null
            }
            EventKind.Pause -> {
                val deferred = resumeWhileLocked
                if (deferred != null && deferred.pkg == event.pkg && deferred.activity == event.activity) {
                    resumeWhileLocked = null
                }
                val paused = event.pkg to event.activity
                val wasNewest = resumed.lastOrNull() == paused
                resumed -= paused
                if (wasNewest && resumed.isNotEmpty() && resumed.last().first != event.pkg) uncoveredAt = event.at
                if (active?.pkg == event.pkg && (topActivity.isEmpty() || event.activity == topActivity)) {
                    if (pending == null) pending = Pause(event.at)
                }
            }
            EventKind.ScreenOff, EventKind.Shutdown -> {
                interactive = false
                finish(event.at)
            }
            EventKind.ScreenOn -> interactive = true
            EventKind.Lock -> {
                locked = true
                finish(event.at)
            }
            EventKind.Unlock -> unlock(event.at, source)
        }
    }

    fun unlock(at: Long, source: String, countUnlock: Boolean = true) {
        if (!locked) return
        locked = false
        val resume = resumeWhileLocked
        resumeWhileLocked = null
        if (!interactive) return
        if (countUnlock) unlocks += at
        // Android can resume the uncovered activity before reporting that keyguard is hidden.
        if (resume != null) accept(resume.copy(at = at), source)
    }

    fun settle(until: Long, source: String = "live") {
        pending?.let { if (until - it.at > ACTIVITY_HANDOFF_MS) close(it.at) }
        uncoveredAt?.let { if (until - it > ACTIVITY_HANDOFF_MS) returnToUncovered(it, source) }
    }

    /**
     * An unfinished Home swipe resumes and pauses the launcher over an app that stays resumed. Android sends no new
     * event for that app, so its usage continues from when the launcher was paused.
     */
    private fun returnToUncovered(at: Long, source: String) {
        uncoveredAt = null
        val (pkg, activity) = resumed.lastOrNull() ?: return
        if (active != null || !eligible(pkg)) return
        active = OpenSession(UUID.randomUUID().toString(), pkg, at, false, source)
        topActivity = activity
    }

    fun finish(at: Long) {
        close(at)
        resumed.clear()
        uncoveredAt = null
    }

    private fun close(at: Long) {
        val end = minOf(at, pending?.at ?: at)
        active?.let { if (end > it.start) closed += ClosedSession(it, end) }
        active = null
        pending = null
        resumeWhileLocked = null
        topActivity = ""
    }

    fun carryAcross(at: Long) {
        val session = active ?: return
        if (at <= session.start || pending != null) return
        closed += ClosedSession(session, at)
        active = session.copy(start = at, countsOpening = false)
    }

    fun drainSessions() = closed.toList().also { closed.clear() }
    fun drainUnlocks() = unlocks.toList().also { unlocks.clear() }
    fun displayEnd() = pending?.at
    fun activeActivity() = topActivity

    companion object {
        const val ACTIVITY_HANDOFF_MS = 400L
    }
}

/** A recent overlap admits delayed records without applying events twice or moving sessions backwards. */
class EventCursor(start: Long) {
    var observedThrough: Long = start
        private set
    var lastApplied: Long = start
        private set
    private val recent = mutableSetOf<ActivityEvent>()

    fun queryFrom() = maxOf(0, observedThrough - OVERLAP_MS)

    fun advance(events: List<ActivityEvent>, through: Long): List<ActivityEvent> {
        val accepted = events.filter { it.at >= lastApplied && it.at <= through && recent.add(it) }
            .sortedWith(compareBy<ActivityEvent> { it.at }.thenBy {
                when (it.kind) {
                    EventKind.ScreenOn -> 0
                    EventKind.Unlock -> 1
                    EventKind.Pause -> 2
                    EventKind.Resume -> 3
                    else -> 4
                }
            })
        accepted.lastOrNull()?.let { lastApplied = it.at }
        observedThrough = maxOf(observedThrough, through)
        recent.removeAll { it.at < queryFrom() }
        return accepted
    }

    companion object {
        const val OVERLAP_MS = 3_000L
    }
}
