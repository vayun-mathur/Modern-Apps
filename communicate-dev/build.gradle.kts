plugins {
    id("common-conventions-library")
    id("com.google.devtools.ksp")
}

// No unit tests in this module yet (they move with the line code);
// the shared test-resources source dir alone otherwise makes the
// test task fail with "no tests discovered".
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    failOnNoDiscoveredTests = false
}

// Dev-build-only companion library for :communicate (see AGENTS.md).
// The host app links this module only from its `dev` variant
// (`devImplementation`), so nothing in here is compiled or packaged
// into release builds. Package names under
// com.vayunmathur.communicate.* are kept where JNI symbol names and
// wire/persisted formats freeze them.

dependencies {
    // Shared repo libraries the dev lines use (mirrors :communicate).
    implementation(project(":library"))
    implementation(project(":library:ui"))
    implementation(project(":library:log"))
    implementation(project(":library:network"))
    implementation(project(":library:image"))
    implementation(project(":library:room"))

    // Compile-only framework @SystemApi RCS stubs; never packaged.
    compileOnly(project(":library:aosp-stubs"))

    implementation(libs.ringrtc.android)
    implementation(libs.libsignal.android)
    implementation(libs.protobuf.java)
    implementation(libs.libphonenumber)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlin.reflect)
    testImplementation(libs.androidx.sqlite.bundled.jvm)
    testImplementation(project(":library:aosp-stubs"))
}
