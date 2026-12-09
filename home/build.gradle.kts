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
    buildTypes {
        // JaCoCo cannot instrument the vendored CHIP controller jar (a
        // generated ClusterInfoMapping method exceeds ASM's method-size
        // limit), and AGP's coverage transform applies to the whole dev
        // runtime classpath. Unit tests still run; only coverage
        // collection for this module is off.
        getByName("dev") {
            enableUnitTestCoverage = false
            enableAndroidTestCoverage = false
        }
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
    // Android XR: same APK runs flat on phone/TV and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    // The single preferences owner (HomePrefs).
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    // Vendored connectedhomeip Android controller (own Matter fabric; see
    // AGENTS.md for provenance): API jars in libs/, native libCHIPController
    // (+ libc++_shared) in src/main/jniLibs/<abi>/. File dependencies only —
    // no repository is added for them.
    implementation(
        files(
            "libs/CHIPController.jar",
            "libs/CHIPInteractionModel.jar",
            "libs/CHIPClusters.jar",
            "libs/CHIPClusterID.jar",
            "libs/libMatterTlv.jar",
            "libs/OnboardingPayload.jar",
            "libs/AndroidPlatform.jar",
        ),
    )
}
