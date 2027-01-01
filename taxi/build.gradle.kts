plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "local_taxi"
}

networkSecurity {
    // Lyft, Braintree, Uber API + WebView CDN subresources; pin first-party map tiles & Stripe.
    allowAnyHost(trust = TrustTier.STANDARD)
    allowFirstParty("data.maproj.org")
    allowDomains("api.stripe.com", trust = TrustTier.STRIPE)
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.taxi"
    }
}

dependencies {
    implementation(project(":library:network"))
    implementation(project(":library:map"))
    implementation(project(":library:image"))
    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
