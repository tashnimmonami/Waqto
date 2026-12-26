package com.tashnimmonami.waqto.service

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.data.AppRule
import com.tashnimmonami.waqto.data.Checkpoint
import com.tashnimmonami.waqto.data.Options
import com.tashnimmonami.waqto.domain.ActivityEvent
import com.tashnimmonami.waqto.domain.ClockSample
import com.tashnimmonami.waqto.domain.EventCursor
import com.tashnimmonami.waqto.domain.EventKind
import com.tashnimmonami.waqto.domain.OpenSession
import com.tashnimmonami.waqto.domain.ReportingTime
import com.tashnimmonami.waqto.domain.SessionMachine
import com.tashnimmonami.waqto.domain.TrackingState
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.waqto
import java.time.ZoneId
import kotlinx.coroutines.sync.withLock

class TrackingEngine(private val context: Context) {
    private val graph = context.waqto
    private val repository = graph.repository
    private val dao = repository.dao
    private val source = UsageSource(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private lateinit var machine: SessionMachine
    private lateinit var cursor: EventCursor
    private lateinit var reporting: ReportingTime
    private lateinit var previous: ClockSample
    private lateinit var liveClock: ClockSample
    private var rules = emptyMap<String, AppRule>()
    private var launchers = emptySet<String>()
    private var revision = 0L
    private var lastWrite = 0L
    private var lastRetainedDay: Long? = null
    private var lastRetention = 0
    private var lastEvent: Long? = null
    private var totalPkg: String? = null
    private var totalDay = Long.MIN_VALUE
    private var total = 0L
    private var lastTotalRevision = -1L
    private var paused = false
    private var lastOpportunityWall = 0L

    val screenInteractive get() = power.isInteractive && !keyguard.isKeyguardLocked
    val powerSaver get() = power.isPowerSaveMode
    val isPaused get() = paused

    suspend fun initialize(options: Options, history: Boolean) = repository.writer.withLock {
        rules = dao.rules().associateBy(AppRule::pkg)
        launchers = graph.catalog.launcherPackages()
        revision = repository.revision.value
        reporting = options.reporting()
        val now = sample()
        previous = now
        liveClock = now
        val checkpoint = dao.checkpoint()
        val recover = checkpoint?.enabled == true && boot >= 0 && checkpoint.bootCount == boot &&
            now.elapsed - checkpoint.elapsed in 0..RECOVERY_WINDOW &&
            !now.jumpsFrom(ClockSample(checkpoint.observed, checkpoint.elapsed))
        if (recover) {
            val storedReporting = storedReporting(checkpoint)
            machine = restore(checkpoint)
            cursor = EventCursor(checkpoint.cursor)
            if (storedReporting != reporting) {
                previous = ClockSample(checkpoint.observed, checkpoint.elapsed)
                reporting = storedReporting
            }
        } else {
            if (checkpoint?.enabled == true && checkpoint.activeId != null && checkpoint.activePkg != null) {
                val interrupted = restore(checkpoint)
                interrupted.finish(checkpoint.observed)
                repository.record(interrupted.drainSessions(), emptyList(), storedReporting(checkpoint), null)
            }
            val floor = if (history) maxOf(checkpoint?.cursor ?: 0L, now.wall - HISTORY_WINDOW) else now.wall
            cursor = EventCursor(floor.coerceAtMost(now.wall))
            machine = SessionMachine(
                interactive = history || power.isInteractive,
                locked = !history && keyguard.isKeyguardLocked,
                eligible = ::eligible,
            )
            if (history) {
                var from = floor
                while (from < now.wall) {
                    val through = minOf(now.wall, from + HISTORY_QUERY_WINDOW)
                    replay(from, through, "android_history")
                    from = through + 1
                }
            } else {
                seedForeground(now, countOpening = true)
            }
        }
        lastOpportunityWall = now.wall
        checkpoint(now, force = true)
    }

    suspend fun poll(options: Options, screenSignal: String? = null): TrackingState = repository.writer.withLock {
        val now = sample()
        if (paused) return@withLock publish(now, TrackingStatus.Paused)
        if (!Permissions.usage(context)) {
            resetIfErased(now)
            machine.finish(lastOpportunityWall)
            checkpoint(now, force = true, enabled = false)
            return@withLock publish(now, TrackingStatus.Interrupted, "Usage access was revoked.")
        }
        resetIfErased(now)
        val nextReporting = options.reporting()
        if (now.jumpsFrom(previous)) {
            val end = previous.projectedWall(now.elapsed).coerceAtMost(previous.wall + 15_000)
            val active = machine.active?.takeIf { screenInteractive && machine.displayEnd() == null }
            val activity = machine.activeActivity()
            machine.finish(end)
            checkpoint(previous.copy(wall = end), force = true)
            cursor = EventCursor(now.wall)
            liveClock = now
            machine = SessionMachine(
                active = active?.copy(start = now.wall, origin = now.wall - (end - active.origin).coerceAtLeast(0),
                    countsOpening = false),
                interactive = power.isInteractive, locked = keyguard.isKeyguardLocked, activity = activity,
                eligible = ::eligible,
            )
        } else if (nextReporting != reporting) {
            machine.carryAcross(now.wall)
            checkpoint(now, force = true)
        }
        reporting = nextReporting
        previous = now

        val hardwareInteractive = power.isInteractive
        val hardwareLocked = keyguard.isKeyguardLocked
        val through = if (screenSignal != null || !hardwareInteractive || hardwareLocked) now.wall else now.wall - EVENT_DELAY
        replay(cursor.queryFrom(), through, "live")
        if (hardwareInteractive && !machine.interactive) {
            machine.accept(ActivityEvent(now.wall, EventKind.ScreenOn), "live")
        }
        if (hardwareLocked && !machine.locked) {
            machine.accept(ActivityEvent(now.wall, EventKind.Lock), "live")
        }
        if (!hardwareInteractive && machine.interactive) {
            machine.accept(ActivityEvent(now.wall, EventKind.ScreenOff), "live")
        }
        if (!hardwareLocked && machine.locked && hardwareInteractive) {
            if (screenSignal == android.content.Intent.ACTION_USER_PRESENT) {
                machine.accept(ActivityEvent(now.wall, EventKind.Unlock), "live")
            } else if (screenSignal == android.content.Intent.ACTION_SCREEN_ON &&
                context.getSystemService(KeyguardManager::class.java).isKeyguardSecure.not()
            ) {
                machine.unlock(now.wall, "live", countUnlock = false)
            }
        }
        machine.active?.let { if (!eligible(it.pkg)) machine.finish(now.wall) }
        lastOpportunityWall = now.wall
        val currentDay = reporting.dayAt(now.wall)
        machine.carryAcross(reporting.startOf(currentDay))
        checkpoint(now, force = screenSignal != null)
        val day = currentDay.toEpochDay()
        if (lastRetainedDay != day || lastRetention != options.retention) {
            if (options.retention > 0) repository.retainFrom(day - options.retention + 1)
            dao.pruneReminders(day - 7, day + 1)
            lastRetainedDay = day
            lastRetention = options.retention
        }
        publish(now, TrackingStatus.Active)
    }

    suspend fun replaceRules(value: List<AppRule>) = repository.writer.withLock {
        rules = value.associateBy(AppRule::pkg)
    }

    fun rule(pkg: String) = rules[pkg]

    fun canOverlay(pkg: String): Boolean = pkg !in sensitivePackages &&
        !pkg.endsWith(".permissioncontroller") && !pkg.endsWith(".packageinstaller") &&
        !pkg.contains(".authenticator") && rules[pkg]?.overlay != false

    suspend fun pause() = repository.writer.withLock {
        val now = sample()
        flush(now, enabled = false)
        paused = true
        publish(now, TrackingStatus.Paused)
    }

    suspend fun resume() = repository.writer.withLock {
        if (!paused) return@withLock
        val now = sample()
        paused = false
        previous = now
        liveClock = now
        cursor = EventCursor(now.wall)
        machine = SessionMachine(interactive = power.isInteractive, locked = keyguard.isKeyguardLocked, eligible = ::eligible)
        seedForeground(now, countOpening = false)
        checkpoint(now, force = true)
    }

    private suspend fun seedForeground(now: ClockSample, countOpening: Boolean) {
        if (!screenInteractive) return
        // Infer the foreground from recent events without persisting any usage before this start.
        val recent = SessionMachine(eligible = ::eligible)
        source.read(now.wall - INITIAL_LOOKBACK, now.wall).forEach { recent.accept(it, "live") }
        recent.settle(now.wall)
        val active = recent.active ?: return
        machine = SessionMachine(
            active = active.copy(start = now.wall, origin = now.wall, countsOpening = countOpening),
            activity = recent.activeActivity(), eligible = ::eligible,
        )
    }

    suspend fun stop() = repository.writer.withLock {
        if (!::machine.isInitialized) return@withLock
        flush(sample(), enabled = false)
    }

    private suspend fun flush(now: ClockSample, enabled: Boolean) {
        resetIfErased(now)
        if (!paused && Permissions.usage(context) && !now.jumpsFrom(previous)) {
            replay(cursor.queryFrom(), now.wall, "live")
        }
        machine.finish(if (now.jumpsFrom(previous)) previous.wall else now.wall)
        cursor = EventCursor(now.wall)
        checkpoint(now, force = true, enabled = enabled)
    }

    private fun eligible(pkg: String): Boolean =
        pkg.isNotBlank() && pkg != context.packageName && pkg !in launchers &&
            pkg !in systemSurfaces && rules[pkg]?.track != false

    private suspend fun replay(from: Long, through: Long, sessionSource: String) {
        if (through < cursor.observedThrough) return
        val first = maxOf(from, through - HISTORY_QUERY_WINDOW)
        if (sessionSource == "live" && through - cursor.observedThrough > HISTORY_QUERY_WINDOW && machine.active != null) {
            // A suspended process cannot validate a foreground session across an unobserved gap.
            machine.finish(lastOpportunityWall)
        }
        for (event in cursor.advance(source.read(first, through), through)) {
            machine.accept(event, sessionSource)
            lastEvent = event.at
        }
        machine.settle(through, sessionSource)
    }

    private suspend fun resetIfErased(now: ClockSample) {
        if (revision == repository.revision.value) return
        revision = repository.revision.value
        val active = machine.active?.takeIf { screenInteractive && eligible(it.pkg) }
        machine = SessionMachine(
            active = active?.copy(start = now.wall, countsOpening = false),
            interactive = power.isInteractive,
            locked = keyguard.isKeyguardLocked,
            eligible = ::eligible,
        )
        cursor = EventCursor(now.wall)
    }

    private suspend fun checkpoint(now: ClockSample, force: Boolean, enabled: Boolean = true) {
        val sessions = machine.drainSessions()
        val unlocks = machine.drainUnlocks()
        val active = machine.active
        val write = force || sessions.isNotEmpty() || unlocks.isNotEmpty() ||
            now.elapsed - lastWrite >= CHECKPOINT_INTERVAL ||
            (active != null && active.pkg != totalPkg)
        if (!write) return
        repository.record(
            sessions, unlocks, reporting,
            Checkpoint(
                cursor = maxOf(cursor.lastApplied + 1, cursor.queryFrom()), observed = now.wall,
                elapsed = now.elapsed, bootCount = boot, activeId = active?.id, activePkg = active?.pkg,
                activeStart = active?.start ?: 0, activeOrigin = active?.origin ?: 0,
                pauseAt = machine.displayEnd(), opening = active?.countsOpening == true,
                source = active?.source ?: "live", interactive = machine.interactive, locked = machine.locked,
                anchorZone = reporting.zone.id, resetMinute = reporting.resetMinute, enabled = enabled,
            ),
        )
        lastWrite = now.elapsed
        if (sessions.isNotEmpty()) totalPkg = null
    }

    private suspend fun publish(now: ClockSample, status: TrackingStatus, problem: String? = null): TrackingState {
        val active = machine.active.takeIf { status == TrackingStatus.Active && screenInteractive }
        val day = reporting.dayAt(now.wall).toEpochDay()
        if (active?.pkg != totalPkg || totalDay != day || lastTotalRevision != revision) {
            total = active?.let { dao.appTotal(day, it.pkg) } ?: 0
            if (active != null && active.pkg !in rules) {
                val identity = graph.catalog.identity(active.pkg)
                if (identity.label != active.pkg) {
                    val label = identity.label.take(120)
                    dao.saveNewRule(AppRule(active.pkg, label))
                    dao.fillLabel(active.pkg, label)
                }
            }
            totalPkg = active?.pkg
            totalDay = day
            lastTotalRevision = revision
        }
        return TrackingState(status, active, liveClock, machine.displayEnd(), total, day, lastEvent = lastEvent, problem = problem)
    }

    private fun restore(checkpoint: Checkpoint): SessionMachine {
        val id = checkpoint.activeId
        val pkg = checkpoint.activePkg
        val active = if (id != null && pkg != null) {
            OpenSession(id, pkg, checkpoint.activeStart, checkpoint.opening, checkpoint.source, checkpoint.activeOrigin)
        } else null
        return SessionMachine(active, checkpoint.interactive, checkpoint.locked,
            pauseAt = checkpoint.pauseAt, eligible = ::eligible)
    }

    private fun storedReporting(checkpoint: Checkpoint) =
        ReportingTime(ZoneId.of(checkpoint.anchorZone), checkpoint.resetMinute)

    companion object {
        fun sample() = ClockSample(System.currentTimeMillis(), SystemClock.elapsedRealtime())
        private const val CHECKPOINT_INTERVAL = 30_000L
        private const val RECOVERY_WINDOW = 15 * 60_000L
        private const val HISTORY_WINDOW = 24 * 3_600_000L
        private const val HISTORY_QUERY_WINDOW = 30 * 60_000L
        private const val INITIAL_LOOKBACK = 12_000L
        private const val EVENT_DELAY = 550L
        private val systemSurfaces = setOf("android", "com.android.systemui", "com.google.android.systemui")
        private val sensitivePackages = systemSurfaces + setOf("com.android.settings", "com.google.android.settings",
            "com.android.documentsui", "com.google.android.documentsui", "com.android.phone", "com.google.android.dialer")
    }
}
