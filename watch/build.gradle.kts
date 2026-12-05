plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.watch"
    }
}

dependencies {
    // The single WearLinkNode lives in the conduit service; the shared
    // conduit protocol/router/host live in :library:wearlink.
    implementation(project(":library:wearlink"))
    implementation(libs.kotlinx.coroutines.android)
    // Periodic conduit sync trigger (ConduitSyncWorker, 15 min).
    implementation(libs.androidx.work.runtime.ktx)
}
