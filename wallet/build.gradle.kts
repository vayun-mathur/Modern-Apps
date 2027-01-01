
plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "wallet"
}

networkSecurity {
    allowFirstParty("api.maproj.org")
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.wallet"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:xr"))
    // Both sides of the wear sync live in this one APK (same applicationId
    // and signing, as the WearLink handshake requires): sync/WearWalletSync
    // publishes the phone snapshot, sync/WearLinkBridge receives it on a watch.
    implementation(project(":library:wearlink"))
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(project(":library:log"))
    implementation(project(":library:network"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.biometric)
    implementation(libs.kotlinx.coroutines.android)
    // CameraX preview + frame analysis for barcode & IATA BCBP boarding-pass scanning.
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    // QR / barcode rendering and decoding, same ZXing pattern as :euicc.
    implementation(libs.zxing.core)
}
