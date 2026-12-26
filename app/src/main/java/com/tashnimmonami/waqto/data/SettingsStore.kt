package com.tashnimmonami.waqto.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tashnimmonami.waqto.core.AccentColors
import com.tashnimmonami.waqto.domain.ReportingTime
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.waqtoPreferences by preferencesDataStore("waqto")

enum class Appearance { System, Dark, Light }
enum class TimerFormat { Automatic, Minutes, Hours }
enum class TimerMode { Today, Session }

data class Options(
    val onboarded: Boolean = false,
    val requestedTracking: Boolean = false,
    val overlay: Boolean = false,
    val resumeOnBoot: Boolean = false,
    val appearance: Appearance = Appearance.System,
    val accentColor: Int = AccentColors.LIME,
    val batterySaver: Boolean = false,
    val hideInSaver: Boolean = false,
    val hideInGames: Boolean = false,
    val resetMinute: Int = 0,
    val retention: Int = 0,
    val timerMode: TimerMode = TimerMode.Today,
    val timerFormat: TimerFormat = TimerFormat.Automatic,
    val timerSize: Int = 1,
    val textSize: Int = 14,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val backgroundColor: Int = 0xFF151515.toInt(),
    val opacity: Int = 94,
    val radius: Int = 20,
    val icon: Boolean = true,
    val snap: Boolean = false,
    val warning: Boolean = true,
    val positionX: Int = 1000,
    val positionY: Int = 1000,
    val continuousReminder: Int = 0,
    val warningThreshold: Int = 80,
) {
    fun reporting() = ReportingTime(ZoneId.systemDefault(), resetMinute)
}

class SettingsStore(context: Context, scope: CoroutineScope, report: (String) -> Unit) {
    private val store = context.waqtoPreferences
    private val access = Mutex()
    private val latest = MutableStateFlow<Options?>(null)

    /** Observers share this value because collecting DataStore while a save is running can miss that save. */
    val changes: Flow<Options> = latest.filterNotNull()

    val state = changes.stateIn(scope, SharingStarted.Eagerly, Options())

    init {
        scope.launch {
            access.withLock {
                latest.value = decode(try {
                    store.data.first()
                } catch (_: IOException) {
                    report("Settings could not be read.")
                    emptyPreferences()
                })
            }
        }
    }

    suspend fun current() = changes.first()

    /** A save that has started finishes even if the screen that asked for it closes. */
    suspend fun update(change: (Options) -> Options) = access.withLock {
        withContext(NonCancellable) { latest.value = decode(save(change)) }
    }

    private suspend fun save(change: (Options) -> Options): Preferences =
        store.edit { prefs ->
            val options = change(decode(prefs))
            prefs[onboarded] = options.onboarded
            prefs[tracking] = options.requestedTracking
            prefs[overlay] = options.overlay
            prefs[boot] = options.resumeOnBoot
            prefs[appearance] = options.appearance.name
            prefs[accentColor] = options.accentColor
            prefs.remove(legacyLimeAccent)
            prefs[saver] = options.batterySaver
            prefs[saverHide] = options.hideInSaver
            prefs[gameHide] = options.hideInGames
            prefs[reset] = options.resetMinute
            prefs[retention] = options.retention
            prefs[mode] = options.timerMode.name
            prefs[format] = options.timerFormat.name
            prefs[size] = options.timerSize
            prefs[textSize] = options.textSize
            prefs.remove(legacyTextSize)
            prefs[textColor] = options.textColor
            prefs[backgroundColor] = options.backgroundColor
            prefs[opacity] = options.opacity
            prefs[radius] = options.radius
            prefs[icon] = options.icon
            prefs[snap] = options.snap
            prefs[warning] = options.warning
            prefs[x] = options.positionX
            prefs[y] = options.positionY
            prefs[continuous] = options.continuousReminder
            prefs[threshold] = options.warningThreshold
        }

    private fun decode(p: Preferences): Options {
        val default = Options()
        val selectedAccent = p[accentColor]
            ?: if (p[legacyLimeAccent] == false) AccentColors.SOFT_GREEN else default.accentColor
        // Every save stored the former default of 15 sp, so only another size was chosen by someone.
        val savedTextSize = p[legacyTextSize]?.takeIf { it != 15 }
        return Options(
            p[onboarded] ?: default.onboarded, p[tracking] ?: default.requestedTracking,
            p[overlay] ?: default.overlay, p[boot] ?: default.resumeOnBoot,
            Appearance.entries.find { it.name == p[appearance] } ?: default.appearance,
            selectedAccent, p[saver] ?: default.batterySaver,
            p[saverHide] ?: default.hideInSaver, p[gameHide] ?: default.hideInGames,
            p[reset] ?: default.resetMinute, p[retention] ?: default.retention,
            TimerMode.entries.find { it.name == p[mode] } ?: default.timerMode,
            TimerFormat.entries.find { it.name == p[format] } ?: default.timerFormat,
            p[size] ?: default.timerSize, p[textSize] ?: savedTextSize ?: default.textSize,
            p[textColor] ?: default.textColor, p[backgroundColor] ?: default.backgroundColor,
            p[opacity] ?: default.opacity, p[radius] ?: default.radius, p[icon] ?: default.icon,
            p[snap] ?: default.snap, p[warning] ?: default.warning, p[x] ?: default.positionX,
            p[y] ?: default.positionY, p[continuous] ?: default.continuousReminder,
            p[threshold] ?: default.warningThreshold,
        )
    }

    private companion object {
        val onboarded = booleanPreferencesKey("onboarded")
        val tracking = booleanPreferencesKey("tracking_requested")
        val overlay = booleanPreferencesKey("overlay")
        val boot = booleanPreferencesKey("resume_on_boot")
        val appearance = stringPreferencesKey("appearance")
        val legacyLimeAccent = booleanPreferencesKey("lime_accent")
        val accentColor = intPreferencesKey("accent_rgb")
        val saver = booleanPreferencesKey("battery_saver")
        val saverHide = booleanPreferencesKey("hide_in_saver")
        val gameHide = booleanPreferencesKey("hide_in_games")
        val reset = intPreferencesKey("reset_minute")
        val retention = intPreferencesKey("retention")
        val mode = stringPreferencesKey("timer_mode")
        val format = stringPreferencesKey("timer_format")
        val size = intPreferencesKey("timer_size")
        val legacyTextSize = intPreferencesKey("text_size")
        val textSize = intPreferencesKey("timer_text_size")
        val textColor = intPreferencesKey("text_color")
        val backgroundColor = intPreferencesKey("background_color")
        val opacity = intPreferencesKey("opacity")
        val radius = intPreferencesKey("radius")
        val icon = booleanPreferencesKey("timer_icon")
        val snap = booleanPreferencesKey("snap_after_drag")
        val warning = booleanPreferencesKey("warning_colors")
        val x = intPreferencesKey("position_x")
        val y = intPreferencesKey("position_y")
        val continuous = intPreferencesKey("continuous_reminder")
        val threshold = intPreferencesKey("warning_threshold")
    }
}
