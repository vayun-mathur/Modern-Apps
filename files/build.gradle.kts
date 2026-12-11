plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:files:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "folder"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.files"
    }
}

dependencies {
    // Zip/unzip workers now use java.io.File + java.util.zip – no okio needed
    implementation(libs.androidx.work.runtime.ktx)
    // Image thumbnails for image files in the browser (AsyncImage).
    implementation(project(":library:image"))
    // Android XR: same APK runs flat on phones and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    // collectAsStateWithLifecycle in the directory binders (as in :auto).
    implementation(libs.androidx.lifecycle.runtime.compose)
    // EXIF copy for AVIF optimization (same artifact :library:image already uses).
    implementation(libs.androidx.exifinterface)
    testImplementation("androidx.work:work-testing:${libs.versions.workRuntimeKtx.get()}")
}
