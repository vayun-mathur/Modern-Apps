plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:calculator:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "calculate"
}

networkSecurity {
    allowFirstParty("static.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.calculator"
    }
}

dependencies {
    implementation(libs.androidx.datastore.preferences)
    // Live currency exchange rates fetched from static.maproj.org via the shared client.
    implementation(project(":library:network"))
    implementation(project(":library:widgets"))
    // Android XR: same APK runs flat on phones and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    testImplementation(libs.androidx.work.testing)
}
