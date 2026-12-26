# Implementation checklist

| Phase | Work |
| --- | --- |
| Project and architecture | Native Kotlin app, version catalog, Gradle wrapper, API 29 minimum and API 37 target. |
| Storage and preferences | Room schema 1, transactional daily totals and checkpoints, Preferences DataStore. |
| Onboarding | Permission explanations and settings links, optional timer and history, explicit start. |
| Session state | Activity handoffs, screen and keyguard state, deduplication, reporting boundaries and clock changes. |
| Foreground detection | Incremental UsageEvents, bounded recovery, ongoing service, screen-off suspension and opt-in boot. |
| Floating timer | Native overlay that can be dragged anywhere, optional edge snapping, saved position, warning colors, appearance and exclusions. |
| Usage screens | Dashboard, searchable app list, per-app history, paginated timeline and insights. |
| Goals | Overall and per-app goals, configurable warnings, locally persisted reminder deduplication. |
| Privacy and files | Backup exclusions, retention, local export and import, confirmed deletion, diagnostics. |
| Updates and sharing | GitHub release check, verified download, Android installer session, APK and link sharing. |
| Themes and icon | DayNight layouts, accessible system typography, adaptive and monochrome launcher icon. |
| Verification | Unit and instrumentation suites, manifest check, emulator measurements, physical-device checklist. |
| Release preparation | R8, CI, privacy and contribution policies, versioned storage schema and release documentation. |

Tracking components are under `app/src/main/java/com/tashnimmonami/waqto/domain` and `service`. The service is the single writer of foreground tracking state. The repository serializes it with usage deletion and backup merges. UI screens observe usage, state and settings with lifecycle-aware coroutines.
