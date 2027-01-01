plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:fooddelivery:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "restaurant"
}

networkSecurity {
    // Dynamic restaurant image CDNs + Bites API + Stripe; pin first-party map tiles & Stripe.
    allowAnyHost(trust = TrustTier.STANDARD)
    allowFirstParty("data.maproj.org")
    allowDomains("api.stripe.com", trust = TrustTier.STRIPE)
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.fooddelivery"
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(project(":library:image"))
    implementation(project(":library:map"))
    implementation(project(":library:network"))
    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
