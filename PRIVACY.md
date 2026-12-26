# Waqto privacy policy

Waqto measures foreground app usage locally on your Android device. It uses no backend, accounts, analytics, advertising, or crash reporting services. Waqto goes online only when you check for or download an update, and it never sends your usage data.

## What Waqto uses

When you enable tracking and grant Usage access, Android supplies package names, usage event timestamps, activity transitions, and screen or keyguard events. Waqto uses activity class names in memory to distinguish same-app transitions. It stores package names, available display labels, session times and durations, app opening counts, recorded unlocks, daily totals, and a tracking checkpoint. Goals, reminder status, categories, app exclusions, and other preferences are also stored locally. Waqto accesses installed-app labels and icons through Android’s package visibility rules. It collects no screen contents, URLs, contacts, messages, notification contents, keyboard input, camera, microphone, or location data.

## Storage and deletion

The database and preferences live in private Android app storage. The app disables Android automatic backup and excludes these files from Android cloud backup and device transfer. Retention defaults to unlimited. You can choose shorter retention, delete an individual session, remove one app’s usage, delete a date range, erase all usage, or reset Waqto from Settings. Historical reconciliation respects the deletion boundary. A new user-selected import can add history again. Tracking an excluded app and hiding its timer are independent settings.

## Home screen widgets

Widgets are optional. When you add one, Waqto sends today’s totals, hourly activity, or most used app names and icons to your launcher for display. Anyone who can see your home screen can see them.

## App updates and links

When you tap **Check for updates** or download an update, Waqto contacts GitHub. GitHub receives your IP address and the app name “Waqto” with the request, and handles them under its own privacy policy. Waqto checks the downloaded file and passes it to Android’s installer, which asks you to confirm. The downloaded file is deleted after the update.

Sharing Waqto sends only its APK or download link to the app you choose. Links on the Developer page open in your browser.

## Optional history import, backup, and sharing

Setup reads up to 24 hours of previous Android usage events only when you explicitly opt in. During normal starts and recovery, Waqto uses a short recent event window to identify the foreground app or recover a recent interruption. Starting or resuming does not add usage for periods intentionally paused or stopped.

CSV exports contain usage session records. JSON backups contain session records, unlock times, app rules, and goals. The file picker writes to the location you select. Android storage providers control the resulting file, including any sharing or syncing you configure. App rules and goals you have changed on this device are kept on merge. Android permissions, consent, display settings, and live service state are configured per installation. Deleting Waqto data does not delete files you exported separately. JSON imports accept files of up to 67,108,864 characters. Split larger exports into smaller date ranges.

Diagnostics stay on the device unless you use the share action and choose a destination. That report includes application and Android versions, permission and service status, and the last processed event time. It contains no package-level usage history.
