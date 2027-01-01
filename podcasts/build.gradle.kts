plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:podcasts:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "record_voice_over"
}

networkSecurity {
    // Arbitrary user-subscribed private RSS feeds, podcast audio & artwork; pin first-party catalog.
    allowAnyHost(trust = TrustTier.SYSTEM)
    allowFirstParty("api.maproj.org", "static.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.podcasts"
    }
}

dependencies {
    implementation(project(":library:network"))
    implementation(project(":library:format"))
    implementation(project(":library:image"))
    implementation(project(":library:media"))
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(project(":library:xr"))
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
