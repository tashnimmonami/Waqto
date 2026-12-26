package com.tashnimmonami.waqto.ui

import android.os.SystemClock
import android.content.res.ColorStateList
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.data.AppRule
import com.tashnimmonami.waqto.data.AppSummary
import com.tashnimmonami.waqto.data.DailyGoal
import com.tashnimmonami.waqto.data.DaySummary
import com.tashnimmonami.waqto.data.SessionRow
import com.tashnimmonami.waqto.databinding.ScreenListBinding
import com.tashnimmonami.waqto.databinding.ScreenTodayBinding
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.domain.durationText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
internal class UsageScreens(private val host: MainActivity) {
    private val graph get() = host.graph
    private val dao get() = graph.repository.dao
    private val calendar get() = host.model.calendar
    private val accent get() = host.accent()

    fun show(destination: Destination) {
        when (destination.page) {
            Page.Today -> today()
            Page.Apps -> apps(destination.argument == "installed")
            Page.Insights -> insights()
            Page.Details -> details(destination.argument)
            Page.Timeline -> timeline()
            else -> error("Unsupported usage screen.")
        }
    }

    private fun today() {
        val view = ScreenTodayBinding.inflate(host.layoutInflater)
        host.mount(view.root)
        view.allApps.setOnClickListener { host.top(Page.Apps) }
        view.trackingAction.setOnClickListener {
            if (graph.state.value.status == TrackingStatus.Active) host.open(Page.Tracking)
            else host.trackingAction()
        }
        view.allApps.setTextColor(accent)
        view.trackingAction.setTextColor(accent)
        view.goalLabel.setTextColor(host.accentOn(host.getColor(R.color.hero)))
        view.goalProgress.progressTintList = ColorStateList.valueOf(host.accentOn(host.getColor(R.color.goal_track), 3.0))
        var dayRows = emptyList<DaySummary>()
        var goal = DailyGoal()
        var current = calendar.value
        var recordedApps = emptyList<AppSummary>()
        var lastOpening: Long? = null
        var previousDate: LocalDate? = null

        fun update() {
            val state = graph.state.value
            val settings = graph.settings.state.value
            val elapsed = SystemClock.elapsedRealtime()
            val total = (dayRows.find { it.day == current.epochDay }?.duration ?: 0) +
                state.activeMillisSince(current.start, elapsed)
            val openings = (dayRows.find { it.day == current.epochDay }?.openings ?: 0) +
                if (state.active?.countsOpening == true && state.active.start >= current.start) 1 else 0
            changeText(view.total, durationText(total))
            if (openings != lastOpening) {
                view.openings.text = openings.toString()
                lastOpening = openings
            }
            val yesterday = dayRows.find { it.day == current.epochDay - 1 }
            view.comparison.isVisible = yesterday != null
            if (yesterday != null) {
                val delta = total - yesterday.duration
                val difference = if (delta == 0L) "Same as yesterday" else
                    "${durationText(kotlin.math.abs(delta))} ${if (delta > 0) "more" else "less"} than yesterday"
                changeText(view.comparison, difference)
            }
            view.goalProgress.isVisible = goal.minutes > 0
            if (goal.minutes > 0) view.goalProgress.progress = (total * 100 / (goal.minutes * 60_000L)).coerceAtMost(100).toInt()
            changeText(view.goalLabel, if (goal.minutes == 0) "Set a daily goal"
                else "${durationText(total)} of ${durationText(goal.minutes * 60_000L)} goal")
            val status = when (state.status) {
                TrackingStatus.Active -> "Tracking on"
                TrackingStatus.Starting -> "Starting tracking"
                TrackingStatus.Paused -> "Paused"
                TrackingStatus.Interrupted -> "Tracking interrupted"
                TrackingStatus.Stopped -> if (settings.requestedTracking) "Tracking interrupted" else "Tracking off"
            }
            val timer = when {
                state.timerOnScreen -> "Timer visible"
                settings.overlay && Permissions.overlay(host) -> "Timer enabled"
                settings.overlay -> "Timer needs access"
                else -> "Timer off"
            }
            changeText(view.status, "$status\n$timer")
            changeText(view.trackingAction, when (state.status) {
                TrackingStatus.Active -> "Tracking controls"
                TrackingStatus.Starting -> "Starting…"
                TrackingStatus.Paused, TrackingStatus.Interrupted -> "Resume tracking"
                TrackingStatus.Stopped -> if (settings.requestedTracking) "Resume tracking" else "Start tracking"
            })
            view.trackingAction.isEnabled = state.status != TrackingStatus.Starting
            view.emptyApps.isVisible = recordedApps.isEmpty()
            if (previousDate != current.today) {
                view.date.text = current.today.format(DateTimeFormatter.ofPattern("EEEE, d MMM"))
                previousDate = current.today
            }
        }

        view.goalLabel.setOnClickListener { host.open(Page.Goals) }
        view.unlocks.text = "—"
        update()
        host.observe {
            val apps = UsageAdapter(graph.catalog, this) { host.open(Page.Details, it.pkg) }
            view.topApps.layoutManager = LinearLayoutManager(host)
            view.topApps.adapter = apps
            launch {
                calendar.collectLatest {
                    current = it
                    dayRows = emptyList()
                    dao.observeDays(it.epochDay - 1, it.epochDay).collect { rows -> dayRows = rows; update() }
                }
            }
            launch {
                calendar.flatMapLatest { dao.observeApps(it.epochDay, it.epochDay) }.collectLatest {
                    recordedApps = it
                    val rows = mapApps(it.take(5))
                    apps.submitList(rows)
                    update()
                }
            }
            launch {
                calendar.flatMapLatest { dao.observeUnlocks(it.epochDay, it.epochDay) }.collect {
                    view.unlocks.text = it.firstOrNull()?.count?.toString() ?: "—"
                }
            }
            launch { dao.observeGoal().collect { goal = it ?: DailyGoal(); update() } }
            launch { observeHourly(view.chart, null) }
            launch {
                combine(graph.state, graph.settings.state, host.permissionRefresh) { _, _, _ -> Unit }.collect { update() }
            }
            launch {
                while (true) {
                    delay(1_000)
                    if (!graph.settings.state.value.batterySaver || SystemClock.elapsedRealtime() / 1_000 % 3 == 0L) update()
                }
            }
        }
    }

    private fun apps(installed: Boolean) {
        val view = screenList()
        host.mount(view.root)
        if (installed) host.views.title.text = "App exclusions"
        val range = MutableStateFlow<DateRange?>(null)
        val search = MutableStateFlow("")
        val sort = MutableStateFlow(0)
        val category = MutableStateFlow("")
        val installedApps = MutableStateFlow(emptyList<AppSummary>())
        view.range.text = "Today"
        view.range.isVisible = !installed
        view.range.setOnClickListener {
            host.pickRange(range.value) { chosen ->
                range.value = chosen
                view.range.text = chosen?.label ?: "Today"
            }
        }
        view.search.doAfterTextChanged { search.value = it.toString().trim() }
        view.sort.setOnClickListener {
            val choices = listOf("Most used", "Most opened", "App name")
            host.choose("Sort apps", choices, sort.value) {
                sort.value = it
                view.sort.text = choices[it]
            }
        }
        view.category.setOnClickListener {
            host.runAction {
                val categories = (standardCategories + dao.rules().map(AppRule::category)).filter(String::isNotBlank).distinct()
                host.choose("Filter by category", listOf("All categories", "Uncategorized") + categories) {
                    category.value = when (it) {
                        0 -> ""
                        1 -> "Uncategorized"
                        else -> categories[it - 2]
                    }
                    view.category.text = category.value.ifBlank { "Category" }
                }
            }
        }
        view.list.layoutManager = LinearLayoutManager(host)
        host.observe {
            val adapter = UsageAdapter(graph.catalog, this) { host.open(Page.Details, it.pkg) }
            view.list.adapter = adapter
            if (installed) launch {
                installedApps.value = graph.catalog.installed().map { AppSummary(it.pkg, 0, 0, it.label, null) }
            }
            val observed = if (installed) combine(installedApps, dao.observeRules()) { apps, rules ->
                val byPkg = rules.associateBy(AppRule::pkg)
                val found = apps.mapTo(mutableSetOf(), AppSummary::pkg)
                apps.map { it.copy(category = byPkg[it.pkg]?.category) } +
                    rules.filter { it.pkg !in found }.map { AppSummary(it.pkg, 0, 0, it.label, it.category) }
            } else combine(calendar, range) { day, filter -> filter ?: DateRange.presets(day.today).first() }
                .flatMapLatest { dao.observeApps(it.from, it.to) }
            combine(observed, search, sort, category) { items, query, order, filter ->
                val total = items.sumOf(AppSummary::duration)
                val matches = items
                    .filter { filter.isEmpty() || it.category.orEmpty().ifBlank { "Uncategorized" } == filter }
                    .filter { query.isEmpty() || it.pkg.contains(query, true) ||
                        label(it.pkg, it.label).contains(query, true) }
                val sorted = when (order) {
                    1 -> matches.sortedByDescending(AppSummary::openings)
                    2 -> matches.map { it.copy(label = label(it.pkg, it.label)) }.sortedBy { it.label?.lowercase() }
                    else -> matches
                }
                mapApps(sorted, total, installed)
            }.collectLatest {
                adapter.submitList(it)
                view.empty.isVisible = it.isEmpty()
                view.empty.text = if (search.value.isNotBlank() || category.value.isNotBlank()) "No apps match these filters."
                    else if (installed) "No visible apps are available." else "No usage recorded for this date range."
            }
        }
    }

    private fun insights() {
        val column = Column(host)
        column.mount()
        val selection = MutableStateFlow<DateRange?>(null)
        val range = column.row("Date range", "Last 7 days") {
            host.pickRange(selection.value) { selection.value = it }
        }
        column.row(host.getString(R.string.timeline), "Browse recorded foreground sessions") { host.open(Page.Timeline) }
        column.heading("Tracked time")
        val total = column.metric("0m")
        val average = column.copy("")
        val usage = UsageChart(host)
        column.place(usage, 8, host.dp(112))
        column.heading("App openings")
        val openings = UsageChart(host)
        column.place(openings, 5, host.dp(94))
        column.heading("Recorded unlocks")
        val unlocks = UsageChart(host)
        column.place(unlocks, 5, host.dp(94))
        column.heading("Most used apps")
        val apps = androidx.recyclerview.widget.RecyclerView(host).apply {
            layoutManager = LinearLayoutManager(host)
            isNestedScrollingEnabled = false
        }
        val noApps = column.copy("No recorded usage for these dates.")
        column.place(apps)
        column.heading("Usage by category")
        val categories = column.copy("")
        val categoryBalance = column.copy("")
        host.observe {
            val adapter = UsageAdapter(graph.catalog, this) { host.open(Page.Details, it.pkg) }
            apps.adapter = adapter
            val chosen = combine(calendar, selection) { day, filter -> filter ?: DateRange.presets(day.today)[2] }
            launch {
                chosen.collectLatest { chosenRange ->
                    range.settingCaption.text = chosenRange.label
                    dao.observeDays(chosenRange.from, chosenRange.to).collect { days ->
                        val duration = days.sumOf(DaySummary::duration)
                        total.text = durationText(duration)
                        // Days before the first recorded usage would understate the average.
                        val firstDay = maxOf(chosenRange.from, dao.firstDay() ?: chosenRange.from)
                        val completedDays = (minOf(calendar.value.epochDay, chosenRange.to) - firstDay + 1).coerceAtLeast(1)
                        val yesterday = days.find { it.day == calendar.value.epochDay - 1 }
                        val today = days.find { it.day == calendar.value.epochDay }
                        val comparison = if (today != null && yesterday != null) {
                            val delta = today.duration - yesterday.duration
                            if (delta == 0L) "\nSame as yesterday"
                            else "\n${durationText(kotlin.math.abs(delta))} ${if (delta > 0) "more" else "less"} today than yesterday"
                        } else ""
                        average.text = if (days.isEmpty()) "Daily average available after recording usage."
                            else "${durationText(duration / completedDays)} daily average$comparison"
                        showTrend(usage, chosenRange, days.associate { it.day to it.duration }, "app usage")
                        showTrend(openings, chosenRange, days.associate { it.day to it.openings }, "app openings", false)
                    }
                }
            }
            launch {
                chosen.collectLatest { chosenRange ->
                    dao.observeUnlocks(chosenRange.from, chosenRange.to).collect {
                        showTrend(unlocks, chosenRange, it.associate { day -> day.day to day.count }, "unlocks", false)
                    }
                }
            }
            launch {
                chosen.flatMapLatest { dao.observeApps(it.from, it.to) }.collectLatest {
                    noApps.isVisible = it.isEmpty()
                    adapter.submitList(mapApps(it.take(5), it.sumOf(AppSummary::duration)))
                }
            }
            launch {
                chosen.flatMapLatest { dao.observeCategories(it.from, it.to) }.collect {
                    categories.text = if (it.isEmpty()) "Category totals appear after recording app usage."
                        else it.joinToString("\n") { row -> "${row.category}   ${durationText(row.duration)}" }
                    val productive = it.find { row -> row.category.equals("Productive", ignoreCase = true) }?.duration ?: 0
                    val distracting = it.find { row -> row.category.equals("Distracting", ignoreCase = true) }?.duration ?: 0
                    categoryBalance.isVisible = productive > 0 && distracting > 0
                    if (categoryBalance.isVisible) {
                        categoryBalance.text = "${productive * 100 / (productive + distracting)}% productive across apps you marked Productive or Distracting."
                    }
                }
            }
        }
    }

    private fun details(pkg: String) {
        val column = Column(host)
        column.mount()
        val icon = ImageView(host).apply { scaleType = ImageView.ScaleType.FIT_START; importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO }
        column.place(icon, 2, host.dp(45))
        val title = column.text(pkg, R.style.Waqto_Text_Title, 6)
        val packageName = column.copy(pkg)
        packageName.isVisible = false
        column.heading("Today")
        val total = column.metric("0m")
        val live = column.copy("")
        val progress = column.copy("")
        column.heading("Hourly activity")
        val hourly = UsageChart(host)
        column.place(hourly, 7, host.dp(91))
        column.heading("Last 7 days")
        val weekly = UsageChart(host)
        column.place(weekly, 7, host.dp(96))
        val history = column.copy("")
        column.heading("App controls")
        var rule = AppRule(pkg)
        fun update(change: (AppRule) -> AppRule) = host.runAction(exclusive = false) {
            dao.saveRule(change(rule))
        }
        val tracking = column.toggle("Track this app", "Store interactive usage in Waqto.", true) { enable ->
            if (enable != rule.track) update { it.copy(track = enable) }
        }
        val overlay = column.toggle("Show floating timer", "Display the timer when this app is active.", true) { enable ->
            if (enable != rule.overlay) update { it.copy(overlay = enable) }
        }
        val category = column.row("Category", "Uncategorized") {
            val choices = listOf("Uncategorized") + standardCategories +
                listOfNotNull(rule.category.takeIf { it.isNotBlank() && it !in standardCategories }) + "Custom category"
            host.choose("App category", choices, choices.indexOf(rule.category.ifBlank { "Uncategorized" })) { index ->
                if (index == choices.lastIndex) {
                    host.input("Custom category", "Choose a name for this app’s category.", rule.category, 40) { value ->
                        if (value.isBlank()) "Enter a category name." else { update { it.copy(category = value) }; null }
                    }
                } else update { it.copy(category = if (index == 0) "" else choices[index]) }
            }
        }
        val goal = column.row("Daily app goal", "Off") {
            host.number("Daily app goal", "Minutes per reporting day. Enter 0 to turn it off.", rule.goalMinutes, 0..1440) { minutes ->
                update { it.copy(goalMinutes = minutes) }
            }
        }
        val reminder = column.row("Continuous-session reminder", "Use overall default") {
            host.number("Continuous-session reminder", "Minutes in a single session. Enter 0 to use the overall default.",
                rule.reminderMinutes, 0..1440) { minutes -> update { it.copy(reminderMinutes = minutes) } }
        }
        column.row("Delete app history", "Permanently remove this app’s sessions.") {
            host.confirm("Delete this app’s history?", "Its usage and opening counts will be removed from this device.", "Delete") {
                host.runAction { graph.repository.deleteApp(pkg); host.toast("App history deleted.") }
            }
        }
        var day = calendar.value
        var summary: DaySummary? = null
        fun updateTotals() {
            val state = graph.state.value
            val own = state.active?.pkg == pkg
            val value = (summary?.duration ?: 0) +
                if (own) state.activeMillisSince(day.start, SystemClock.elapsedRealtime()) else 0
            changeText(total, durationText(value))
            val opening = (summary?.openings ?: 0) + if (own && state.active?.countsOpening == true) 1 else 0
            val active = if (own) " · Current session ${durationText(state.currentMillis(SystemClock.elapsedRealtime()))}" else ""
            changeText(live, "$opening ${if (opening == 1L) "opening" else "openings"}$active")
            progress.isVisible = rule.goalMinutes > 0
            if (rule.goalMinutes > 0) changeText(progress, "${durationText(value)} of ${durationText(rule.goalMinutes * 60_000L)} goal")
        }
        updateTotals()
        host.observe {
            launch {
                val app = graph.catalog.identity(pkg)
                title.text = app.label
                packageName.isVisible = app.label != pkg
                host.views.title.text = "App details"
                icon.setImageResource(R.drawable.ic_apps)
                icon.setColorFilter(host.accent())
                graph.catalog.icon(pkg)?.let {
                    icon.clearColorFilter()
                    icon.setImageBitmap(it)
                }
            }
            launch {
                dao.observeRules().collect {
                    rule = it.find { item -> item.pkg == pkg } ?: AppRule(pkg)
                    tracking.toggle.isChecked = rule.track
                    overlay.toggle.isChecked = rule.overlay
                    category.settingCaption.text = rule.category.ifBlank { "Uncategorized" }
                    goal.settingCaption.text = if (rule.goalMinutes == 0) "Off" else "${rule.goalMinutes} min"
                    reminder.settingCaption.text = if (rule.reminderMinutes == 0) "Use overall default" else "${rule.reminderMinutes} min"
                    updateTotals()
                }
            }
            launch { observeHourly(hourly, pkg) }
            launch {
                calendar.collectLatest { calendarState ->
                    day = calendarState
                    dao.observeAppDays(pkg, day.epochDay - 6, day.epochDay).collect { days ->
                        summary = days.find { it.day == day.epochDay }
                        val range = DateRange.presets(day.today)[2]
                        showTrend(weekly, range, days.associate { it.day to it.duration }, "app usage")
                        val formatter = DateTimeFormatter.ofPattern("EEE, d MMM")
                        history.text = if (days.isEmpty()) "No recorded usage this week." else
                            days.asReversed().joinToString("\n") { row ->
                                "${LocalDate.ofEpochDay(row.day).format(formatter)}   ${durationText(row.duration)}"
                            }
                        updateTotals()
                    }
                }
            }
            launch {
                while (true) {
                    delay(if (graph.settings.state.value.batterySaver) 3_000 else 1_000)
                    updateTotals()
                }
            }
        }
    }

    private fun timeline() {
        val view = screenList()
        host.mount(view.root)
        view.search.isVisible = false
        view.sort.isVisible = false
        view.category.isVisible = false
        val date = MutableStateFlow(calendar.value.today)
        val page = MutableStateFlow(0)
        val reload = MutableStateFlow(0)
        val cursors = mutableListOf(Long.MAX_VALUE to "")
        val byId = mutableMapOf<String, SessionRow>()
        view.range.text = shortDate(date.value)
        view.range.setOnClickListener {
            host.pickDate(date.value) {
                cursors.clear()
                cursors.add(Long.MAX_VALUE to "")
                page.value = 0
                date.value = it
                view.range.text = shortDate(it)
            }
        }
        view.sort.isVisible = true
        view.sort.text = "Newer"
        view.sort.setOnClickListener { if (page.value > 0) page.value-- }
        view.more.text = "Older sessions"
        view.more.setOnClickListener { if (page.value + 1 < cursors.size) page.value++ }
        view.list.layoutManager = LinearLayoutManager(host)
        host.observe {
            val adapter = UsageAdapter(graph.catalog, this) { item ->
                val row = byId[item.key] ?: return@UsageAdapter
                host.choose(item.name, listOf("Open app details", "Delete session")) { action ->
                    if (action == 0) host.open(Page.Details, item.pkg)
                    else host.confirm("Delete this session?", "This removes the recorded usage interval.", "Delete") {
                        host.runAction {
                            graph.repository.deleteSession(row)
                            reload.value++
                            host.toast("Session deleted.")
                        }
                    }
                }
            }
            view.list.adapter = adapter
            combine(date, page, reload) { selected, index, _ -> selected to index }.collectLatest { (selected, index) ->
                val mark = cursors.getOrElse(index) { Long.MAX_VALUE to "" }
                val result = dao.timeline(selected.toEpochDay(), mark.first, mark.second, 51)
                val rows = result.take(50)
                val next = rows.lastOrNull()
                if (result.size > 50 && next != null) {
                    val cursor = next.start to next.id
                    if (index + 1 == cursors.size) cursors.add(cursor)
                    else cursors[index + 1] = cursor
                }
                view.more.isVisible = result.size > 50
                view.sort.isEnabled = index > 0
                view.empty.isVisible = rows.isEmpty()
                view.empty.text = "No sessions recorded for this page."
                byId.clear()
                rows.associateByTo(byId, SessionRow::id)
                val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
                val items = rows.map {
                    UsageItem(it.id, it.pkg, label(it.pkg, null),
                        "${time.format(Instant.ofEpochMilli(it.start))} – ${time.format(Instant.ofEpochMilli(it.end))}",
                        durationText(it.duration))
                }
                adapter.submitList(items) { view.list.scrollToPosition(0) }
            }
        }
    }

    private suspend fun observeHourly(chart: UsageChart, pkg: String?) {
        calendar.collectLatest { day ->
            val end = day.reporting.startOf(day.today.plusDays(1))
            val start = day.start
            val localTime = DateTimeFormatter.ofPattern("HH:mm").withZone(day.reporting.zone)
            dao.observeHours(day.epochDay, start, end, pkg).collect { hours ->
                chart.submit(hours.map { it.total }.toLongArray(),
                    hours.map { localTime.format(Instant.ofEpochMilli(start + it.slot * 3_600_000L)) },
                    accent = accent)
            }
        }
    }

    private fun showTrend(chart: UsageChart, range: DateRange, values: Map<Long, Long>, unit: String, duration: Boolean = true) {
        val count = range.to - range.from + 1
        val chunk = (count + 29) / 30
        val slots = ((count + chunk - 1) / chunk).toInt()
        val bins = LongArray(slots)
        for ((day, value) in values) {
            if (day in range.from..range.to) bins[((day - range.from) / chunk).toInt()] += value
        }
        val pattern = DateTimeFormatter.ofPattern(if (slots <= 7) "EEE" else "d MMM")
        val labels = List(slots) { LocalDate.ofEpochDay(range.from + it * chunk).format(pattern) }
        chart.submit(bins, labels, unit, duration, accent)
    }

    private suspend fun label(pkg: String, cached: String?) =
        cached?.takeIf(String::isNotBlank) ?: graph.catalog.identity(pkg).label

    private suspend fun mapApps(items: List<AppSummary>, total: Long = 0, installed: Boolean = false): List<UsageItem> =
        items.map {
            val percent = if (total > 0 && it.duration > 0) " · ${it.duration * 100 / total}%" else ""
            val openings = "${it.openings} ${if (it.openings == 1L) "opening" else "openings"}$percent"
            UsageItem(it.pkg, it.pkg, label(it.pkg, it.label),
                if (installed) it.category.orEmpty().ifBlank { it.pkg } else openings,
                if (installed) "" else durationText(it.duration))
        }

    private fun screenList() = ScreenListBinding.inflate(host.layoutInflater).apply {
        for (button in listOf(range, sort, category, more)) button.setTextColor(accent)
        host.tintInput(search)
    }

    private fun changeText(view: android.widget.TextView, text: String) {
        if (view.text != text) view.text = text
    }

    companion object {
        val standardCategories = listOf("Productive", "Distracting", "Education", "Work", "Social media", "Entertainment", "Gaming", "Utilities", "Other")
    }
}
