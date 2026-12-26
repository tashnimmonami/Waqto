package com.tashnimmonami.waqto.service

import android.app.AppOpsManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.IBinder
import android.os.Build
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.data.DailyGoal
import com.tashnimmonami.waqto.data.Options
import com.tashnimmonami.waqto.data.ReminderMark
import com.tashnimmonami.waqto.domain.TrackingState
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.waqto
import com.tashnimmonami.waqto.widget.Widgets
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class TrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val signals = Channel<String>(Channel.UNLIMITED)
    private val graph by lazy { waqto }
    private val engine by lazy { TrackingEngine(this) }
    private val notifications by lazy { TrackingNotification(this) }
    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val watchOps = AppOpsManager.OnOpChangedListener { _, pkg ->
        if (pkg == packageName) signals.trySend(REFRESH)
    }
    private var worker: Job? = null
    private var timerTicker: Job? = null
    private var hiddenUntil = 0L
    private var attached = false
    private var lastReminderCheck = 0L
    private var lastReminderSession: String? = null
    private var goal = DailyGoal()
    private var notificationState: Pair<Boolean, Boolean>? = null
    private var widgetState: Triple<Boolean, TrackingStatus, Long>? = null

    private val timer by lazy {
        FloatingTimer(this, { x, y ->
            scope.launch { saveOptions { it.copy(positionX = x, positionY = y) } }
        }, ::report)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                timer.remove()
                graph.state.value = graph.state.value.copy(timerOnScreen = false)
            }
            intent.action?.let { signals.trySend(it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        attached = true
        appOps.startWatchingMode(AppOpsManager.OPSTR_GET_USAGE_STATS, packageName, watchOps)
        appOps.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, watchOps)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (worker != null) {
            // Starting again while paused, such as from setup, resumes tracking.
            intent?.action?.let { signals.trySend(if (it == START) RESUME else it) }
            return START_STICKY
        }
        if (intent?.action == STOP) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
            ServiceCompat.startForeground(this, TrackingNotification.ID, notifications.tracking(false, false), type)
        } catch (_: RuntimeException) {
            interrupt("Android would not start screen-time tracking. Open Waqto and try again.")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        worker = scope.launch {
            try {
                runTracking(intent?.getBooleanExtra(EXTRA_HISTORY, false) == true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: SecurityException) {
                interrupt("Usage access is unavailable. Check Android settings to resume.")
            } catch (_: RuntimeException) {
                interrupt("Tracking stopped because Android or local storage returned an error.")
            } finally {
                timer.remove()
                timerTicker?.cancel()
                Widgets.refresh(this@TrackingService)
                ServiceCompat.stopForeground(this@TrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private suspend fun runTracking(history: Boolean) {
        var preferences = graph.settings.current()
        if (!preferences.requestedTracking) {
            // Android can recreate the service after the user paused or stopped tracking.
            graph.state.value = TrackingState()
            return
        }
        if (!Permissions.usage(this)) {
            interrupt("Tracking is interrupted. Check Usage access and start tracking again.")
            return
        }
        graph.problem.value = null
        engine.initialize(preferences, history)
        var latest = preferences
        scope.launch {
            graph.settings.changes.collectLatest {
                latest = it
                signals.trySend(REFRESH)
            }
        }
        scope.launch { graph.repository.revision.collectLatest { signals.trySend(REFRESH) } }
        scope.launch {
            graph.repository.dao.observeRules().collectLatest {
                engine.replaceRules(it)
                signals.trySend(REFRESH)
            }
        }
        scope.launch {
            graph.repository.dao.observeGoal().collectLatest {
                goal = it ?: DailyGoal()
                signals.trySend(REFRESH)
            }
        }

        var signal: String? = null
        while (true) {
            preferences = latest
            when (signal) {
                STOP -> {
                    engine.stop()
                    saveOptions { it.copy(requestedTracking = false) }
                    graph.state.value = TrackingState()
                    return
                }
                PAUSE -> {
                    engine.pause()
                    saveOptions { it.copy(requestedTracking = false) }
                }
                RESUME -> {
                    saveOptions { it.copy(requestedTracking = true) }
                    engine.resume()
                }
                TOGGLE_TIMER -> {
                    if (preferences.overlay && Permissions.overlay(this) && hiddenUntil <= SystemClock.elapsedRealtime()) {
                        hiddenUntil = SystemClock.elapsedRealtime() + HIDDEN_FOR_MS
                    } else {
                        hiddenUntil = 0
                        preferences = preferences.copy(overlay = true)
                        saveOptions { it.copy(overlay = true) }
                    }
                }
            }
            val screenChange = signal?.takeIf {
                it == Intent.ACTION_SCREEN_ON || it == Intent.ACTION_SCREEN_OFF || it == Intent.ACTION_USER_PRESENT
            }
            val state = engine.poll(preferences, screenChange)
            if (state.status == TrackingStatus.Interrupted) {
                interrupt(state.problem ?: "Tracking was interrupted.")
                return
            }
            val now = SystemClock.elapsedRealtime()
            val batterySaver = preferences.batterySaver || engine.powerSaver
            val saver = batterySaver || graph.catalog.underMemoryPressure
            updateTimer(state, preferences, now, batterySaver)
            graph.state.value = state.copy(timerOnScreen = timer.visible)
            updateNotification(preferences, now)
            updateWidgets(state, unlocked = signal == Intent.ACTION_USER_PRESENT)
            maybeRemind(state, preferences, now, saver)
            signal = when {
                engine.isPaused || !engine.screenInteractive -> signals.receive()
                else -> withTimeoutOrNull(pollInterval(saver)) { signals.receive() }
            }
        }
    }

    private suspend fun updateTimer(state: TrackingState, options: Options, now: Long, batterySaver: Boolean) {
        val current = state.active
        if (current == null || !options.overlay || hiddenUntil > now || !Permissions.overlay(this) ||
            (batterySaver && options.hideInSaver) || !engine.canOverlay(current.pkg)
        ) {
            timer.remove()
            timerTicker?.cancel()
            timerTicker = null
            return
        }
        val app = graph.catalog.identity(current.pkg)
        if (!engine.screenInteractive || (options.hideInGames && app.game)) {
            timer.remove()
            timerTicker?.cancel()
            timerTicker = null
            return
        }
        val rule = engine.rule(app.pkg)
        val start = options.reporting().startOf(LocalDate.ofEpochDay(state.persistedDay))
        timer.show(TimerPresentation(state, rule?.label?.ifBlank { app.label } ?: app.label,
            start, rule?.goalMinutes ?: 0), options)

        if (timer.visible && timerTicker?.isActive != true) {
            timerTicker = scope.launch {
                while (timer.visible) {
                    val slow = graph.settings.state.value.batterySaver || engine.powerSaver || graph.catalog.underMemoryPressure
                    delay(if (slow) 2_500 else 1_000)
                    if (engine.screenInteractive && Permissions.overlay(this@TrackingService)) timer.tick()
                    else timer.remove()
                }
            }
        }
    }

    private fun updateNotification(options: Options, now: Long) {
        val next = engine.isPaused to (options.overlay && hiddenUntil <= now && Permissions.overlay(this))
        if (next == notificationState) return
        notificationState = next
        notifications.update(next.first, next.second)
    }

    /** Widgets are visible when no tracked app is in front, so they refresh when a session ends. */
    private fun updateWidgets(state: TrackingState, unlocked: Boolean) {
        val next = Triple(state.active != null, state.status, state.persistedDay)
        val changed = next != widgetState
        widgetState = next
        if (state.active == null && (changed || unlocked)) Widgets.refresh(this)
    }

    private suspend fun maybeRemind(state: TrackingState, options: Options, now: Long, saver: Boolean) {
        val active = state.active ?: return
        if (!Permissions.notifications(this) ||
            (lastReminderSession == active.id && now - lastReminderCheck < if (saver) 30_000 else 12_000)
        ) return
        lastReminderCheck = now
        lastReminderSession = active.id
        val dao = graph.repository.dao
        val rule = engine.rule(active.pkg)
        val daily = state.persistedDay
        val dayStart = options.reporting().startOf(LocalDate.ofEpochDay(daily))
        val liveToday = state.activeMillisSince(dayStart, now)
        if (goal.minutes > 0) {
            val limit = goal.minutes * 60_000L * goal.threshold / 100
            if (dao.dayTotal(daily) + liveToday >= limit &&
                dao.markReminder(ReminderMark("overall:$limit", daily)) != -1L
            ) notifications.reminder(50, "You reached ${goal.threshold}% of your daily screen-time goal.")
        }
        if ((rule?.goalMinutes ?: 0) > 0) {
            val limit = checkNotNull(rule).goalMinutes * 60_000L * options.warningThreshold / 100
            if (state.persistedAppToday + liveToday >= limit &&
                dao.markReminder(ReminderMark("goal:${active.pkg}:$limit", daily)) != -1L
            ) {
                val label = graph.catalog.identity(active.pkg).label
                notifications.reminder(51, "$label reached ${options.warningThreshold}% of its daily goal.")
            }
        }
        val continuous = rule?.reminderMinutes?.takeIf { it > 0 } ?: options.continuousReminder
        if (continuous > 0 && state.currentMillis(now) >= continuous * 60_000L &&
            dao.markReminder(ReminderMark("session:${active.id}:$continuous", dailyOf(active.origin, options))) != -1L
        ) {
            val label = graph.catalog.identity(active.pkg).label
            notifications.reminder(52, "You’ve used $label for $continuous minutes in this session.")
        }
    }

    private fun dailyOf(start: Long, options: Options) = options.reporting().dayAt(start).toEpochDay()

    private fun pollInterval(saver: Boolean): Long = when {
        saver && timer.visible -> 5_000
        saver -> 10_000
        timer.visible -> 1_400
        else -> 3_500
    }

    private fun interrupt(message: String) {
        report(message)
        graph.state.value = graph.state.value.copy(status = TrackingStatus.Interrupted, active = null,
            timerOnScreen = false, problem = message)
    }

    private fun report(message: String) {
        graph.problem.value = message
    }

    private suspend fun saveOptions(change: (Options) -> Options) {
        try {
            graph.settings.update(change)
        } catch (error: java.io.IOException) {
            report("Settings could not be saved.")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        timer.relayout()
        signals.trySend(REFRESH)
    }

    override fun onDestroy() {
        timer.remove()
        if (attached) unregisterReceiver(receiver)
        appOps.stopWatchingMode(watchOps)
        scope.cancel()
        signals.close()
        val state = graph.state.value
        if (state.status == TrackingStatus.Active || state.status == TrackingStatus.Starting) {
            interrupt("Tracking was interrupted. Open Waqto to resume.")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val START = "com.tashnimmonami.waqto.START"
        const val PAUSE = "com.tashnimmonami.waqto.PAUSE"
        const val RESUME = "com.tashnimmonami.waqto.RESUME"
        const val STOP = "com.tashnimmonami.waqto.STOP"
        const val TOGGLE_TIMER = "com.tashnimmonami.waqto.TOGGLE_TIMER"
        private const val REFRESH = "refresh"
        private const val EXTRA_HISTORY = "read_history"
        private const val HIDDEN_FOR_MS = 15 * 60_000L

        fun requestStart(context: Context, history: Boolean = false): Boolean {
            return try {
                ContextCompat.startForegroundService(context,
                    Intent(context, TrackingService::class.java).setAction(START).putExtra(EXTRA_HISTORY, history))
                if (context.waqto.state.value.status in setOf(TrackingStatus.Stopped, TrackingStatus.Interrupted)) {
                    context.waqto.state.value = TrackingState(TrackingStatus.Starting)
                }
                true
            } catch (_: RuntimeException) {
                context.waqto.state.value = TrackingState(TrackingStatus.Interrupted,
                    problem = "Android blocked the background start. Open Waqto and start tracking.")
                false
            }
        }

        fun command(context: Context, action: String) {
            try {
                context.startService(Intent(context, TrackingService::class.java).setAction(action))
            } catch (_: IllegalStateException) {
                context.waqto.problem.value = "Android declined the tracking action."
            } catch (_: SecurityException) {
                context.waqto.problem.value = "Tracking permission is unavailable."
            }
        }
    }
}
