plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "supervised_user_circle"
}

android {
    defaultConfig {
        versionCode = 20261211
        versionName = "v2.6.13"
        applicationId = "com.vayunmathur.parentalcontrols"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))

    // @SystemApi supervision classes: SupervisionAppService (which the platform binds), plus
    // SupervisionManager and the Policy hierarchy used to write enforcement decisions.
    // compileOnly - these exist in the framework at runtime and must not be packaged.
    compileOnly(project(":library:aosp-stubs"))
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime (Wave 0 spike).
    implementation(project(":library:xr"))
}
