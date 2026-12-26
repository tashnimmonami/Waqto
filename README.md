# Waqto

**Own your time.** Waqto is a free, open-source Android app that measures interactive app usage and shows it in a small floating timer. Tracking works offline, and usage records stay in private storage on your device.

## What you can do

- See tracked time, app openings, recorded unlocks, and hourly activity.
- Keep a small floating timer over the app you use. It can show today’s app total or the current session. Drag it anywhere on the screen, and long-press it for timer settings.
- Add home screen widgets: a 24-hour day dial with goal progress, a today overview with an hourly chart, and your most used apps.
- Browse app details, usage by date and category, and a paginated session timeline.
- Set overall or per-app daily goals and continuous-session reminders.
- Exclude apps from tracking or hide only their timers.
- Check for a new version and install it from Settings, and share Waqto’s APK or its download link.
- Set a reporting-day reset time and data retention. Export CSV or a versioned JSON backup and merge a backup through the system file picker.

## Screenshots

<p>
  <img src="docs/screenshots/today.png" alt="Waqto Today dashboard with tracked time and hourly activity" width="260">
  <img src="docs/screenshots/floating-timer.png" alt="Small floating Waqto timer over a test app" width="260">
  <img src="docs/screenshots/widgets.png" alt="Day dial, Today overview, and Most used apps widgets on a home screen with sample data" width="420">
</p>

## Android and permissions

Waqto supports Android 10 and newer. Version 1.0 targets Android 17 (API 37).

| Permission | Purpose |
| --- | --- |
| Usage access | Required for interactive foreground app tracking. Android supplies activity and screen-state events. |
| Display over other apps | Optional. Draws the timer with Android’s application-overlay API. |
| Notifications | Optional on supported Android versions. Enables the notification with tracking controls and usage reminders. Android can still show a foreground-service indicator. |
| Receive boot completed | Used to resume tracking after unlock when you enable automatic resumption. After a Waqto update, tracking resumes if it was on. |
| Internet | Used only when you tap **Check for updates** or download an update. Waqto contacts GitHub and sends no usage data. |
| Install unknown apps | Optional. Lets Waqto hand a downloaded update to Android’s installer, which asks you to confirm. |
| Foreground service and special use | Run the user-enabled tracking and timer service with Android’s required controls and disclosure. |

See the [privacy policy](PRIVACY.md) for data and retention details.

## Build and install

Install JDK 17, Android SDK Platform 37.0, and Android SDK Build-Tools 36.0.0. Set `ANDROID_HOME` to the SDK location or create a local `local.properties` with `sdk.dir`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
tools/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On a phone, enable USB debugging to use ADB. For direct installation, copy the debug APK to the phone, open it using a file manager, and allow that app to install the APK if Android asks. In Waqto, grant **Usage access**, optionally grant **Display over other apps** and notifications, then tap **Start tracking**. Release builds enable R8 and resource shrinking. Release APKs require signing before installation.

```sh
./gradlew :app:connectedDebugAndroidTest
```

[Verification](docs/VERIFICATION.md) describes the device checks and how to repeat them. [Contributing](CONTRIBUTING.md) covers local development and the release checklist.

## Architecture and Android limits

The single app module uses Kotlin, native XML layouts, View Binding, RecyclerView, and AndroidX ViewModel. The foreground service reads a bounded, overlapping stream of Android usage events. A session state machine maintains one foreground app at a time. Room writes sessions, daily totals, unlocks and the recovery checkpoint in a transaction. Preferences DataStore stores local settings. Active durations use elapsed time, and reporting days use wall-clock timestamps.

Tracked app time measures eligible foreground app usage. It can differ from device screen-on time. Android exposes activity lifecycle events rather than touch focus. Split-screen, picture-in-picture, some calls, launcher and recent-apps transitions, delayed events, and interrupted services can affect accuracy. Recovery uses a bounded lookback and may leave gaps. Event queries cover at most 30 minutes per read, including after long suspensions. Manually setting a new time, timezone, or reporting reset applies prospectively, and existing reporting dates are kept.

The timer can be placed over the status and navigation bars, but Android sends touches there to the system instead of the timer. To move it from one of those places, choose a position under **Settings > Floating timer > Timer position**. Status bar icons can cover the timer.

Android can hide overlays on protected surfaces. Waqto suppresses the timer on known system screens and lets you exclude other apps individually. Games are recognized when app-category metadata is visible. Usage access provides no reliable signal for full-screen video. Android, device manufacturers, permission revocations, and force stop can interrupt tracking. Start it again from the app if the dashboard reports an interruption.

Waqto declares the Android [special-use foreground service type](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use). Google Play reviews each declaration. Approval and OEM background behavior require separate verification.

## License

[Apache License 2.0](LICENSE)
