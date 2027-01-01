plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:shop:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "shopping_bag"
}

networkSecurity {
    // UCP Embedded Checkout WebView loads arbitrary merchant continue_url; pin first-party backend.
    allowAnyHost(trust = TrustTier.SYSTEM)
    allowFirstParty("api.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.shop"
    }
}

dependencies {
    // All merchant traffic and proxied product images go through api.maproj.org
    // (FIRST_PARTY trust bundle).
    implementation(project(":library:network"))
    // Product images over the platform HTTP stack.
    implementation(project(":library:image"))
    // Hosted-checkout fallback (continue_url) in a Custom Tab.
    implementation(libs.androidx.browser)
    // Buyer profile (name, contact, delivery address), encrypted at rest.
    implementRoom(libs)
    implementation(project(":library:room"))
    // Embedded Checkout bridge (origin-scoped web message listener) and in-page Payment Request.
    implementation(libs.androidx.webkit)
    // Background order-tracking polls while any placed order is undelivered.
    implementation(project(":library:work"))
    // Android XR: same APK runs flat on phones and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
