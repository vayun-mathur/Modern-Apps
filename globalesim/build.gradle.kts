plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:globalesim:metadata` task name either way.
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "sim_card_download"
}

networkSecurity {
    allowFirstParty("api.maproj.org", "static.maproj.org")
    allowDomains("api.stripe.com", trust = TrustTier.STRIPE)
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.globalesim"
    }
}

dependencies {
    // First-party backend (api.maproj.org) over pinned TLS roots.
    implementation(project(":library:network"))
    implementation(project(":library:log"))
    // Anonymous account id persistence.
    implementation(libs.androidx.datastore.preferences)
}
