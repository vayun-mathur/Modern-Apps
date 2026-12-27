plugins {
    id("common-conventions-app")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "emergency"
}

android {
    defaultConfig {
        versionCode = 20261227
        versionName = "v2.7.1"
        applicationId = "com.vayunmathur.emergency"
    }
    buildTypes {
        getByName("release") {
            // MAOS system builds remove stock com.android.emergency and serve both our
            // own authority and stock SettingsLib's com.android.emergency.gesture.
            manifestPlaceholders["gestureProviderAuthorities"] =
                "com.vayunmathur.emergency.gesture;com.android.emergency.gesture"
        }
        getByName("dev") {
            // Dev / E2E builds install alongside stock Android's com.android.emergency
            // on standard emulators and phones without INSTALL_FAILED_CONFLICTING_PROVIDER.
            manifestPlaceholders["gestureProviderAuthorities"] =
                "com.vayunmathur.emergency.gesture"
        }
    }
}

dependencies {
    // Read-only Personal Health Record (FHIR) access, to surface allergies and current
    // medications from Health Connect on the view screen. Same client the health app uses.
    implementation(libs.androidx.connect.client)


    // Contact-URI serialize/parse tests call android.net.Uri.parse, which the unit-test stub
    // android.jar does not implement ("not mocked"). Robolectric supplies the framework
    // shadows so those round-trips can be asserted on the JVM; same reason pdf uses it.
    testImplementation(libs.robolectric)
}
