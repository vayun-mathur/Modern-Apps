plugins {
    id("common-conventions-app")
    // The same APK is the TV hub and the phone client, so it needs the TV
    // design system alongside the phone one (the cast/tv layering precedent).
    id("common-conventions-tv")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "home"
}

// Google TV hardware runs a 32-bit userspace; an arm64-only APK is rejected.
nativeAbis {
    armv7 = true
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.home"
    }
}

dependencies {
    // The LAN wire format, shared by the hub and client roles in this APK.
    implementation(project(":home:protocol"))
    // Persisted homes/rooms/devices/attributes (Room 3 via RoomRepository).
    implementRoom(libs)
    implementation(project(":library:room"))
    // TV hub surfaces (TvAppFrame/TvGrid/TvControls). The phone role uses
    // :library:ui through common-conventions-app.
    implementation(project(":library:tv"))
    // The single preferences owner (HomePrefs).
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
}
