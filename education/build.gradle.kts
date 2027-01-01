plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:education:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "school"
}

networkSecurity {
    allowFirstParty("education.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.education"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))

    // Direct MP4 video playback (self-hosted R2) via media3.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose.material3)

    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
