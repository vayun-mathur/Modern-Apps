plugins {
    id("common-conventions-library")
}

android {
    defaultConfig {
        // Ship the XR dontwarns to every consuming app (see consumer-rules.pro).
        consumerProguardFiles("consumer-rules.pro")
    }
}

// Wave 0 spike: the ONLY module allowed to depend on the Jetpack XR SDK.
// Apps consume SpatialAppHost / the capability snapshot and never name
// androidx.xr.* themselves. Material3-XR is deliberately not a dependency
// (alpha-only train, no consumer yet; see gradle/libs.versions.toml).
dependencies {
    api(libs.androidx.xr.compose)
    api(libs.androidx.xr.runtime)
    api(libs.androidx.xr.scenecore)
    // Perception (planes/anchors/raycast/device pose) for apps whose core
    // feature is measuring the real world; still only this module names
    // androidx.xr.* — consumers use the pure snapshots in domain/.
    api(libs.androidx.xr.arcore)
}
