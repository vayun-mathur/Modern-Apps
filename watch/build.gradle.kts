plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

networkSecurity {
    allowFirstParty("static.maproj.org")
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: this APK carries datastore and
// graphics-path .so's (via :library / Compose), so an arm64-only build is
// rejected at install on the watch, where the fleet install pushes it too.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.watch"
    }
}

androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addStaticSourceDirectory(
            layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath,
        )
    }
}

// Pure-Rust TLS 1.3 client + RFC 5705/8446 key exporter for wireless ADB bootstrap.
// See watch/src/main/rust/.
rustNativeLib("watch_tls", extraAbis = listOf(ABI_ARMV7))

// Only WatchTlsNativeTest (matched by DEFAULT_NATIVE_TEST_PATTERNS) loads
// libwatch_tls; keep all other unit tests batched in testDevUnitTest.
rustNativeTests {
    split = true
}

dependencies {
    // The single WearLinkNode lives in the conduit service; the shared
    // conduit protocol/router/host live in :library:wearlink.
    implementation(project(":library:wearlink"))
    // Bootstrap downloads the signed watch APKs from the first-party repo.
    implementation(project(":library:network"))
    implementation(libs.kotlinx.coroutines.android)
    // Periodic conduit sync trigger (ConduitSyncWorker, 15 min).
    implementation(libs.androidx.work.runtime.ktx)
}
