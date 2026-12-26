package com.tashnimmonami.waqto.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.core.Permissions
import com.tashnimmonami.waqto.data.Appearance
import com.tashnimmonami.waqto.data.Options
import com.tashnimmonami.waqto.databinding.ActivityMainBinding
import com.tashnimmonami.waqto.databinding.NavItemBinding
import com.tashnimmonami.waqto.domain.TrackingStatus
import com.tashnimmonami.waqto.export.BackupFiles
import com.tashnimmonami.waqto.service.TrackingService
import com.tashnimmonami.waqto.widget.Widgets
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal enum class Page(val title: String, val icon: Int = 0) {
    Today("Waqto", R.drawable.ic_today),
    Apps("Applications", R.drawable.ic_apps),
    Insights("Insights", R.drawable.ic_insights),
    Settings("Settings", R.drawable.ic_settings),
    Details("App details"),
    Timeline("Timeline"),
    Timer("Floating timer"),
    Privacy("Privacy"),
    Files("Data and backups"),
    Goals("Goals and reminders"),
    Tracking("Tracking"),
    Appearance("Appearance"),
    Battery("Battery and performance"),
    Widgets("Home screen widgets"),
    Permissions("Permissions"),
    Diagnostics("Diagnostics"),
    About("About Waqto"),
    Updates("App updates"),
    Share("Share Waqto"),
    Developer("Developer"),
    Onboarding("Waqto"),
}

internal data class Destination(val page: Page, val argument: String = "")

internal class LocalOpen : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: android.content.Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal class LocalSave(mimeType: String) : ActivityResultContracts.CreateDocument(mimeType) {
    override fun createIntent(context: android.content.Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

class MainActivity : AppCompatActivity() {
    internal val model: UsageViewModel by viewModels()
    internal val graph get() = model.graph
    internal lateinit var views: ActivityMainBinding
        private set
    internal val permissionRefresh = MutableStateFlow(0)
    private val pages = mutableListOf(Destination(Page.Today))
    private var screenJob: Job? = null
    private var stackRestored = false
    internal var onboardingStep = 0
    internal var onboardingHistory = false
    internal var onboardingBoot = false
    internal var onboardingTrack = true
    internal var onboardingTimer = true
    private var exportRange: DateRange? = null
    private var busy = false
    private var initialized = false
    private var accentSeed = AccentColors.LIME
    private var actionAccent = AccentColors.LIME

    private val notificationAccess = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        permissionRefresh.value++
    }
    private val systemSettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        permissionRefresh.value++
    }
    private val backupPicker = registerForActivityResult(LocalOpen()) { uri ->
        if (uri != null) confirm("Merge local backup?", "Waqto adds new history and keeps the goal and app rules you set here. Duplicate, overlapping, and expired sessions are skipped.", "Merge") {
            runAction {
                val report = BackupFiles(applicationContext).merge(uri)
                toast("Added ${report.added} sessions. Skipped ${report.skipped}.")
            }
        }
    }
    private val jsonPicker = registerForActivityResult(LocalSave("application/json")) { uri -> if (uri != null) export(uri, true) }
    private val csvPicker = registerForActivityResult(LocalSave("text/csv")) { uri -> if (uri != null) export(uri, false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        views = ActivityMainBinding.inflate(layoutInflater)
        setContentView(views.root)
        ViewCompat.setOnApplyWindowInsetsListener(views.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, maxOf(safe.bottom, ime.bottom))
            insets
        }
        views.up.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pages.last().page == Page.Onboarding && onboardingStep > 0) {
                    onboardingStep--
                    render()
                } else if (pages.size > 1) {
                    pages.removeAt(pages.lastIndex)
                    render()
                } else if (pages.last().page != Page.Today && pages.last().page != Page.Onboarding) {
                    top(Page.Today)
                } else {
                    finish()
                }
            }
        })
        restore(savedInstanceState)
        lifecycleScope.launch {
            val settings = graph.settings.current()
            if (!stackRestored && !settings.onboarded) {
                pages.clear()
                pages.add(Destination(Page.Onboarding))
            } else if (!stackRestored) {
                showRequested(intent)
            }
            accentSeed = settings.accentColor
            applyAppearance(settings.appearance)
            initialized = true
            render()
            launch {
                graph.settings.changes.collect { actual ->
                    applyAppearance(actual.appearance)
                    if (accentSeed != actual.accentColor) {
                        accentSeed = actual.accentColor
                        render()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    model.updateCalendar()
                    delay(2_000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        graph.catalog.foreground()
        permissionRefresh.value++
        model.updateCalendar()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (initialized && pages.first().page != Page.Onboarding && showRequested(intent)) render()
    }

    override fun onStop() {
        super.onStop()
        // Goals, colors, and deletions made here also affect widgets.
        Widgets.refresh(this)
    }

    /** Opens the screen requested by the floating timer or a widget. */
    private fun showRequested(intent: Intent?): Boolean {
        val requested = when (intent?.action) {
            TIMER_SETTINGS -> listOf(Destination(Page.Settings), Destination(Page.Timer))
            OPEN_TODAY -> listOf(Destination(Page.Today))
            OPEN_APPS -> listOf(Destination(Page.Apps))
            else -> return false
        }
        pages.clear()
        pages.addAll(requested)
        return true
    }

    private fun applyAppearance(appearance: Appearance) {
        val mode = when (appearance) {
            Appearance.System -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            Appearance.Dark -> AppCompatDelegate.MODE_NIGHT_YES
            Appearance.Light -> AppCompatDelegate.MODE_NIGHT_NO
        }
        val current = delegate.localNightMode
        if (appearance == Appearance.System && current == AppCompatDelegate.MODE_NIGHT_UNSPECIFIED) return
        if (current != mode) delegate.localNightMode = mode
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (initialized) {
            outState.putStringArrayList("pages", ArrayList(pages.map { "${it.page.name}|${it.argument}" }))
        }
        outState.putInt("onboarding", onboardingStep)
        outState.putBoolean("history", onboardingHistory)
        outState.putBoolean("boot", onboardingBoot)
        outState.putBoolean("track", onboardingTrack)
        outState.putBoolean("timer", onboardingTimer)
        exportRange?.let { outState.putLongArray("export", longArrayOf(it.from, it.to)) }
        super.onSaveInstanceState(outState)
    }

    private fun restore(state: Bundle?) {
        val restored = state?.getStringArrayList("pages").orEmpty().mapNotNull { entry ->
            val page = Page.entries.find { it.name == entry.substringBefore('|') } ?: return@mapNotNull null
            Destination(page, entry.substringAfter('|', ""))
        }
        if (restored.isNotEmpty()) {
            pages.clear()
            pages.addAll(restored)
            stackRestored = true
        }
        onboardingStep = state?.getInt("onboarding") ?: 0
        onboardingHistory = state?.getBoolean("history") ?: false
        onboardingBoot = state?.getBoolean("boot") ?: false
        onboardingTrack = state?.getBoolean("track", true) ?: true
        onboardingTimer = state?.getBoolean("timer", true) ?: true
        state?.getLongArray("export")?.let {
            exportRange = DateRange("Selected dates", LocalDate.ofEpochDay(it[0]), LocalDate.ofEpochDay(it[1]))
        }
    }

    internal fun top(page: Page, argument: String = "") {
        pages.clear()
        pages.add(Destination(page, argument))
        render()
    }

    internal fun open(page: Page, argument: String = "") {
        val next = Destination(page, argument)
        if (pages.lastOrNull() != next) pages.add(next)
        render()
    }

    internal fun render() {
        if (!initialized) return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        actionAccent = AccentColors.onAppSurface(accentSeed, getColor(R.color.surface), lightTheme = !night)
        screenJob?.cancel()
        views.content.removeAllViews()
        val destination = pages.last()
        views.title.text = destination.page.title
        val onboarding = destination.page == Page.Onboarding
        views.up.isVisible = pages.size > 1 || (onboarding && onboardingStep > 0)
        views.toolbar.isVisible = !onboarding || onboardingStep > 0
        views.brandMark.isVisible = destination.page == Page.Today || onboarding
        views.brandMark.setColorFilter(accent())
        val root = pages.first().page
        views.navigation.isVisible = !onboarding
        views.navLine.isVisible = !onboarding
        if (!onboarding) setupNavigation(root)
        when (destination.page) {
            Page.Onboarding -> OnboardingScreen(this).show()
            Page.Today, Page.Apps, Page.Insights, Page.Details, Page.Timeline ->
                UsageScreens(this).show(destination)
            else -> SettingsScreens(this).show(destination.page)
        }
        ViewCompat.setAccessibilityPaneTitle(views.content, destination.page.title)
    }

    private fun setupNavigation(selected: Page) {
        views.navigation.removeAllViews()
        val color = accent()
        for (page in listOf(Page.Today, Page.Apps, Page.Insights, Page.Settings)) {
            val item = NavItemBinding.inflate(layoutInflater, views.navigation, false)
            val label = getString(when (page) {
                Page.Today -> R.string.today
                Page.Apps -> R.string.apps
                Page.Insights -> R.string.insights
                else -> R.string.settings
            })
            val tint = if (page == selected) color else getColor(R.color.muted)
            item.navIcon.setImageResource(page.icon)
            item.navIcon.setColorFilter(tint)
            item.navLabel.text = label
            item.navLabel.setTextColor(tint)
            item.root.contentDescription = label
            item.root.isSelected = page == selected
            item.root.setOnClickListener { if (pages.last() != Destination(page)) top(page) }
            views.navigation.addView(item.root)
        }
    }

    internal fun mount(view: View) {
        views.content.addView(view)
    }

    internal fun observe(block: suspend CoroutineScope.() -> Unit) {
        screenJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED, block)
        }
    }

    internal fun accent(): Int = actionAccent

    internal fun accentOn(background: Int, minimum: Double = 4.5): Int =
        AccentColors.readableOn(accentSeed, background, minimum)

    internal fun tintActions(dialog: AlertDialog) {
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
            .forEach { dialog.getButton(it)?.setTextColor(accent()) }
    }

    internal fun tintInput(view: android.widget.EditText) {
        if (Build.VERSION.SDK_INT >= 29) {
            view.textCursorDrawable?.let { cursor ->
                val tinted = DrawableCompat.wrap(cursor.mutate())
                tinted.setTintList(ColorStateList.valueOf(accent()))
                view.textCursorDrawable = tinted
            }
        }
    }

    /** Exclusive actions are ignored while another one runs. Short preference writes are never dropped. */
    internal fun runAction(exclusive: Boolean = true, action: suspend () -> Unit) {
        lifecycleScope.launch {
            if (exclusive && busy) return@launch
            if (exclusive) busy = true
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: IllegalArgumentException) {
                message("Waqto couldn’t complete this action", error.message ?: "The supplied data is invalid.")
            } catch (error: IOException) {
                message("File or storage error", error.message ?: "Android could not read or write the selected file.")
            } catch (_: RuntimeException) {
                message("Waqto couldn’t complete this action", "Android or local storage returned an error.")
            } finally {
                if (exclusive) busy = false
            }
        }
    }

    internal fun updateSettings(change: (Options) -> Options) = runAction(exclusive = false) { graph.settings.update(change) }

    internal fun trackingAction(history: Boolean = false) = runAction {
        if (!Permissions.usage(this)) {
            message("Usage access is required", "Android shares app names and foreground activity through Usage access.",
                "Open settings") { requestUsage() }
            return@runAction
        }
        val status = graph.state.value.status
        if (status == TrackingStatus.Active || status == TrackingStatus.Starting) return@runAction
        graph.settings.update { it.copy(requestedTracking = true) }
        if (status == TrackingStatus.Paused) TrackingService.command(this, TrackingService.RESUME)
        else TrackingService.requestStart(this, history)
    }

    internal fun requestUsage() = system(Permissions.usageSettings())
    internal fun requestOverlay() = system(Permissions.overlaySettings(this))
    internal fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !Permissions.notifications(this) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notificationAccess.launch(Manifest.permission.POST_NOTIFICATIONS)
        else system(Permissions.notificationSettings(this))
    }

    internal fun requestInstalls() = system(
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)),
    )

    internal fun openLink(address: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        } catch (_: ActivityNotFoundException) {
            message("No browser found", "Open this address on another device:\n$address")
        }
    }

    private fun system(intent: Intent) {
        try {
            systemSettings.launch(intent)
        } catch (_: ActivityNotFoundException) {
            toast("This settings screen is unavailable on this device.")
        }
    }

    internal fun beginExport(json: Boolean, range: DateRange?) {
        confirm("Export sensitive history?", "The chosen file contains package names, activity times and durations. A JSON backup also contains app rules, recorded unlocks and goals.", "Choose file") {
            exportRange = range
            val name = "waqto-${LocalDate.now()}"
            try {
                if (json) jsonPicker.launch("$name.json") else csvPicker.launch("$name.csv")
            } catch (_: ActivityNotFoundException) {
                toast("No system file picker is available.")
            }
        }
    }

    private fun export(uri: Uri, json: Boolean) {
        val range = exportRange
        runAction {
            BackupFiles(applicationContext).export(uri, json, range?.from ?: Long.MIN_VALUE + 1, range?.to ?: Long.MAX_VALUE)
            toast("Exported to the selected file.")
        }
    }

    internal fun beginImport() {
        try {
            backupPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        } catch (_: ActivityNotFoundException) {
            toast("No system file picker is available.")
        }
    }

    internal fun confirm(title: String, detail: String, action: String, accept: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("Cancel", null)
            .setPositiveButton(action) { _, _ -> accept() }.show().also(::tintActions)
    }

    internal fun message(title: String, detail: String, action: String = "OK", accept: (() -> Unit)? = null) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail)
            .setPositiveButton(action) { _, _ -> accept?.invoke() }.show().also(::tintActions)
    }

    internal fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        const val TIMER_SETTINGS = "com.tashnimmonami.waqto.TIMER_SETTINGS"
        const val OPEN_TODAY = "com.tashnimmonami.waqto.OPEN_TODAY"
        const val OPEN_APPS = "com.tashnimmonami.waqto.OPEN_APPS"
    }
}
