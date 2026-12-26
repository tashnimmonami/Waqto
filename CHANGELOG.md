# Changelog

## 1.0.0

- Local foreground app tracking, screen lock handling, session recovery, and recorded unlocks.
- Small floating timer that can be dragged anywhere on the screen, with ongoing notification controls and optional restart resumption.
- In-app updates from GitHub releases, a page for sharing Waqto, and developer and project links.
- Resizable home screen widgets: Day dial, Today overview, and Most used apps.
- Today dashboard, app details and exclusions, timeline, insights, goals, and reminders.
- Light, dark, and system appearance, battery options, and diagnostics.
- Local CSV and JSON exports, transactional JSON merge, and data retention and deletion controls.
- Included the Settings app in tracked usage. It was mistaken for a launcher.
- Resumed tracking after an app update if it was on before.
- Removed the usage summary that opened when the timer was tapped.
- Fixed a changed setting sometimes not reaching a screen that opened while it was being saved.
- Combined all uncategorized apps into one Insights total, and based the daily average on days since the first recorded usage.
- Restored goals and app rules from a backup after a reset, while keeping rules changed on the device.
- Resumed paused tracking when setup finishes, and made Back move through setup one step at a time.
- Fixed the Apps tab from the exclusion list, stopping interrupted tracking, and settings changes being ignored during an export or import.
- Limited slower updates after memory pressure to five minutes, and kept the timer visible unless battery saver is on.
- Kept tracking an app, and showing its timer, after an unfinished swipe to the home screen.
- Fixed timer drags being interrupted by system navigation gestures and restored foreground tracking when an app resumes just before unlock.
