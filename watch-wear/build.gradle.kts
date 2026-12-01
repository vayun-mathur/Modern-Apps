plugins {
    id("common-conventions-wear")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

android {
    // Same applicationId + signing as the phone Watch app: the conduit
    // handshake and the signature permission require one identity.
    namespace = "com.vayunmathur.watch.wear"
    defaultConfig {
        applicationId = "com.vayunmathur.watch"
        minSdk = 31
    }
}

dependencies {
    implementation(project(":library:wearlink"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
}
