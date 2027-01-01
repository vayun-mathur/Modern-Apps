plugins {
    id("common-conventions-app")
    // androidx.tv: the TV entry is built on a design system that knows what a D-pad is.
    id("common-conventions-tv")
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "movie"
}

networkSecurity {
    // User-installed JS plugins/addons and provider Arkose challenge WebViews; pin first-party TMDB mirror.
    allowAnyHost(trust = TrustTier.SYSTEM)
    allowFirstParty("api.maproj.org", "static.maproj.org")
}

// Uniflix targets phone, TV (-PformFactor=tv), and XR (-PformFactor=spatial),
// never watches. Guard at task execution time (not configuration time) so
// building other watch apps with -PformFactor=watch still configures cleanly.
if (providers.gradleProperty("formFactor").orNull == "watch") {
    val rejectWatchFormFactor = tasks.register("rejectWatchFormFactor") {
        group = "verification"
        description = "Fails when :uniflix is built with -PformFactor=watch."
        doLast {
            throw org.gradle.api.GradleException(
                ":uniflix does not support -PformFactor=watch " +
                    "(supported form factors: phone, tv, spatial).",
            )
        }
    }
    tasks.configureEach {
        if (
            name == "preBuild" ||
            name.startsWith("assemble") ||
            name.startsWith("bundle") ||
            name.startsWith("package")
        ) {
            dependsOn(rejectWatchFormFactor)
        }
    }
}

android {
    defaultConfig {
        applicationId = "com.vayunmathur.uniflix"
    }
}

// Pure, safe Rust JS plugin engine (`uniflix/src/main/rust` -> `libuniflix_js.so`,
// zero C deps). Phone/spatial build arm64-v8a; TV builds arm64-v8a + armeabi-v7a;
// emulator runs opt into x86_64 automatically via `-PemulatorAbi=x86_64`.
androidComponents {
    onVariants { variant ->
        val rustDir = layout.buildDirectory.dir("rustJniLibs").get().asFile.absolutePath
        variant.sources.jniLibs?.addStaticSourceDirectory(rustDir)
    }
}
rustNativeLib("uniflix_js", "uniflix", extraAbis = listOf(ABI_ARMV7))

// Test classes that execute JS through JsPluginEngine / JsStreamProvider / JsEngineNative
// load `libuniflix_js` via NativeLoader; quarantine them into testDevUnitTestNative
// (forkEvery = 1) so plain JVM tests and Robolectric sandboxes never bind the native
// library to two classloaders in one JVM.
rustNativeTests {
    nativeClasses.addAll(
        listOf(
            "com.vayunmathur.uniflix.data.DisneyPlusPluginTest",
            "com.vayunmathur.uniflix.data.JsArkoseMarkerTest",
            "com.vayunmathur.uniflix.data.JsEngineCancellationTest",
            "com.vayunmathur.uniflix.data.JsEngineCdmLeakTest",
            "com.vayunmathur.uniflix.data.JsEngineDispatcherTest",
            "com.vayunmathur.uniflix.data.JsEngineFetchBudgetTest",
            "com.vayunmathur.uniflix.data.JsEngineHardeningTest",
            "com.vayunmathur.uniflix.data.JsEngineMemoryLimitTest",
            "com.vayunmathur.uniflix.data.JsEngineResponseCapTest",
            "com.vayunmathur.uniflix.data.JsEngineSharedDeadlineTest",
            "com.vayunmathur.uniflix.data.JsPluginEngineTest",
            "com.vayunmathur.uniflix.data.JsProbeTest",
            "com.vayunmathur.uniflix.data.JsStreamProviderTest",
            "com.vayunmathur.uniflix.data.LiveProbeTest",
            "com.vayunmathur.uniflix.data.MaxPluginTest",
            "com.vayunmathur.uniflix.data.NetflixPluginTest",
            "com.vayunmathur.uniflix.data.ParamountPlusPluginTest",
            "com.vayunmathur.uniflix.data.PluginFileHygieneTest",
            "com.vayunmathur.uniflix.data.PluginPerfFetchCountTest",
            "com.vayunmathur.uniflix.data.PluginPlayerMappingE2ETest",
            "com.vayunmathur.uniflix.data.PluginSessionPersistenceE2ETest",
            "com.vayunmathur.uniflix.data.PluginSignInFailureE2ETest",
            "com.vayunmathur.uniflix.platform.AddonsRefreshCoverageTest",
            "com.vayunmathur.uniflix.platform.ArkoseProbeViewModelTest",
            "com.vayunmathur.uniflix.platform.PluginReimportE2ETest",
        ),
    )
}

dependencies {
    // Android XR: same APK runs flat on phone/TV and as a spatial panel
    // on headsets; SpatialAppHost decides at runtime.
    implementation(project(":library:xr"))
    implementation(project(":library:tv"))
    implementation(project(":library:network"))
    implementation(project(":library:image"))
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.exoplayer.dash)
    implementation(libs.androidx.media3.ui.compose.material3)
    implementation(libs.androidx.datastore.preferences)

    // Mocked ExoPlayer for WatchPlayerState transport tests.
    testImplementation(libs.mockito.core)
    // Raw-SQLite migration tests (BundledSQLiteDriver), same as notes.
    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
