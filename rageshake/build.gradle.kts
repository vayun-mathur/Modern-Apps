plugins {
    id("common-conventions-app")
}

launcherIcon {
    // Headless system app (no launcher icon); reuse a cached Material Symbol for Settings > Apps.
    symbol = "terminal"
}

android {
    defaultConfig {
        versionCode = 20261226
        versionName = "v2.7.1"
        applicationId = "com.vayunmathur.rageshake"
    }
}

dependencies {
    implementation(project(":library:rageshake"))
    implementation(project(":library:log"))
}
