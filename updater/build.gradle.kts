plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "system_update"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.updater"
    }
}

dependencies {
    // WorkManager for the periodic check. The install itself is a foreground service, not a
    // worker - see UpdateInstallService for why.
    implementation(libs.androidx.work.runtime.ktx)
    implementation(project(":library:work"))

    // Compile-only stubs for @SystemApi android.os.UpdateEngine / UpdateEngineCallback — the
    // A/B slot writer. Present at runtime on a MAOS image because this app is privileged;
    // absent from the public SDK, and must NOT be packaged. See :library:aosp-stubs.
    compileOnly(project(":library:aosp-stubs"))

    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime (Wave 0 spike).
    implementation(project(":library:xr"))

    testImplementation(libs.androidx.work.testing)
}
