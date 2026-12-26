# Dependencies

Runtime dependencies are defined in `gradle/libs.versions.toml`. Primary libraries are AndroidX Core, Activity, AppCompat, Lifecycle, RecyclerView, Room, and DataStore, plus Kotlin and Kotlin coroutines. These projects are distributed under Apache License 2.0. Resource glyphs and launcher art are original XML vectors, and the app uses the system font.

AndroidX dependencies may bring in AndroidX SQLite, SavedState, Collection, and other utility libraries. DataStore uses Okio and protobuf support. Protobuf uses the BSD 3-Clause license. Maven POMs and source jars carry upstream licensing information. KSP, Room’s compiler, the Android Gradle plugin, JUnit, and Espresso are used for build or testing. The app bundles no proprietary runtime SDK, advertising or analytics SDK, or Play Services component.

Review dependency resolution and the resulting APK whenever dependencies change. Use `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to inspect the resolved runtime graph.
