plugins {
    id("common-conventions-app")
    // One client APK for phones and TVs, so both phone and TV design systems ship together.
    id("common-conventions-tv")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "home"
}

// Google TV hardware runs a 32-bit userspace; transitive AndroidX native libs
// would otherwise ship arm64-only and fail with INSTALL_FAILED_NO_MATCHING_ABIS.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.home"
    }
}

dependencies {
    // LAN + BLE provisioning wire contract shared with firmware/matter-hub/.
    implementation(project(":home:protocol"))
    // TV client surfaces (TvGrid/TvInfoCard/TvControls). Phone uses :library:ui.
    implementation(project(":library:tv"))
    // Android XR: same APK runs flat on phone/TV and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    // The single preferences owner (HomePrefs).
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
