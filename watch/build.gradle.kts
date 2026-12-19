plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: this APK carries datastore and
// graphics-path .so's (via :library / Compose), so an arm64-only build is
// rejected at install on the watch, where the fleet install pushes it too.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        versionCode = 20261218
        versionName = "v2.7.0"
        applicationId = "com.vayunmathur.watch"
    }
}

dependencies {
    // The single WearLinkNode lives in the conduit service; the shared
    // conduit protocol/router/host live in :library:wearlink.
    implementation(project(":library:wearlink"))
    // Bootstrap downloads the signed watch APKs from the first-party repo.
    implementation(project(":library:network"))
    // ADB wireless pairing needs RFC 5705 TLS key export, which only the
    // Conscrypt library exposes as a public API on Android.
    implementation(libs.conscryptAndroid)
    implementation(libs.kotlinx.coroutines.android)
    // Periodic conduit sync trigger (ConduitSyncWorker, 15 min).
    implementation(libs.androidx.work.runtime.ktx)
}
