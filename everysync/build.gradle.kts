plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:everysync:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "sync"
}

networkSecurity {
    allowFirstParty("api.maproj.org", "maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.everysync"
    }
}

dependencies {
    // Background sync
    implementation(libs.androidx.work.runtime.ktx)

    // HTTP client (relay REST + WebSocket)
    implementation(project(":library:network"))

    // End-to-end encryption for personal relay vaults (PQC identity + AES content keys)
    implementation(project(":library:e2ee-p2p"))

    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))

}
