
plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "wallet"
}

// Pixel Watch 5 is armeabi-v7a (32-bit) only: an arm64-only APK is rejected at install.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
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
    implementation(libs.kotlinx.coroutines.android)
    // QR / barcode rendering, same ZXing pattern as :euicc (EidDialog).
    implementation(libs.zxing.core)
}
