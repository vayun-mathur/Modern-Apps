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
    // Strictly first-party: all restaurant search, menus, checkout links, order status,
    // and proxied images flow through api.maproj.org; vector map tiles come from data.maproj.org.
    allowFirstParty("api.maproj.org", "data.maproj.org")
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.fooddelivery"
    }
}

dependencies {
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.browser)
    implementation(project(":library:image"))
    implementation(project(":library:map"))
    implementation(project(":library:network"))
    // Android XR: same APK runs flat on phone and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
}
