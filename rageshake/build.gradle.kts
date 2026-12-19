plugins {
    id("common-conventions-app")
}

launcherIcon {
    // Headless system app (no launcher icon); reuse a cached Material Symbol for Settings > Apps.
    symbol = "terminal"
}

android {
    defaultConfig {
        versionCode = 20261218
        versionName = "v2.7.0"
        applicationId = "com.vayunmathur.rageshake"
    }
}

dependencies {
    implementation(project(":library:rageshake"))
    implementation(project(":library:log"))
}
