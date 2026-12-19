plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:<module>:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "devices_other"
}

android {
    defaultConfig {
        versionCode = 20261218
        versionName = "v2.7.0"
        applicationId = "com.vayunmathur.things"
    }
}

dependencies {
    implementation(libs.androidx.connect.client)
    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
