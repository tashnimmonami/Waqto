# Contributing to Waqto

1. Build with JDK 17 and the Android SDK components in the [README](README.md).
2. Keep changes focused. Run the unit tests, Android lint, and the APK manifest check. Run instrumentation tests when an emulator or Android device is available.
3. Keep screen time and app metadata local. Treat usage fixtures as sensitive and use synthetic event sequences in tests.
4. Include the affected Android APIs and any device-specific findings in the change description.

## Storage changes

Room’s exported version 1 schema is in `app/schemas`. For a schema change, increase the version, add an explicit migration, preserve existing history, commit the new exported schema, and test migration from each supported version. Version 1 is the initial schema.

## Releases

Before distributing builds, review all third-party dependencies and licenses, inspect the merged manifest, run the platform and physical-device checks, and sign the release using a privately managed key. Keep keys, signing properties, and local SDK settings outside the repository. GitHub CI builds on changes and attaches a debug APK only when explicitly selected in a manual workflow run.

The app’s update check reads the latest GitHub release. For each release:

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Sign the release APK with the same private key every time. Android refuses an update signed with a different key.
3. Create a GitHub release with a tag such as `v1.1.0` and attach the signed APK named `waqto.apk`. The shared download link depends on that name.
4. Keep the repository public, so phones can read the release without signing in.

Google Play does not allow apps it distributes to update themselves another way. Remove the in-app updater and its install permission from a Google Play build.

For Google Play, the publisher should review the special-use foreground-service declaration, describe the user-facing ongoing tracking and overlay, supply any required review evidence, and complete the accurate Data safety and privacy disclosures. Approval is at Google Play’s discretion. The project uses public Android APIs and Maven repositories, with no proprietary runtime SDK or bundled Google Play services. F-Droid packaging and dependency review remain separate steps.
