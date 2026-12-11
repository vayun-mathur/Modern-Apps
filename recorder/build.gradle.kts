plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:recorder:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "mic"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.recorder"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    // Android XR: same APK runs flat on phones/tablets and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
