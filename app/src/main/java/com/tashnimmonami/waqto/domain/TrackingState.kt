package com.tashnimmonami.waqto.domain

enum class TrackingStatus { Stopped, Starting, Active, Paused, Interrupted }

data class TrackingState(
    val status: TrackingStatus = TrackingStatus.Stopped,
    val active: OpenSession? = null,
    val clock: ClockSample? = null,
    val pausedAt: Long? = null,
    val persistedAppToday: Long = 0,
    val persistedDay: Long = Long.MIN_VALUE,
    val timerOnScreen: Boolean = false,
    val lastEvent: Long? = null,
    val problem: String? = null,
) {
    fun liveEnd(elapsed: Long): Long? =
        pausedAt ?: clock?.projectedWall(elapsed)

    fun currentMillis(elapsed: Long): Long =
        active?.let { (liveEnd(elapsed)?.minus(it.origin) ?: 0L).coerceAtLeast(0L) } ?: 0

    fun activeMillisSince(start: Long, elapsed: Long): Long =
        active?.let { (liveEnd(elapsed)?.minus(maxOf(it.start, start)) ?: 0L).coerceAtLeast(0L) } ?: 0
}
