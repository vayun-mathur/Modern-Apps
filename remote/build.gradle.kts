plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "settings_remote"
}

android {
    defaultConfig {
        versionCode = 20261218
        versionName = "v2.7.0"
        applicationId = "com.vayunmathur.remote"
    }
}

dependencies {
    implementation(project(":library:log"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
