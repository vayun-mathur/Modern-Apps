plugins {
    id("common-conventions-app")
    // androidx.tv: the TV entry is built on a design system that knows what a D-pad is.
    id("common-conventions-tv")
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "movie"
}

// Uniflix targets phone, TV (-PformFactor=tv), and XR (-PformFactor=spatial),
// never watches. Guard at task execution time (not configuration time) so
// building other watch apps with -PformFactor=watch still configures cleanly.
if (providers.gradleProperty("formFactor").orNull == "watch") {
    val rejectWatchFormFactor = tasks.register("rejectWatchFormFactor") {
        group = "verification"
        description = "Fails when :uniflix is built with -PformFactor=watch."
        doLast {
            throw org.gradle.api.GradleException(
                ":uniflix does not support -PformFactor=watch " +
                    "(supported form factors: phone, tv, spatial).",
            )
        }
    }
    tasks.configureEach {
        if (
            name == "preBuild" ||
            name.startsWith("assemble") ||
            name.startsWith("bundle") ||
            name.startsWith("package")
        ) {
            dependsOn(rejectWatchFormFactor)
        }
    }
}

android {
    defaultConfig {
        versionCode = 20261218
        versionName = "v2.7.0"
        applicationId = "com.vayunmathur.uniflix"
    }
}

dependencies {
    // Android XR: same APK runs flat on phone/TV and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(project(":library:tv"))
    implementation(project(":library:network"))
    implementation(project(":library:image"))
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui.compose.material3)
    implementation(libs.androidx.datastore.preferences)
    // JS plugin runtime: QuickJS engine + pure-Java WASM host (Chicory).
    implementation(libs.quickjs.kt)
    implementation(libs.chicory.runtime)

    // Mocked ExoPlayer for WatchPlayerState transport tests.
    testImplementation(libs.mockito.core)
    // Raw-SQLite migration tests (BundledSQLiteDriver), same as notes.
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}

// Desktop JVM unit tests cannot load the Android QuickJS .so: run them against
// the -jvm artifact (per quickjs-kt README) while the app keeps the -android AAR.
// configureEach (not named) so this holds however AGP creates the test configs.
configurations.configureEach {
    if (name.endsWith("UnitTestRuntimeClasspath")) {
        resolutionStrategy.dependencySubstitution {
            substitute(module("io.github.dokar3:quickjs-kt-android"))
                .using(module("io.github.dokar3:quickjs-kt-jvm:${libs.versions.quickjs.get()}"))
        }
    }
}
