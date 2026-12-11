plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:todo:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "checklist"
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.todo"
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:widgets"))
    // Both sides of the Wear OS sync live in this one APK (same
    // applicationId and signing, as the WearLink handshake requires):
    // sync/WearTodoSync publishes the phone catalog/pages, sync/WearLinkBridge
    // receives them on a watch. FormFactor picks the side at runtime.
    implementation(project(":library:wearlink"))
    implementation(project(":library:weartiles"))
    // Watch experience (ui/Wear*): Wear Compose + the repo log facade the
    // watch data/sync code writes through.
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(project(":library:log"))
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
