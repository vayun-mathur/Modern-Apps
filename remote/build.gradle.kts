plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "settings_remote"
}

networkSecurity {
    blockAllPublicHttps()
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.remote"
    }
}

dependencies {
    implementation(project(":library:log"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
