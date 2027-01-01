plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:musichoarder:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "music_note"
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.musichoarder"
    }
}

dependencies {
    implementation(project(":library:network"))
    implementation(project(":library:image"))
    implementation(project(":library:log"))
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(project(":library:xr"))
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
