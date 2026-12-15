plugins {
    id("common-conventions-library")
}

// Non-spatial stand-in for :library:xr, substituted by build-logic for the
// phone, watch and TV form-factor builds (-PformFactor=phone|watch|tv). It carries
// the same public API (packages, types, signatures) with no Jetpack XR
// dependency and therefore no XR native libraries: capabilities always
// report None, SpatialAppHost renders its content directly, and perception
// session creation always returns null. Apps never name androidx.xr.*
// themselves, so this substitution is source-compatible for every app.
dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(project(":library:log"))
}
