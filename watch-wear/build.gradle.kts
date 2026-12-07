plugins {
    id("common-conventions-wear")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

android {
    // Same applicationId + signing as the phone Watch app: the conduit
    // handshake and the signature permission require one identity.
    namespace = "com.vayunmathur.watch.wear"
    defaultConfig {
        applicationId = "com.vayunmathur.watch"
        minSdk = 31
        // Pixel Watch 5 is armeabi-v7a (32-bit) only: common-conventions-wear
        // hardcodes arm64-v8a in its release build type, so an arm64-only APK
        // is rejected at install. This module uses that convention (not
        // common-conventions-app), so there is no nativeAbis opt-in here —
        // declare the equivalent abiFilter directly.
        ndk {
            abiFilters.add("armeabi-v7a")
        }
    }
    buildTypes {
        release {
            ndk {
                abiFilters.add("armeabi-v7a")
            }
        }
        // The Compose screenshot plugin compiles against the debug
        // variant; repo libraries only ship dev/release, so a debug
        // consumer falls back to dev (host renders only, no APK).
        getByName("debug") {
            matchingFallbacks += listOf("dev", "release")
        }
    }
    sourceSets {
        // Watch Face Push APKs + validation tokens, built and validated
        // from watch-faces/ (see watch-faces/apks/README.md). Bundled as
        // assets so WatchFacePushInstaller can push them on-device.
        getByName("main").assets.srcDir("../watch-faces/apks")
    }
}

dependencies {
    implementation(project(":library:wearlink"))
    implementation(libs.androidx.wear.watchface)
    implementation(libs.androidx.wear.watchfacepush)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
}
