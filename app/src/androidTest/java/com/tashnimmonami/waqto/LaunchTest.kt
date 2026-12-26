package com.tashnimmonami.waqto

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withContentDescription
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tashnimmonami.waqto.ui.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaunchTest {
    @Test
    fun onboardingCanBeSkippedAndNavigationWorksWithoutPermissions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = runBlocking { context.waqto.settings.current() }
        try {
            runBlocking { context.waqto.settings.update { it.copy(onboarded = false) } }
            ActivityScenario.launch(MainActivity::class.java).use {
                waitForText("Own your time.")
                onView(withText("Skip setup")).perform(click())
                waitForText("Tracked app time")
                onView(withContentDescription("Insights")).perform(click())
                waitForText("Date range")
                onView(withContentDescription("Settings")).perform(click())
                waitForText("Floating timer")
            }
        } finally {
            runBlocking { context.waqto.settings.update { original } }
        }
    }

    @Test
    fun appsTabLeavesTheExclusionList() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = runBlocking { context.waqto.settings.current() }
        try {
            runBlocking { context.waqto.settings.update { it.copy(onboarded = true) } }
            ActivityScenario.launch(MainActivity::class.java).use {
                onView(withContentDescription("Settings")).perform(click())
                onView(withText("Application exclusions")).perform(click())
                waitForText("App exclusions")
                onView(withContentDescription("Apps")).perform(click())
                waitForText("Applications")
            }
        } finally {
            runBlocking { context.waqto.settings.update { original } }
        }
    }

    @Test
    fun settingsChangesAreSavedWhileALongActionRuns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = runBlocking { context.waqto.settings.current() }
        val finish = CompletableDeferred<Unit>()
        try {
            runBlocking { context.waqto.settings.update { it.copy(onboarded = true, snap = true) } }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var overlapped = false
                scenario.onActivity { activity ->
                    activity.runAction { finish.await() }
                    activity.runAction { overlapped = true }
                    activity.updateSettings { it.copy(snap = false) }
                }
                runBlocking {
                    withTimeout(20_000) { context.waqto.settings.changes.first { !it.snap } }
                }
                scenario.onActivity { assertEquals(false, overlapped) }
                finish.complete(Unit)
            }
        } finally {
            finish.complete(Unit)
            runBlocking { context.waqto.settings.update { original } }
        }
    }

    @Test
    fun manifestExcludesAccessibilityAndBroadPackageAccess() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pkg = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES)
        assertEquals(false, pkg.requestedPermissions.orEmpty().contains(Manifest.permission.QUERY_ALL_PACKAGES))
        assertEquals(false, pkg.services.orEmpty().any { it.permission == Manifest.permission.BIND_ACCESSIBILITY_SERVICE })
    }

    /** Screens can appear shortly after a tap, once a setting is saved or a list is loaded. */
    private fun waitForText(text: String) {
        val deadline = SystemClock.uptimeMillis() + 20_000
        while (true) {
            try {
                onView(withText(text)).check(matches(isDisplayed()))
                return
            } catch (error: Throwable) {
                if (SystemClock.uptimeMillis() > deadline) throw error
                SystemClock.sleep(100)
            }
        }
    }
}
