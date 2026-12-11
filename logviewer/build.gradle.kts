plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:logviewer:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "terminal"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.logviewer"
    }
}

// Beyond :library:xr below, everything the app needs beyond :library and :library:ui is either
// public framework API or, for the handful of header fields that are not, reached reflectively
// with a null fallback - see platform/HiddenFrameworkApi.kt for why a compileOnly stubs module in
// the style of :library:aosp-stubs would be the wrong shape here.
dependencies {
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime (Wave 0 spike).
    implementation(project(":library:xr"))
}
