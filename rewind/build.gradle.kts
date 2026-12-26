plugins { id("common-conventions-app"); id("common-conventions-preview-metadata"); alias(libs.plugins.ksp) }
launcherIcon { symbol = "history" }
nativeAbis { armv7 = true }
android {
    defaultConfig {
        versionCode = 20261226
        versionName = "v2.7.1"
        applicationId = "com.vayunmathur.rewind"
    }
    androidResources {
        // AssetManager.openFd throws for deflated entries; StreamingAsrHandle streams .maml weights via fd.
        noCompress += "maml"
    }
}
dependencies {
 implementRoom(libs); implementation(project(":library:room")); implementation(project(":library:wearlink")); implementation(project(":library:log")); implementation(project(":library:ml"))
 implementation(libs.androidx.wear.compose.material); implementation(libs.androidx.wear.compose.foundation); implementation(libs.kotlinx.coroutines.android); implementation(libs.androidx.datastore.preferences)
 testImplementation(libs.androidx.sqlite.bundled.jvm)
}
