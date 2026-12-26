plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// Debug builds can use a local release feed: -Pwaqto.releaseFeed=http://10.0.2.2:8000/latest.json
val officialFeed = "https://api.github.com/repos/tashnimmonami/Waqto/releases/latest"
val debugFeed = providers.gradleProperty("waqto.releaseFeed").getOrElse(officialFeed)

android {
    namespace = "com.tashnimmonami.waqto"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.tashnimmonami.waqto"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    buildTypes {
        debug {
            buildConfigField("String", "RELEASE_FEED", "\"$debugFeed\"")
            manifestPlaceholders["cleartext"] = debugFeed.startsWith("http://").toString()
        }
        release {
            buildConfigField("String", "RELEASE_FEED", "\"$officialFeed\"")
            manifestPlaceholders["cleartext"] = "false"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.core)
    implementation(libs.appcompat)
    implementation(libs.activity)
    implementation(libs.recyclerview)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.room.runtime)
    implementation(libs.datastore)
    implementation(libs.coroutines)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.runner)
    androidTestImplementation(libs.espresso)
}
