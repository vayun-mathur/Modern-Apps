plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:news:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "newspaper"
}

networkSecurity {
    // Direct publisher article/image fetches on arbitrary hosts; pin first-party feed mirror.
    allowAnyHost(trust = TrustTier.SYSTEM)
    allowFirstParty("static.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.news"
    }
}

dependencies {
    implementation(project(":library:network"))
    implementation(project(":library:format"))
    implementation(project(":library:image"))
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.datastore.preferences)
    // Decodes the brotli-compressed source-catalog asset (source_catalog.tsv.br).
    implementation(libs.brotli.dec)
    // Android XR: same APK runs flat on phone/watch and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime (Wave 0 spike).
    implementation(project(":library:xr"))
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
