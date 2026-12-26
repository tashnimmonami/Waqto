package com.tashnimmonami.waqto.ui

import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.PowerManager
import android.text.format.Formatter
import android.widget.ProgressBar
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import com.tashnimmonami.waqto.BuildConfig
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.core.ProjectLinks
import com.tashnimmonami.waqto.data.Appearance
import com.tashnimmonami.waqto.data.DailyGoal
import com.tashnimmonami.waqto.data.Options
import com.tashnimmonami.waqto.data.TimerFormat
import com.tashnimmonami.waqto.data.TimerMode
import com.tashnimmonami.waqto.domain.TrackingState
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.service.TrackingService
import com.tashnimmonami.waqto.update.UpdateState
import com.tashnimmonami.waqto.widget.DayDialWidget
import com.tashnimmonami.waqto.widget.OverviewWidget
import com.tashnimmonami.waqto.widget.TopAppsWidget
import com.tashnimmonami.waqto.widget.WaqtoWidget
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class SettingsScreens(private val host: MainActivity) {
    private val graph get() = host.graph
    private val dao get() = graph.repository.dao
    private val now get() = graph.settings.state.value
    private val column = Column(host)

    fun show(page: Page) {
        column.mount()
        when (page) {
            Page.Settings -> settings()
            Page.Tracking -> tracking()
            Page.Timer -> timer()
            Page.Appearance -> appearance()
            Page.Goals -> goals()
            Page.Privacy -> privacy()
            Page.Files -> files()
            Page.Battery -> battery()
            Page.Widgets -> widgets()
            Page.Permissions -> permissions()
            Page.Diagnostics -> diagnostics()
            Page.About -> about()
            Page.Updates -> updates()
            Page.Share -> share()
            Page.Developer -> developer()
            else -> error("Unsupported settings screen.")
        }
    }

    private fun settings() {
        column.heading("Usage")
        entry(Page.Tracking, "Start, pause, and choose when reporting days reset")
        entry(Page.Timer, "Placement, appearance, and timer mode")
        entry(Page.Goals, "Daily goals and session reminders")
        column.row("Application exclusions", "Choose which apps to track or show the timer over") {
            host.open(Page.Apps, "installed")
        }
        column.heading("Preferences")
        entry(Page.Appearance, "System, light, or dark")
        entry(Page.Widgets, "Add your day, totals, or most used apps")
        entry(Page.Battery, "Update frequency and power saver")
        entry(Page.Permissions, "Usage access, overlay, and notifications")
        column.heading("On this device")
        entry(Page.Privacy, "Stored information and deletion controls")
        entry(Page.Files, "Export, restore, and retention")
        entry(Page.Diagnostics, "Tracking health and permission status")
        column.heading("Waqto")
        entry(Page.Updates, "Version ${BuildConfig.VERSION_NAME}. Check for a new one")
        entry(Page.Share, "Send the app or its download link to a friend")
        entry(Page.Developer, "Star the project and try our other apps")
        entry(Page.About, "Version and open-source license")
    }

    private fun entry(page: Page, detail: String) {
        column.row(page.title, detail) { host.open(page) }
    }

    private fun tracking() {
        val status = column.copy("Checking tracking status…")
        val start = column.primary("Start tracking") { host.trackingAction() }
        val pause = column.secondary("Pause tracking") { TrackingService.command(host, TrackingService.PAUSE) }
        val stop = column.secondary("Stop tracking") {
            if (graph.state.value.status in setOf(TrackingStatus.Stopped, TrackingStatus.Interrupted)) {
                // The service has already ended, so only the saved request needs clearing.
                host.updateSettings { it.copy(requestedTracking = false) }
                graph.state.value = TrackingState()
            } else TrackingService.command(host, TrackingService.STOP)
        }
        val boot = column.toggle("Resume after a restart", "Android and device settings determine whether Waqto can resume.",
            now.resumeOnBoot) { value -> host.updateSettings { it.copy(resumeOnBoot = value) } }
        val reset = column.row("Reporting day starts at", showTime(now.resetMinute)) {
            TimePickerDialog(host, { _, hour, minute -> host.updateSettings { it.copy(resetMinute = hour * 60 + minute) } },
                now.resetMinute / 60, now.resetMinute % 60, android.text.format.DateFormat.is24HourFormat(host)).show()
        }
        column.copy("A new reset time applies to newly recorded usage. Past reporting dates are kept.")
        column.row("Run setup again", "Review setup and permission explanations") {
            host.onboardingStep = 0
            host.onboardingBoot = now.resumeOnBoot
            host.onboardingTimer = now.overlay
            host.onboardingTrack = true
            host.onboardingHistory = false
            host.open(Page.Onboarding)
        }
        host.observe {
            combine(graph.state, graph.settings.state, host.permissionRefresh) { state, options, _ -> state to options }
                .collect { (state, options) ->
                    val active = state.status == TrackingStatus.Active
                    val paused = state.status == TrackingStatus.Paused
                    val starting = state.status == TrackingStatus.Starting
                    status.text = state.problem ?: when {
                        active -> "Tracking is active."
                        paused -> "Tracking is paused."
                        starting -> "Starting tracking…"
                        options.requestedTracking -> "Tracking was interrupted. Resume to continue measuring usage."
                        else -> "Tracking is off."
                    }
                    start.isVisible = !active
                    start.isEnabled = !starting
                    start.text = if (paused || options.requestedTracking) "Resume tracking" else "Start tracking"
                    pause.isVisible = active
                    stop.isVisible = active || paused || (options.requestedTracking && !starting)
                    boot.toggle.isChecked = options.resumeOnBoot
                    reset.settingCaption.text = showTime(options.resetMinute)
                }
        }
    }

    private fun timer() {
        val enabled = column.toggle("Floating timer", "Show on eligible foreground apps.", now.overlay) { enabled ->
            host.updateSettings { it.copy(overlay = enabled) }
            if (enabled && !Permissions.overlay(host)) host.requestOverlay()
        }
        val access = column.row("Overlay access", "Check Android permission") { host.requestOverlay() }
        val mode = column.row("Timer mode", "") {
            host.choose("Timer mode", listOf("Today’s app usage", "Current session"), now.timerMode.ordinal) { index ->
                host.updateSettings { it.copy(timerMode = TimerMode.entries[index]) }
            }
        }
        val format = column.row("Timer format", "") {
            host.choose("Timer format", listOf("Automatic", "Minutes and seconds", "Hours, minutes and seconds"),
                now.timerFormat.ordinal) { index -> host.updateSettings { it.copy(timerFormat = TimerFormat.entries[index]) } }
        }
        val size = column.row("Overlay size", "") {
            host.choose("Overlay size", listOf("Small", "Compact", "Large"), now.timerSize) { value ->
                host.updateSettings { it.copy(timerSize = value) }
            }
        }
        val text = column.row("Text size", "") {
            host.number("Timer text size", "Size in sp. Android font scaling also applies.", now.textSize, 10..26) { value ->
                host.updateSettings { it.copy(textSize = value) }
            }
        }
        val textColor = column.row("Text color", "") {
            color("Timer text color", now.textColor) { value -> host.updateSettings { it.copy(textColor = value) } }
        }
        val background = column.row("Background color", "") {
            color("Timer background color", now.backgroundColor) { value -> host.updateSettings { it.copy(backgroundColor = value) } }
        }
        val opacity = column.row("Background opacity", "") {
            host.number("Background opacity", "Opacity as a percentage.", now.opacity, 35..100) { value ->
                host.updateSettings { it.copy(opacity = value) }
            }
        }
        val radius = column.row("Corner radius", "") {
            host.number("Corner radius", "Radius in dp.", now.radius, 0..32) { value ->
                host.updateSettings { it.copy(radius = value) }
            }
        }
        val icon = column.toggle("Clock icon", "Show a clock next to the time.", now.icon) { value ->
            host.updateSettings { it.copy(icon = value) }
        }
        column.heading("Position and visibility")
        val snap = column.toggle("Snap to an edge", "After dragging, move the timer to the nearest edge, clear of the system bars.", now.snap) { value ->
            host.updateSettings { it.copy(snap = value) }
        }
        column.row("Timer position", "Drag the timer anywhere, or choose a position here") {
            host.choose("Timer position", listOf("Bottom right", "Bottom left", "Top right", "Top left", "Center")) { index ->
                val (x, y) = listOf(1000 to 1000, 0 to 1000, 1000 to 0, 0 to 0, 500 to 500)[index]
                host.updateSettings { it.copy(positionX = x, positionY = y) }
            }
        }
        val warnings = column.toggle("Usage warning color", "Highlight the timer at the configured daily app goal threshold.",
            now.warning) { value -> host.updateSettings { it.copy(warning = value) } }
        val games = column.toggle("Hide over games", "Uses Android’s app category when available. App exclusions also work for video and games.",
            now.hideInGames) { value -> host.updateSettings { it.copy(hideInGames = value) } }
        val saver = column.toggle("Hide in battery saver", "Keep tracking usage while the timer is hidden.", now.hideInSaver) { value ->
            host.updateSettings { it.copy(hideInSaver = value) }
        }
        column.row("App-specific visibility", "Hide the timer for selected banking, authentication, or video apps") {
            host.open(Page.Apps, "installed")
        }
        column.copy("Drag the timer anywhere, or long-press it to open this page. Tapping it does nothing. Android blocks touches on the timer over the status and navigation bars. To move it from there, choose a timer position above. Android may hide overlays on protected screens.")
        host.observe {
            combine(graph.settings.state, host.permissionRefresh) { options, _ -> options }.collect { options ->
                enabled.toggle.isChecked = options.overlay
                caption(access, permission(Permissions.overlay(host)))
                caption(mode, if (options.timerMode == TimerMode.Today) "Today’s app usage" else "Current session")
                caption(format, listOf("Automatic", "Minutes and seconds", "Hours, minutes and seconds")[options.timerFormat.ordinal])
                caption(size, listOf("Small", "Compact", "Large")[options.timerSize])
                caption(text, "${options.textSize} sp")
                caption(textColor, hex(options.textColor))
                caption(background, hex(options.backgroundColor))
                caption(opacity, "${options.opacity}%")
                caption(radius, "${options.radius} dp")
                icon.toggle.isChecked = options.icon
                snap.toggle.isChecked = options.snap
                warnings.toggle.isChecked = options.warning
                games.toggle.isChecked = options.hideInGames
                saver.toggle.isChecked = options.hideInSaver
            }
        }
    }

    private fun appearance() {
        val theme = column.row("Theme", now.appearance.name) {
            host.choose("Theme", listOf("Follow system", "Dark", "Light"), now.appearance.ordinal) { index ->
                host.updateSettings { it.copy(appearance = Appearance.entries[index]) }
            }
        }
        val accent = column.row(host.getString(R.string.accent_color), AccentColors.hex(now.accentColor)) {
            AccentPicker(host).show(now.accentColor) { picked ->
                host.updateSettings { it.copy(accentColor = picked) }
            }
        }
        fun showAccent(seed: Int) {
            accent.settingCaption.text = if (seed == AccentColors.LIME) host.getString(R.string.accent_neon_lime)
                else AccentColors.hex(seed)
            accent.chevron.clearColorFilter()
            accent.chevron.setImageTintList(null)
            accent.chevron.setImageDrawable(GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(seed)
                setStroke(host.dp(1), host.getColor(R.color.muted))
            })
        }
        showAccent(now.accentColor)
        host.observe {
            graph.settings.state.collect {
                theme.settingCaption.text = if (it.appearance == Appearance.System) "Follow system" else it.appearance.name
                showAccent(it.accentColor)
            }
        }
    }

    private fun goals() {
        var goal = DailyGoal()
        val overall = column.row("Overall daily goal", "Off") {
            host.number("Daily screen-time goal", "Minutes per reporting day. Enter 0 to turn it off.", goal.minutes, 0..1440) { value ->
                host.runAction(exclusive = false) { dao.saveGoal(goal.copy(minutes = value)) }
            }
        }
        val overallWarning = column.row("Overall warning threshold", "100% of daily goal") {
            host.number("Overall warning threshold", "Percentage of the overall daily goal.", goal.threshold, 10..100) {
                host.runAction(exclusive = false) { dao.saveGoal(goal.copy(threshold = it)) }
            }
        }
        val appWarning = column.row("App warning threshold", "${now.warningThreshold}% of each app goal") {
            host.number("App warning threshold", "Percentage of each app’s daily goal.", now.warningThreshold, 10..100) { value ->
                host.updateSettings { it.copy(warningThreshold = value) }
            }
        }
        val continuous = column.row("Continuous-session reminder", "Off") {
            host.number("Continuous-session reminder", "Minutes in one app. Enter 0 to turn off the default.", now.continuousReminder,
                0..1440) { value -> host.updateSettings { it.copy(continuousReminder = value) } }
        }
        column.row("Individual app goals", "Select an app to set its daily goal, session reminder, or category") {
            host.open(Page.Apps, "installed")
        }
        column.copy("Waqto sends reminders once per threshold. App use can continue after a reminder.")
        host.observe {
            launch {
                dao.observeGoal().collect {
                    goal = it ?: DailyGoal()
                    overall.settingCaption.text = if (goal.minutes > 0) "${goal.minutes} min" else "Off"
                    overallWarning.settingCaption.text = "${goal.threshold}% of daily goal"
                }
            }
            launch {
                graph.settings.state.collect {
                    appWarning.settingCaption.text = "${it.warningThreshold}% of each app goal"
                    continuous.settingCaption.text = if (it.continuousReminder > 0) "${it.continuousReminder} min" else "Off"
                }
            }
        }
    }

    private fun widgets() {
        column.copy("Widgets show usage already recorded today. They refresh when you leave an app. App names and times are visible to anyone who can see your home screen.")
        val manager = AppWidgetManager.getInstance(host)
        fun add(title: Int, detail: Int, widget: Class<out WaqtoWidget>) {
            column.row(host.getString(title), host.getString(detail)) {
                if (!manager.isRequestPinAppWidgetSupported || !manager.requestPinAppWidget(ComponentName(host, widget), null, null)) {
                    host.message("Add it from the home screen", "Your launcher doesn’t support adding widgets from here. Touch and hold the home screen, open Widgets, and choose Waqto.")
                }
            }
        }
        add(R.string.widget_dial_name, R.string.widget_dial_detail, DayDialWidget::class.java)
        add(R.string.widget_overview_name, R.string.widget_overview_detail, OverviewWidget::class.java)
        add(R.string.widget_apps_name, R.string.widget_apps_detail, TopAppsWidget::class.java)
    }

    private fun battery() {
        val saver = column.toggle("Waqto battery saver", "Check the foreground and refresh the timer less often.",
            now.batterySaver) { value -> host.updateSettings { it.copy(batterySaver = value) } }
        val hide = column.toggle("Hide timer in battery saver", "Apply to Android battery saver and Waqto battery saver.",
            now.hideInSaver) { value -> host.updateSettings { it.copy(hideInSaver = value) } }
        column.copy("The timer can update more slowly in battery saver. Waqto suspends continuous polling while the screen is off.")
        host.observe {
            graph.settings.state.collect {
                saver.toggle.isChecked = it.batterySaver
                hide.toggle.isChecked = it.hideInSaver
            }
        }
    }

    private fun privacy() {
        column.heading("Stored on this device")
        column.copy("Waqto stores app package names, activity times, durations, recorded unlocks, preferences, goals, and app rules in private Android storage. These records power the timer, usage reports, and reminders.")
        column.copy("Waqto tracks offline and disables automatic backup of usage and settings. It uses the internet only when you check for or download an app update, and never sends usage data. Imports and exports run only when you choose a file.")
        val status = column.copy("")
        column.row("Review permissions", "See what Android currently allows") { host.open(Page.Permissions) }
        column.row("App exclusions", "Track an app or hide only its timer") { host.open(Page.Apps, "installed") }
        column.row("Export or delete data", "Use the local file picker or remove recorded history") { host.open(Page.Files) }
        host.observe {
            combine(graph.state, host.permissionRefresh) { state, _ -> state }.collect {
                status.text = "Tracking ${it.status.name.lowercase()}\n" +
                    "Usage access ${permission(Permissions.usage(host)).lowercase()}\n" +
                    "Overlay access ${permission(Permissions.overlay(host)).lowercase()}\n" +
                    "Notifications ${permission(Permissions.notifications(host)).lowercase()}"
            }
        }
    }

    private fun files() {
        column.heading("Local files")
        column.row("Export JSON backup", "History, unlocks, app rules, and goals") {
            host.pickRange(allowAll = true) { host.beginExport(true, it) }
        }
        column.row("Export CSV", "Usage sessions for a spreadsheet") {
            host.pickRange(allowAll = true) { host.beginExport(false, it) }
        }
        column.row("Merge JSON backup", "Add records from a local Waqto backup") { host.beginImport() }
        column.copy("Exported files include sensitive information. Choose where to store them.")
        column.heading("Keep or delete")
        val periods = listOf(0, 30, 90, 365)
        val labels = listOf("Unlimited", "30 days", "90 days", "One year")
        val retention = column.row("Data retention", labels[periods.indexOf(now.retention).coerceAtLeast(0)]) {
            host.choose("Keep usage history for", labels, periods.indexOf(now.retention)) { chosen ->
                val days = periods[chosen]
                val apply = {
                    host.runAction {
                        graph.settings.update { it.copy(retention = days) }
                        if (days > 0) graph.repository.retainFrom(host.model.calendar.value.epochDay - days + 1)
                    }
                }
                if (days > 0 && (now.retention == 0 || days < now.retention)) {
                    host.confirm("Apply shorter retention?", "Older sessions and unlock records will be deleted from this device.",
                        "Apply retention", apply)
                } else apply()
            }
        }
        column.row("Delete a date range", "Remove sessions and unlocks for selected reporting dates") {
            host.pickRange { chosen ->
                if (chosen != null) host.confirm("Delete usage for these dates?", "${shortDate(chosen.first)} – ${shortDate(chosen.last)}", "Delete") {
                    host.runAction {
                        graph.repository.deleteHistory(chosen.from, chosen.to)
                        host.toast("Usage deleted.")
                    }
                }
            }
        }
        column.row("Delete all usage history", "Remove all sessions and recorded unlocks") {
            host.confirm("Delete all usage history?", "Sessions, totals, openings, and recorded unlocks will be permanently removed.",
                "Delete history") {
                host.runAction {
                    graph.repository.deleteHistory(Long.MIN_VALUE, Long.MAX_VALUE)
                    host.toast("Usage history deleted.")
                }
            }
        }
        column.row("Reset Waqto", "Clear history, goals, app rules, and preferences") {
            host.confirm("Reset Waqto?", "Tracking will stop and Waqto’s local data will be cleared.", "Reset") {
                host.runAction {
                    if (graph.state.value.status in setOf(TrackingStatus.Active, TrackingStatus.Paused, TrackingStatus.Starting)) {
                        TrackingService.command(host, TrackingService.STOP)
                        val stopped = withTimeoutOrNull(4_000) {
                            graph.state.first { it.status == TrackingStatus.Stopped || it.status == TrackingStatus.Interrupted }
                        }
                        if (stopped == null) host.stopService(Intent(host, TrackingService::class.java))
                    }
                    graph.repository.reset()
                    graph.settings.update { Options() }
                    graph.state.value = TrackingState()
                    graph.problem.value = null
                    host.onboardingStep = 0
                    host.onboardingTrack = true
                    host.onboardingTimer = true
                    host.onboardingHistory = false
                    host.onboardingBoot = false
                    host.top(Page.Onboarding)
                }
            }
        }
        host.observe {
            graph.settings.state.collect { retention.settingCaption.text = labels[periods.indexOf(it.retention).coerceAtLeast(0)] }
        }
    }

    private fun permissions() {
        val usage = column.row("Usage access", "") { host.requestUsage() }
        val overlay = column.row("Display over other apps", "") { host.requestOverlay() }
        val notifications = column.row("Notifications", "") { host.requestNotifications() }
        host.observe {
            host.permissionRefresh.collect {
                caption(usage, "${permission(Permissions.usage(host))} · Android app activity and durations")
                caption(overlay, "${permission(Permissions.overlay(host))} · Floating timer")
                caption(notifications, "${permission(Permissions.notifications(host))} · Tracking controls and reminders")
            }
        }
    }

    private fun diagnostics() {
        val summary = column.copy("Reading diagnostics…")
        var diagnostic = ""
        column.row("Repair Usage access", "Open Android Usage access settings") { host.requestUsage() }
        column.row("Repair overlay access", "Open Android display-over-apps settings") { host.requestOverlay() }
        column.row("Repair notification access", "Open notification controls") { host.requestNotifications() }
        column.row("Share diagnostics", "Choose where to send the status report") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, diagnostic)
            host.startActivity(Intent.createChooser(send, "Share Waqto diagnostics"))
        }
        host.observe {
            combine(graph.state, graph.problem, graph.settings.state, host.permissionRefresh) { state, problem, options, _ ->
                val last = state.lastEvent?.let {
                    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochMilli(it))
                } ?: "Unavailable"
                val battery = host.getSystemService(PowerManager::class.java).isPowerSaveMode
                val interrupted = state.status == TrackingStatus.Interrupted ||
                    (options.requestedTracking && state.status == TrackingStatus.Stopped)
                listOf(
                    "Waqto ${BuildConfig.VERSION_NAME}", "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                    "Database schema 1", "Usage access ${permission(Permissions.usage(host))}",
                    "Overlay access ${permission(Permissions.overlay(host))}",
                    "Notifications ${permission(Permissions.notifications(host))}",
                    "Service ${state.status.name}", "Tracking interrupted ${yes(interrupted)}",
                    "Last processed event $last", "Low-RAM device ${yes(graph.catalog.lowRam)}",
                    "Android battery saver ${yes(battery)}", "Waqto battery saver ${yes(options.batterySaver)}",
                ).plus(listOfNotNull(problem ?: state.problem)).joinToString("\n")
            }.collect {
                diagnostic = it
                summary.text = it
            }
        }
    }

    private fun about() {
        column.text("Waqto", com.tashnimmonami.waqto.R.style.Waqto_Text_Title, 15)
        column.copy("Own your time.")
        column.heading("Version ${BuildConfig.VERSION_NAME}")
        column.copy("Waqto is free and open source under the Apache License 2.0. Tracking works offline on Android 10 and newer.")
        column.copy("Android supplies foreground activity events. Multi-window focus, protected screens, and some device background restrictions can limit tracking and timer visibility.")
        column.row("Privacy", "Review local usage and permissions") { host.open(Page.Privacy) }
    }

    private fun updates() {
        val updater = graph.updater
        column.text("Waqto ${BuildConfig.VERSION_NAME}", R.style.Waqto_Text_Title, 8)
        val status = column.copy("")
        val progress = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(host.accent())
            contentDescription = "Download progress"
        }
        column.place(progress, 12)
        val action = column.primary("Check for updates") {
            when (val state = updater.state.value) {
                is UpdateState.Available -> startUpdate { updater.download(state.release) }
                is UpdateState.Ready -> startUpdate { updater.install(state) }
                else -> updater.check()
            }
        }
        val notesTitle = column.heading("What’s new")
        val notes = column.copy("")
        column.row("All versions", "Open the releases page on GitHub") { host.openLink(ProjectLinks.RELEASES) }
        column.copy("Waqto contacts GitHub only when you check for or download an update. Your usage data is never sent. Your history, goals, and settings stay in place when you update.")
        host.observe {
            updater.state.collect { state ->
                val release = when (state) {
                    is UpdateState.Available -> state.release
                    is UpdateState.Downloading -> state.release
                    is UpdateState.Ready -> state.release
                    is UpdateState.Installing -> state.release
                    else -> null
                }
                status.text = when (state) {
                    UpdateState.Idle -> "Check whether a newer version is available."
                    UpdateState.Checking -> "Checking GitHub…"
                    UpdateState.UpToDate -> "You have the latest version."
                    UpdateState.NoRelease -> "No downloadable version has been published yet."
                    is UpdateState.Available -> "Version ${state.release.version} is available (${Formatter.formatShortFileSize(host, state.release.size)})."
                    is UpdateState.Downloading -> "Downloading version ${state.release.version}… ${state.percent}%"
                    is UpdateState.Ready -> "Version ${state.release.version} is ready to install."
                    is UpdateState.Installing -> "Confirm the update in Android’s installer."
                    is UpdateState.Failed -> state.message
                }
                val busy = state is UpdateState.Checking || state is UpdateState.Downloading || state is UpdateState.Installing
                action.isVisible = !busy
                action.text = when (state) {
                    is UpdateState.Available -> "Update now"
                    is UpdateState.Ready -> "Install update"
                    is UpdateState.Failed -> "Try again"
                    else -> "Check for updates"
                }
                progress.isVisible = state is UpdateState.Downloading
                if (state is UpdateState.Downloading) progress.progress = state.percent
                val text = release?.notes.orEmpty().replace(Regex("(?m)^#+\\s*|\\*\\*|`"), "").trim().take(2_000)
                notesTitle.isVisible = text.isNotEmpty()
                notes.isVisible = text.isNotEmpty()
                notes.text = text
                if (state is UpdateState.Ready && state.startInstall) {
                    updater.installStarted(state)
                    updater.install(state)
                }
            }
        }
    }

    private fun startUpdate(proceed: () -> Unit) {
        if (host.packageManager.canRequestPackageInstalls()) proceed()
        else host.message("Allow Waqto to install updates",
            "Android asks for this once. Turn on “Allow from this source” for Waqto, then come back and tap the button again.",
            "Open settings") { host.requestInstalls() }
    }

    private fun share() {
        column.copy("Waqto is free. Share it with anyone who wants to see where their screen time goes.")
        column.row("Send the app file", "Share the version ${BuildConfig.VERSION_NAME} APK from this phone. Works without internet.") { shareApk() }
        column.row("Send a download link", "Always points to the latest version on GitHub") {
            send(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,
                "Waqto shows where your screen time goes. It’s free, open source, and has no ads.\n\nDownload the latest version: ${ProjectLinks.LATEST_APK}\nSource code: ${ProjectLinks.REPOSITORY}"))
        }
        column.copy("Only the app is shared. Your usage history and settings are never included. The person installing it may need to allow apps from the source they open it with.")
    }

    private fun shareApk() = host.runAction {
        val app = host.applicationInfo
        if (!app.splitSourceDirs.isNullOrEmpty()) {
            host.message("Share the link instead", "This copy was installed in parts, so a single app file isn’t available.")
            return@runAction
        }
        val copy = withContext(Dispatchers.IO) {
            val folder = File(host.cacheDir, "share").apply { mkdirs() }
            File(app.sourceDir).copyTo(File(folder, "waqto-${BuildConfig.VERSION_NAME}.apk"), overwrite = true)
        }
        val uri = FileProvider.getUriForFile(host, "${BuildConfig.APPLICATION_ID}.files", copy)
        send(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("Waqto", uri) })
    }

    private fun send(intent: Intent) = host.startActivity(Intent.createChooser(intent, "Share Waqto"))

    private fun developer() {
        column.text("Tashnim Monami", R.style.Waqto_Text_Title, 8)
        column.copy("ECE undergraduate and developer of Waqto. Waqto is made to help you own your time, with no ads, no accounts, and no data collection.")
        column.heading("Enjoying Waqto?")
        column.copy("If you like the app, give it a star on GitHub. It helps other people find Waqto and keeps the project going.")
        column.primary("Star Waqto on GitHub") { host.openLink(ProjectLinks.REPOSITORY) }
        column.row("Report a problem or suggest an idea", "Open the issues page on GitHub") { host.openLink(ProjectLinks.ISSUES) }
        column.heading("Try our other apps")
        column.row("Uneven Widgets", "Open-source, customizable Android productivity widgets") { host.openLink(ProjectLinks.UNEVEN_WIDGETS) }
        column.row("doc.TM", "A free, offline-first document and image toolkit") { host.openLink(ProjectLinks.DOC_TM) }
        column.row("More on GitHub", "See every project") { host.openLink(ProjectLinks.PROFILE) }
    }

    private fun caption(row: com.tashnimmonami.waqto.databinding.RowSettingBinding, text: String) {
        row.settingCaption.text = text
        row.settingCaption.isVisible = true
    }

    private fun color(title: String, current: Int, apply: (Int) -> Unit) {
        host.input(title, "Enter a six-digit hexadecimal RGB color.", hex(current), 7) { input ->
            val raw = input.removePrefix("#")
            if (raw.length != 6 || !raw.all { it in "0123456789abcdefABCDEF" }) "Enter a color such as #F5F5F5."
            else {
                apply(raw.toInt(16) or 0xFF000000.toInt())
                null
            }
        }
    }

    private fun hex(value: Int) = String.format(Locale.ROOT, "#%06X", value and 0xFFFFFF)
    private fun permission(value: Boolean) = if (value) "On" else "Off"
    private fun yes(value: Boolean) = if (value) "Yes" else "No"
    private fun showTime(minute: Int) = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)
}
