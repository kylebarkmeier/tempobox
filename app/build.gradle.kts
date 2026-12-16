// The TempoBox application: all Compose UI, navigation, widget, DI wiring.
plugins {
    alias(libs.plugins.tempobox.android.application)
    alias(libs.plugins.tempobox.android.compose)
    alias(libs.plugins.tempobox.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.tempobox"

    defaultConfig {
        applicationId = "com.tempobox"
        versionCode = 1
        versionName = "1.0.0"

        // Hilt-aware instrumentation runner (see src/androidTest).
        testInstrumentationRunner = "com.tempobox.HiltTestRunner"
        vectorDrawables.useSupportLibrary = true
    }

    lint {
        // CI runs lintDebug and archives the report; findings shouldn't turn
        // the whole pipeline red until a baseline has been curated.
        abortOnError = false
    }

    packaging.jniLibs {
        // These AndroidX libraries ship already stripped. Without an NDK, AGP
        // can't strip them again and warns on every build, so don't try.
        keepDebugSymbols += setOf(
            "**/libandroidx.graphics.path.so",
            "**/libdatastore_shared_counter.so",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }
}

// Friendlier local artifact name: TempoBox-debug.apk, not app-debug.apk.
// Debug only — the release workflow expects AGP's default output names.
// AGP 9 removed the old applicationVariants API; this is the new Variant API.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("TempoBox-debug.apk")
        }
    }
}

dependencies {
    // Feature/core modules
    implementation(projects.core.model)
    implementation(projects.core.common)
    implementation(projects.core.database)
    implementation(projects.core.settings)
    implementation(projects.core.tags)
    implementation(projects.core.playlist)
    implementation(projects.core.library)
    implementation(projects.core.playback)
    implementation(projects.core.remoteplay)
    implementation(projects.core.scrobble)
    implementation(projects.core.artwork)

    // AndroidX
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.palette)

    // Widget
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)

    // Media session (mini-player state comes through PlayerConnection)
    implementation(libs.androidx.media3.session)

    // Images
    implementation(libs.coil.compose)

    // Drag to reorder in the queue and playlist lists
    implementation(libs.reorderable)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    // Unit tests (JVM)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)

    // Instrumented tests (device/emulator)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.hilt.android.testing)
    kspAndroidTest(libs.hilt.compiler)
    kspAndroidTest(libs.kotlin.metadata.jvm)
    androidTestImplementation(libs.androidx.uiautomator)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
