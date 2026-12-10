
plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "wallet"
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
    // QR / barcode rendering, same ZXing pattern as :euicc (EidDialog).
    implementation(libs.zxing.core)
}
