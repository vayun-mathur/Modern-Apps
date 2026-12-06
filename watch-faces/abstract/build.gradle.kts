plugins {
    alias(libs.plugins.android.application)
}

// Resource-only WFF face: no Kotlin/code (android:hasCode=false).
android {
    enableKotlin = false
    namespace = "com.vayunmathur.watch.face.abstractface"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "com.vayunmathur.watch.face.abstractface"
        minSdk = 36
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}
