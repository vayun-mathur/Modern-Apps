plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "mail"
}

networkSecurity {
    // User-configured IMAP/SMTP servers and OAuth providers.
    allowAnyHost(trust = TrustTier.SYSTEM)
}

// Pixel Watch is armeabi-v7a (32-bit) only: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    namespace = "com.vayunmathur.email"
    defaultConfig {
        applicationId = "com.vayunmathur.email"

        // Outlook OAuth — own Azure public client (PKCE, no secret)
        val outlookClientId = (project.findProperty("EMAIL_OUTLOOK_CLIENT_ID")
            ?: "4ee55fe9-12c1-4392-82e6-6c7a2a7954c8").toString()

        buildConfigField("String", "OUTLOOK_OAUTH_CLIENT_ID", "\"$outlookClientId\"")
        buildConfigField("String", "OAUTH_REDIRECT_URI", "\"com.vayunmathur.email://oauth\"")
        buildConfigField("String", "OUTLOOK_REDIRECT_URI", "\"com.vayunmathur.email://oauth\"")
    }

    buildFeatures {
        buildConfig = true
    }

    testOptions {
        // With 40+ Robolectric/Compose classes in one JVM the test worker
        // dies mid-suite (Gradle reports only EOFException) as sandboxes and
        // socket-server threads accumulate. Fork per class, like the Rust
        // modules, so each sandbox starts clean.
        unitTests.all {
            it.maxHeapSize = "2g"
            it.forkEvery = 1
            // forkEvery = 1 alone would run those per-class JVMs one at a
            // time (Gradle's default maxParallelForks = 1). Run several
            // class-forks concurrently instead, with the same
            // memory-bounded formula as build-logic's RustNative wiring:
            // each Robolectric fork costs roughly 1-2 GB, so the cap is
            // half the processors, clamped to 1..6.
            it.maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 6)
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/NOTICE.md"
            excludes += "META-INF/LICENSE.md"
        }
    }
}

dependencies {
    implementation(libs.androidx.browser)
    implementation(libs.kotlinx.serialization.json)
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.glance)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(project(":library:widgets"))
    implementation(project(":library:network"))
    // Merged phone+watch Wear OS experience (single APK, FormFactor routing).
    implementation(project(":library:wearlink"))
    implementation(project(":library:log"))
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.androidx.glance.testing)
    testImplementation(libs.androidx.glance.appwidget.testing)
}
