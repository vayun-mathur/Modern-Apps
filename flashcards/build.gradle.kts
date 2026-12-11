plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:flashcards:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "style"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.flashcards"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:image"))
    // Android XR: same APK runs flat on phones and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(libs.androidx.work.runtime.ktx)
}
