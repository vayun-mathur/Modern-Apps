plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "code"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.madeveloper"
    }
}

dependencies {
    implementation(project(":library:network"))
    implementation(project(":library:format"))
    implementation(project(":library:work"))
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
