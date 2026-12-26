plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:web:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "language"
}

android {
    defaultConfig {
        versionCode = 20261226
        versionName = "v2.7.1"
        applicationId = "com.vayunmathur.web"
    }
}

androidComponents {
    onVariants { variant ->
        val rustDir = layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath
        variant.sources.jniLibs?.addStaticSourceDirectory(rustDir)
    }
}

// Brave Shields engine (Rust + adblock-rust). See web/src/main/rust/.
rustNativeLib("web_shields", "shields")

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.brotli.dec) // shields filter lists ship brotli-compressed
    implementation(libs.zxing.core) // offline W3C BarcodeDetector (QR/Aztec/DataMatrix/PDF417/1D)
    implementation(project(":library:image"))
    // Browser must allow all certs (any host + corp proxies via user CAs) — SYSTEM permissive, documents intent.
    implementation(project(":library:network"))
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime (Wave 0 spike).
    implementation(project(":library:xr"))
}
