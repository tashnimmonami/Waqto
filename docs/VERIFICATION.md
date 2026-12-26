# Verification

## Build and tools

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
tools/verify-apk.sh app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:connectedDebugAndroidTest
```

Create AOSP emulators for API 29, 31, 33, 34, 35, and 37. Use 2,048 MB emulator RAM for a low-memory exercise. The smoke tool clears Waqto’s data and changes permission states on the selected disposable emulator. It starts Waqto through the setup UI, switches between two apps, times a session, locks and unlocks, and tests force stop, explicit resume, and permission revocation. The default test apps are Clock and Contacts. Supply `--first-app` and `--second-app` to use other installed apps.

```sh
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
tools/emulator-smoke.py emulator-5554
```

## Timer, updates, and sharing checks, 26 December 2026

These checks cover the floating timer, in-app updates, the Share and Developer pages, and a settings fix. Update tests used a release feed on the development computer. The published GitHub release was not tested because none existed yet.

| Check | Result |
| --- | --- |
| Build, unit tests, and lint | Debug and release builds succeeded. 27 unit tests passed. Lint reported 0 errors. Both APKs passed the manifest check. |
| Android instrumentation | 18 checks passed on API 29 and API 35. Three checks failed occasionally in earlier runs on a busy computer. The setup check looked for a screen just before it appeared, and the settings check counted a slow save as a missed one. The tests now wait for both. |
| Emulator smoke test | Passed on API 29 (31.257 s recorded, 0.650 s from the marker) and API 35 (31.812 s recorded, 0.658 s from the marker). |
| Settings during a save | A focused test showed that code starting to observe settings during a save could miss the new value in 2 of 200 tries. After the fix, 1,000 tries passed. |
| Floating timer | On API 29 with navigation buttons and API 35 with gesture navigation, the timer could be dragged to the middle, every edge, the status bar, and the bottom of the screen. It stayed there after switching apps, rotating, and updating the app. Dragging it back from a side edge did not trigger the Back gesture. Tapping it did nothing, and a long press opened its settings. Android does not pass touches to it over the status bar, so it was moved from there through Settings. The open keyboard covers it. |
| Unfinished Home swipe | On API 35, starting a Home swipe and returning to the app hid the timer and stopped recording in the previous build. The timer stayed with the fix, also on a Nothing A009P with Android 16. |
| In-app update | On API 35, version 1.0.0 downloaded and installed a test version 1.0.1 after Android’s confirmation. History was kept, tracking resumed, and the download was removed. Canceling left the update ready to install. A damaged file, a different signing key, the same version, and a missing release were each refused with a message. |
| Sharing and links | The download link opened Android’s share sheet, and every Developer link opened the correct address. No app on the API 35 emulator accepted an APK file. |
| Processor use | With the screen off, Waqto used 10 ms of processor time in 55 seconds on API 35 and held no wake lock, alarm, or job. On the Nothing A009P with the timer showing, a 30-second sample used 580 ms. Battery drain over a full day was not measured. |

## Follow-up checks, 26 December 2026

These checks were made on an earlier build that included widgets. The results in the next section are from the first build.

| Check | Result |
| --- | --- |
| Build, unit tests, and lint | Debug and release builds succeeded. 22 unit tests passed. Lint reported 0 errors. |
| Android instrumentation | 14 checks passed on API 29 with sample history, including widget layouts. On API 35, 14 checks passed before sample history was added. A later API 35 run had one failure caused by an ambiguous test selector, which was then corrected and passed on API 29. The settings-write check timed out twice on a busy API 29 emulator with a 5-second limit. It passed in later runs, and the limit is now 20 seconds. |
| Low memory, notification button, pause, and reset | On API 35, the timer stayed visible under memory pressure and returned to one-second updates within 318 seconds. Show timer worked after overlay access was denied and granted. Closing the paused process left tracking off. Reset cleared an earlier interruption. |
| Home screen widgets | On API 35, all three widgets were added from Settings, followed the accent color, opened the app, and updated after leaving another app. Widgets were not placed on a home screen on other versions. |
| Emulator smoke test | Passed on API 35 with an 8-second session, recorded within 0.933 s of the ADB marker. On API 29, ADB stopped responding partway through, so that run is incomplete. |
| Update and stop | On API 35, tracking resumed after an update with automatic resumption enabled. Interrupted tracking could be stopped. |
| Nothing A009P, Android 16 | An in-place update kept existing history. Settings usage, the timer over Calculator, setup navigation, and resuming from pause through setup worked. |

## Local build and emulator results

The installable local APK is `app/build/outputs/apk/release/waqto-1.0.0-local.apk`. The regular Gradle debug APK is `app/build/outputs/apk/debug/app-debug.apk`.

| Check | Result |
| --- | --- |
| Debug and shrinking-enabled release build | Successful with JDK 17, Gradle 9.6.0, Android Gradle Plugin 9.4.0, and SDK 37.0. |
| JVM unit tests | 15 passed. Includes one-second, thirty-second, and multi-minute event sequences, same-app transitions, rapid switches, locking, elapsed time, and DST/reset boundaries. |
| Android lint | 0 errors, 54 warnings. The report includes localization, pinned dependency updates, and resource suggestions. |
| Packaged manifests | Debug and release contained no Internet, Accessibility Service, or broad package visibility permission in this build. In-app updates later added the Internet and install permissions. Automatic backup is disabled. |
| Signed local APK | 1,797,432 bytes. The Android debug key was used to sign the shrinking-enabled build for local installation. The Gradle release output is unsigned. |
| Android instrumentation | Six checks passed on each of APIs 29, 31, 33, 34, 35, and 37. They covered onboarding/navigation, packaged permissions, session deduplication, transactional rollback, and JSON round-trip and repeat merge. On API 37 the launch and storage checks completed in separate runs. |

A 2 GiB Android 17 AOSP emulator was used for the live test. Two simple test apps emitted real foreground events. The measured session recorded **31.383 s**, within **0.540 s** of the ADB timing marker. Switching, screen-off persistence, five seconds without screen-off accumulation, timer restoration, and both Usage access and overlay permission revocation passed. The same smoke checks passed on Android 10 (5.649 s recorded, 0.380 s from the marker) and Android 15 (5.980 s recorded, 0.618 s from the marker). On Android 15, force stop removed the service and timer. Opening Waqto left tracking off until explicit resume. The signed, minified APK launched on Android 10 and 17. The final Android 10 smoke rerun included the bounded recovery read and recorded 6.572 s, 0.685 s from the timing marker, with force stop and explicit resume passing. Dragging, snapping, tapping to expand and collapse, long-press controls, landscape bounds, screen-off hiding, and opt-in boot resumption passed on that build.

| Emulator sample | Measurement |
| --- | ---: |
| Android 17 debug cold activity launch via `am start -W` | 2,137 ms |
| Android 17 debug dashboard PSS | 53.6 MiB |
| Android 17 debug background tracking PSS | 54.5 MiB |
| Android 17 signed minified APK cold activity launch | 1,546 ms |
| Android 17 signed minified APK background tracking PSS | 25.0 MiB |
| Android 10 debug cold activity launch | 1,314 ms |
| Android 10 debug dashboard PSS | 49.1 MiB |
| Android 10 debug background tracking PSS | 46.0 MiB |
| Android 10 final signed APK cold activity launch | 1,199 ms |
| Android 15 debug cold activity launch | 3,170 ms |
| Android 15 debug dashboard PSS | 52.7 MiB |
| Android 15 debug background tracking PSS | 52.6 MiB |

Across the six emulators, the 20,000-row fixture inserted in 8.6–48.9 s and the daily aggregate plus two timeline page queries took 5–13 ms. Host load varied between runs. These one-off measurements describe the local run. Battery consumption, long-duration accuracy, OEM background behavior, and physical 2 GB hardware remain to be measured. The initial Android 17 image showed System UI and Clock ANR dialogs under host load. The recorded run used small test apps to control that variable.

## Nothing phone on Android 16

The signed APK installed over the existing Waqto installation through USB without clearing app data. On physical hardware, onboarding, tracking startup, Calculator and Clock switching, timer expansion and collapse, drag and snap, hiding over Android Settings and Waqto, pause and resume, and nonzero dashboard totals passed. The timer disappeared when the screen turned off and returned over Calculator after wake and unlock. The original bottom-right timer placement was restored.

Nothing OS took over an upward drag from the original bottom position. The timer now stays outside Android’s navigation gesture insets, with extra clearance for bottom swipes. The same bottom-to-top drag passed after the fix. A separate regression test reproduced a missed session when an activity resumed before keyguard dismissed. Waqto now starts that session at unlock and discards a deferred activity if it pauses first. All 17 unit tests passed, and the rebuilt signed APK passed the manifest checks.

One signed-build sample measured 69.5 MiB PSS on the dashboard and 35.7 MiB with the timer over another app. This phone reported about 5.3 GiB of usable RAM. Battery drain and performance on physical 2 GB hardware remain unverified.

## Physical 2 GB Android phone

Enable USB debugging, connect the phone, and use the installation commands in the README. Grant Usage access and optionally enable the timer and notifications in Waqto. Use a device you control and ordinary non-sensitive test apps.

1. Time a one-second, thirty-second, and several-minute session externally. Switch between apps quickly and navigate between activities in the same app. Compare durations and openings with Timeline and app details.
2. Lock and unlock, open launcher and recent apps, receive a call, and try split-screen and picture-in-picture. Compare intervals with observed foreground activity.
3. Drag the timer to every edge. Rotate repeatedly, change font and display size, open the keyboard, test a protected screen, and confirm surrounding controls remain tappable.
4. Test overlay modes, sizes, hiding and restoring, low-memory behavior, battery saver, and permission revocations. Restart with opt-in resume enabled and exercise normal process death, recent-app removal, and force stop.
5. Cross midnight and a custom reset, then change time and timezone. Check that sessions stay nonnegative and recorded history keeps its reporting dates.
6. Export a JSON backup and CSV. Merge the same backup twice, try an invalid backup, delete a session or date range, and confirm previously deleted events stay deleted until explicitly imported.
7. Compare a baseline with Waqto disabled against Waqto enabled using the same brightness, network conditions, foreground apps, session lengths, and screen-off intervals. Run long enough to reduce measurement noise. Use `adb shell dumpsys meminfo com.tashnimmonami.waqto`, `adb shell dumpsys cpuinfo`, `adb shell dumpsys batterystats`, and Android Studio or Perfetto for traces.

Device PSS, startup, tracking accuracy, and background behavior depend on the Android image, device, and workload. Emulator timing and power statistics do not establish physical battery consumption.
