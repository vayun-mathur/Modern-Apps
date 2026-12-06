plugins {
    alias(libs.plugins.android.application)
}

// Resource-only WFF face: no Kotlin/code (android:hasCode=false).
// Build types, signing and versioning mirror common-conventions-app
// (dev initialised from release and debug-signed, release gated on the
// RELEASE_* properties, versionCode/versionName from the root version.txt
// with -PversionCodeOverride support) without applying that convention:
// it would pull Compose, Kotlin and KSP into a hasCode=false module.
val versionLines = File(rootDir, "version.txt").readLines()
val releaseVersionCode = versionLines.getOrNull(0)?.trim()?.toIntOrNull()
    ?: throw GradleException("Invalid version.txt: first line must be the integer versionCode.")
val appVersionName = versionLines.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    ?: throw GradleException("Invalid version.txt: second line (versionName) is blank.")
val appVersionCode = (findProperty("versionCodeOverride") as String?)?.trim()
    ?.takeIf { it.isNotEmpty() }?.let {
        it.toIntOrNull()?.takeIf { code -> code > 0 }
            ?: throw GradleException("Invalid -PversionCodeOverride='$it': expected a positive integer.")
    } ?: releaseVersionCode
val releaseSigningPropertyNames = listOf(
    "RELEASE_STORE_FILE", "RELEASE_STORE_PASSWORD", "RELEASE_KEY_ALIAS", "RELEASE_KEY_PASSWORD",
)
val missingReleaseSigningProperties = releaseSigningPropertyNames.filter {
    (findProperty(it) as? String)?.trim().isNullOrEmpty()
}
val releaseSigningFailureMessage =
    "Release signing is not configured for $path: missing Gradle properties: " +
        missingReleaseSigningProperties.joinToString(", ") +
        ". Refusing to build a release variant signed with the debug key. " +
        "Set all of ${releaseSigningPropertyNames.joinToString(", ")} " +
        "(e.g. in ~/.gradle/gradle.properties or with -P<name>=<value>) and re-run. Dev builds are unaffected."

extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension> {
    // Only dev and release ship; AGP forbids removing the debug build type,
    // so its variants are disabled instead (the debug signing config stays).
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
}

android {
    enableKotlin = false
    namespace = "com.vayunmathur.watch.watchfacepush.abstractface"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "com.vayunmathur.watch.watchfacepush.abstractface"
        minSdk = 36
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
    }
    testBuildType = "dev"
    signingConfigs {
        // Only create the release config when every required property is
        // present; release builds are gated on it below, dev keeps debug.
        if (missingReleaseSigningProperties.isEmpty()) {
            create("release") {
                storeFile = file(project.property("RELEASE_STORE_FILE") as String)
                storePassword = project.property("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.property("RELEASE_KEY_ALIAS") as String
                keyPassword = project.property("RELEASE_KEY_PASSWORD") as String
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // Without a release config this still names debug so dev
            // (initWith(release)) keeps developer signing; a real release
            // build never reaches signing in that state (gate below).
            signingConfig = if (signingConfigs.findByName("release") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        create("dev") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            matchingFallbacks += listOf("debug", "release")
        }
    }
}

// Fail release builds loudly when release signing is not configured (same
// gate as common-conventions-app; execution-time and release-scoped so dev
// builds, lint and configuration keep working without the release key).
if (missingReleaseSigningProperties.isNotEmpty()) {
    val verifyReleaseSigning = tasks.register("verifyReleaseSigning") {
        group = "verification"
        description = "Fails if the release signing properties are not configured."
        val failureMessage = releaseSigningFailureMessage
        doLast {
            throw GradleException(failureMessage)
        }
    }
    tasks.configureEach {
        if (
            name == "preReleaseBuild" ||
            name == "assembleRelease" ||
            name == "bundleRelease" ||
            name == "packageRelease"
        ) {
            dependsOn(verifyReleaseSigning)
        }
    }
}
