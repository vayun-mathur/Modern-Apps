plugins {
    id("common-conventions-library")
}

// Pure-Kotlin LAN wire protocol shared by the Home hub (TV) and the Home
// client (phone) in the single :home APK. No Android types here: NSD and
// sockets live in :home's network/ package, so this module's round-trip
// tests run on the JVM without Robolectric. Follows :cast:protocol's
// precedent of a sibling protocol library for a TV+phone pair.
dependencies {
    implementation(libs.kotlinx.coroutines.core)
}
