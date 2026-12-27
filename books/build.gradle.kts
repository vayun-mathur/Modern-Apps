plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:books:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "menu_book"
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.books"
    }
}

dependencies {
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:xr"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
