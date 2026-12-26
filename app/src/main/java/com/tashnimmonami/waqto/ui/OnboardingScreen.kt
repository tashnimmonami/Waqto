package com.tashnimmonami.waqto.ui

import android.widget.ImageView
import com.tashnimmonami.waqto.R
import com.tashnimmonami.waqto.core.Permissions
import kotlinx.coroutines.launch

internal class OnboardingScreen(private val host: MainActivity) {
    private val column = Column(host)

    fun show() {
        column.mount()
        when (host.onboardingStep) {
            0 -> {
                val icon = ImageView(host).apply {
                    setImageResource(R.drawable.ic_launcher_foreground)
                    setColorFilter(host.accent())
                    scaleType = ImageView.ScaleType.FIT_START
                    importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                column.place(icon, 22, host.dp(96))
                column.text("Waqto", R.style.Waqto_Text_Title, 6).textSize = 43f
                column.text(host.getString(R.string.tagline), R.style.Waqto_Text_Title, 8).textSize = 33f
                column.copy("See where your screen time goes. Keep a small timer on screen.")
            }
            1 -> {
                title("Your time stays yours.")
                column.copy("Waqto stores app usage on this device. Tracking works offline without accounts or ads.")
                column.copy("Android shares activity times and package names. Waqto collects no screen contents.")
            }
            2 -> {
                title("Allow Usage access")
                column.copy("Usage access lets Waqto measure when apps enter and leave the foreground.")
                val row = column.row("Open Usage access settings", "") { host.requestUsage() }
                row.settingCaption.visibility = android.view.View.VISIBLE
                observePermission { row.settingCaption.text = if (Permissions.usage(host)) "Granted" else "Required to measure app time" }
            }
            3 -> {
                title("Put the timer on screen")
                column.copy("Display over other apps lets Waqto show a small timer you can drag anywhere. You can use Waqto with this permission disabled.")
                val row = column.row("Open display-over-apps settings", "") { host.requestOverlay() }
                row.settingCaption.visibility = android.view.View.VISIBLE
                observePermission { row.settingCaption.text = if (Permissions.overlay(host)) "Granted" else "Optional" }
            }
            4 -> {
                title("Control tracking from notifications")
                column.copy("The ongoing tracking notification has actions to pause tracking, hide the timer and stop tracking.")
                val row = column.row("Allow notifications", "") { host.requestNotifications() }
                row.settingCaption.visibility = android.view.View.VISIBLE
                observePermission { row.settingCaption.text = if (Permissions.notifications(host)) "Allowed" else "Optional" }
            }
            5 -> {
                title("Choose what to enable")
                column.toggle("Track app usage", "Start tracking when setup finishes.", host.onboardingTrack) { host.onboardingTrack = it }
                column.toggle("Floating timer", "Show the timer when overlay access is granted.", host.onboardingTimer) { host.onboardingTimer = it }
                column.toggle("Import recent Android activity", "Read up to 24 hours of history available from Android.", host.onboardingHistory) { host.onboardingHistory = it }
                column.toggle("Resume after restart", "Resume if Android allows it after the device is unlocked.", host.onboardingBoot) { host.onboardingBoot = it }
            }
            else -> {
                title("You’re ready to go")
                val status = column.copy("")
                observePermission {
                    status.text = "Usage access  ${grant(Permissions.usage(host))}\n" +
                        "Floating timer access  ${grant(Permissions.overlay(host))}\n" +
                        "Notifications  ${grant(Permissions.notifications(host))}"
                }
            }
        }
        if (host.onboardingStep < 6) {
            column.primary(host.getString(R.string.next)) {
                host.onboardingStep++
                host.render()
            }
            if (host.onboardingStep == 0) column.secondary(host.getString(R.string.skip)) { finish(false) }
        } else {
            column.primary(if (host.onboardingTrack) "Finish and start tracking" else "Finish setup") {
                if (host.onboardingTrack && !Permissions.usage(host)) {
                    host.message("Usage access is off", "Grant Usage access to start tracking, or finish setup and start later.",
                        "Open settings") { host.requestUsage() }
                } else finish(host.onboardingTrack)
            }
            if (host.onboardingTrack) column.secondary("Finish without starting") { finish(false) }
        }
    }

    private fun finish(start: Boolean) = host.runAction {
        val active = host.graph.state.value.status == com.tashnimmonami.waqto.domain.TrackingStatus.Active
        host.graph.settings.update {
            it.copy(onboarded = true, requestedTracking = active || start,
                overlay = if (host.onboardingStep > 0) host.onboardingTimer else it.overlay,
                resumeOnBoot = if (host.onboardingStep > 0) host.onboardingBoot else it.resumeOnBoot)
        }
        host.top(Page.Today)
        if (start && !active) com.tashnimmonami.waqto.service.TrackingService.requestStart(host, host.onboardingHistory)
    }

    private fun title(heading: String) {
        column.text(heading, R.style.Waqto_Text_Title, 26)
    }

    private fun observePermission(update: () -> Unit) {
        host.observe {
            launch { host.permissionRefresh.collect { update() } }
        }
    }

    private fun grant(value: Boolean) = if (value) "On" else "Off"
}
