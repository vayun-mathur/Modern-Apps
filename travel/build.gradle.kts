plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:travel:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "travel"
}

networkSecurity {
    allowFirstParty("api.maproj.org")
    allowDomains("api.stripe.com", trust = TrustTier.STRIPE)
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.travel"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:network"))

    implementation(project(":library:image"))
    // Android XR: same APK runs flat on phones and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
