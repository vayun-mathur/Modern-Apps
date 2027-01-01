import org.gradle.api.GradleException
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("dev.detekt")
    id("org.jlleitschuh.gradle.ktlint")
}

// Static analysis (./check runs `:module:detekt`). Rules live in the committed
// root detekt.yml; findings fail the task (no ignoreFailures).
// Config-cache compatible: the config file is resolved here, never a Project.
detekt {
    config.setFrom(files(rootDir.resolve("detekt.yml")))
}

// Formatting (./format runs `:module:ktlintFormat`; ./check runs
// `:module:ktlintCheck`). ktlint's standard rule set, driven by the committed
// root .editorconfig (indent 4, max line 120, LF, final newline) — the plugin
// reads it natively, so style lives in exactly one file. Rule exceptions are
// `ktlint_standard_<rule> = disabled` lines in .editorconfig, each with its
// reason inline; keep that list empty unless a rule conflicts with a
// documented repo convention. Generated sources (KSP/AGP output under
// build/) are excluded — they are not hand-written style — and so are
// build scripts: rollout covers src/** only.
ktlint {
    // Pinned tool version (the Gradle plugin's default tracks this today;
    // pinning keeps every module on one rule set across plugin bumps).
    version.set("1.5.0")
    filter {
        exclude("**/generated/**", "**/*.kts")
    }
}

// AGP 9 registers the unit-test Kotlin source set after the ktlint plugin
// builds its aggregate, so plain `ktlintFormat` misses
// ktlintTestSourceSetFormat (check's aggregate is unaffected). Wire it in
// by name (lazy: a tasks.matching live collection here forces eager task
// realization, which breaks on the Compose Preview release-variant tasks).
tasks.named("ktlintFormat") {
    dependsOn("ktlintTestSourceSetFormat")
}

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

// JVM unit tests load Rust cdylibs from build/rustHostLibs (see RustNative.kt):
// every Test task builds + links the host libs of this module and each project
// dep that registers one. Lazy — assemble/install never build them.
// That same wiring gives modules with NO rustNativeLib anywhere in their
// project-dep graph the safe non-Rust Test batching (forkEvery = 20,
// maxParallelForks = (cores / 2).coerceIn(1, 3), maxHeapSize = "1g"); Rust
// modules keep RustNative's forkEvery = 1 and are left entirely alone.
wireRustHostLibsForUnitTests()
wireRoomSchemaLocation()
includeRobolectricClassesInCoverage()

// version.txt reading lives in VersionInfo.kt (readVersionInfoOnce), shared
// with common-conventions-wear so phone and Wear OS companion apps always
// build with the same versionCode/versionName.
val proguardFile
    get() = File(rootDir, "proguard-rules.pro")

val (releaseVersionCode, appVersionName) = readVersionInfoOnce()
val appVersionCode: Int = resolveAppVersionCode(releaseVersionCode)

// Release signing properties: all four are required together. Previously a
// missing RELEASE_STORE_FILE silently signed release APKs with the debug key,
// so a "release" artifact could ship (or be rejected downstream) without any
// sign at build time that it was not signed with the release key. Blank is
// treated as missing, and a partially-set configuration no longer crashes
// configuration for dev builds (it only fails release builds, below).
val releaseSigningPropertyNames: List<String> = listOf(
    "RELEASE_STORE_FILE",
    "RELEASE_STORE_PASSWORD",
    "RELEASE_KEY_ALIAS",
    "RELEASE_KEY_PASSWORD",
)
val missingReleaseSigningProperties: List<String> = releaseSigningPropertyNames.filter { name ->
    (findProperty(name) as? String)?.trim().isNullOrEmpty()
}
val releaseSigningFailureMessage: String =
    "Release signing is not configured for $path: missing Gradle properties: " +
        missingReleaseSigningProperties.joinToString(", ") +
        ". Refusing to build a release variant signed with the debug key. " +
        "Set all of ${releaseSigningPropertyNames.joinToString(", ")} " +
        "(e.g. in ~/.gradle/gradle.properties or with -P<name>=<value> on the command line) " +
        "and re-run. Dev builds are unaffected."

// Adaptive launcher icons are generated at build time from Material Symbols
// instead of committing an ic_launcher_foreground.xml per app. Each app declares
// its symbol via `launcherIcon { symbol = "..." }` (see LauncherIconExtension).
// The symbol path is downloaded from google/material-design-icons pinned at this
// commit for reproducible builds, wrapped in the standard foreground vector, and
// wired into every variant's generated res.
val launcherIcon = extensions.create("launcherIcon", LauncherIconExtension::class.java).apply {
    scale.convention(0.435)
}
val materialSymbolsRef = "819d78680a849ceef4c78f863d8753e3160b7c89"
val materialSymbolsCache = File(gradle.gradleUserHomeDir, "material-symbols-cache")

// Per-app Android OS-level network_security_config.xml generator. Defaults to
// zero trusted public CAs and no cleartext so offline and LAN-only apps fail
// closed automatically; apps with manual `android:networkSecurityConfig` in
// `src/main/AndroidManifest.xml` (e.g. `:web`) keep their own config untouched.
val networkSecurity = extensions.create("networkSecurity", NetworkSecurityExtension::class.java).apply {
    baseTrust.convention("")
    baseCleartext.convention(false)
    domainRules.convention(emptyList())
}
val networkCaAssetsDir = File(rootDir, "build-logic/ca")
val mainManifestFile = File(projectDir, "src/main/AndroidManifest.xml")
val hasManualNetworkSecurityConfig =
    mainManifestFile.isFile && mainManifestFile.readText().contains("android:networkSecurityConfig")

// Retained so existing app `nativeAbis { ... }` declarations keep
// configuring: the form factor (below) now alone determines the ABI set,
// so the declaration no longer changes what is packaged.
val nativeAbis = extensions.create("nativeAbis", NativeAbisExtension::class.java).apply {
    armv7.convention(false)
}

// Form-factor build profile, chosen per Gradle invocation (never per app).
// There is no default and no universal/merged APK: every invocation that
// configures an app module must name exactly one form factor, so a build
// can never silently ship the wrong device's APK (e.g. the XR-carrying
// build to phones, which upstream F-Droid's scanner rejects).
//   phone               - arm64 only, :library:xr substituted by
//                         :library:xr-stub (no XR native libraries), no XR
//                         manifest entries.
//   watch               - armeabi-v7a only, :library:xr-stub, watch
//                         uses-feature injected as required.
//   spatial             - arm64 only, real :library:xr, XR manifest entries.
//   tv                  - arm64 + armeabi-v7a (TV hardware spans both),
//                         :library:xr-stub, leanback manifest entries.
// The phone/watch/spatial/TV APKs are published to separate F-Droid-format
// repos and the App Store selects one per device at install time; all
// carry the same applicationId, signing and versionCode.
val formFactor: String = providers.gradleProperty("formFactor").orNull
    ?: throw GradleException(
        "Missing -PformFactor: specify exactly one of phone, watch, spatial or tv " +
            "(e.g. ./gradlew :camera:assembleRelease -PformFactor=phone). " +
            "There is no universal/default APK."
    )
require(formFactor in setOf("phone", "watch", "spatial", "tv")) {
    "Unknown -PformFactor=$formFactor (expected phone, watch, spatial or tv; " +
        "there is no universal APK)"
}
if (formFactor == "phone" || formFactor == "watch" || formFactor == "tv") {
    configurations.configureEach {
        resolutionStrategy {
            dependencySubstitution {
                substitute(project(":library:xr")).using(project(":library:xr-stub"))
            }
        }
    }
}

val emulatorX86_64: Boolean = providers.gradleProperty("emulatorAbi").orNull?.trim() == ABI_X86_64

extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension> {
    // Only `dev` and `release` ship. AGP always creates a `debug` build type and
    // forbids removing it, so disable its variants instead — no debug variant means
    // no assembleDebug/compileDebugKotlin tasks are generated. (The `debug` *signing*
    // config is untouched; `dev` inherits it via initWith(release), while a real
    // `release` build without release signing properties fails in
    // verifyReleaseSigning below, and testBuildType = "dev".)
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
    // abiFilters is a plain Set rather than a lazy Provider, so it can only
    // be adjusted once the app's own build file has been evaluated.
    finalizeDsl { ext ->
        // The form factor alone determines the ABI set (the defaultConfig
        // below starts from arm64-only); there is no per-app opt-in.
        when (formFactor) {
            // Phone and spatial builds are arm64-only.
            "phone", "spatial" -> Unit
            // TV builds span both ABIs: TV hardware includes 32-bit-only
            // boxes and arm64 streamers, and there are no spatial native
            // libraries to duplicate (xr-stub), so both are packaged.
            "tv" -> {
                ext.defaultConfig.ndk.abiFilters.add(ABI_ARMV7)
                ext.buildTypes.getByName("dev").ndk.abiFilters.add(ABI_ARMV7)
            }
            // Watch builds are 32-bit only (the watch target's primary ABI);
            // every watch supports armeabi-v7a, so one build serves all of
            // them without duplicating arm64 native libraries.
            "watch" -> {
                ext.defaultConfig.ndk.abiFilters.clear()
                ext.defaultConfig.ndk.abiFilters.add(ABI_ARMV7)
                ext.buildTypes.getByName("dev").ndk.abiFilters.clear()
                ext.buildTypes.getByName("dev").ndk.abiFilters.add(ABI_ARMV7)
                if (emulatorX86_64) {
                    ext.defaultConfig.ndk.abiFilters.add(ABI_X86_64)
                    ext.buildTypes.getByName("dev").ndk.abiFilters.add(ABI_X86_64)
                }
            }
        }
    }
    onVariants { variant ->
        val gen = tasks.register(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}LauncherIcon",
            GenerateLauncherIconTask::class.java,
        ) {
            symbol.set(launcherIcon.symbol)
            scale.set(launcherIcon.scale)
            // Apps also get the generated Theme.General splash override (their own
            // icon over :library's Theme.General.Base); wear modules must not.
            splashTheme.set(true)
            ref.set(materialSymbolsRef)
            cacheDir.set(materialSymbolsCache)
        }
        variant.sources.res?.addGeneratedSourceDirectory(gen, GenerateLauncherIconTask::outputDir)
        if (!hasManualNetworkSecurityConfig) {
            val genNsc = tasks.register(
                "generate${variant.name.replaceFirstChar { it.uppercase() }}NetworkSecurityConfig",
                GenerateNetworkSecurityConfigTask::class.java,
            ) {
                baseTrust.set(networkSecurity.baseTrust)
                baseCleartext.set(networkSecurity.baseCleartext)
                domainRules.set(networkSecurity.domainRules)
                caAssetsDir.set(networkCaAssetsDir)
            }
            variant.sources.res?.addGeneratedSourceDirectory(genNsc, GenerateNetworkSecurityConfigTask::outputDir)
        }
        val genHardeningManifest = tasks.register(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}HardeningManifest",
            GenerateHardeningManifestTask::class.java,
        ) {
            memtagMode.set("sync")
            nativeHeapZeroInitialized.set(true)
            allowCrossUidActivitySwitchFromBelow.set(false)
            if (!hasManualNetworkSecurityConfig) {
                networkSecurityConfig.set("@xml/network_security_config")
            }
        }
        variant.sources.manifests.addGeneratedManifestFile(
            genHardeningManifest,
            GenerateHardeningManifestTask::outputManifest,
        )
        // Optional per-form-factor manifest overlay (e.g. src/watch/AndroidManifest.xml)
        // merged on top of src/main/AndroidManifest.xml when building for that form factor.
        val formFactorManifest = File(projectDir, "src/$formFactor/AndroidManifest.xml")
        if (formFactorManifest.isFile) {
            variant.sources.manifests.addStaticManifestFile(formFactorManifest.absolutePath)
        }
        // Form-factor manifest entries are injected here rather than
        // hand-written per app. Spatial builds get the XR uses-features
        // plus the FULL_SPACE_MANAGED start mode (see InjectXrManifestTask;
        // no app uses Home Space) and are only ever served to headsets by
        // the App Store. Watch builds instead declare the watch feature
        // as required, which keeps them out of phone installs. Phone
        // builds get neither.
        when (formFactor) {
            "phone" -> Unit
            "tv" -> {
                val injectTvManifest =
                    tasks.register<InjectTvManifestTask>("inject${variant.name.replaceFirstChar { it.uppercase() }}TvManifest")
                variant.artifacts
                    .use(injectTvManifest)
                    .wiredWithFiles(
                        InjectTvManifestTask::mergedManifest,
                        InjectTvManifestTask::updatedManifest,
                    )
                    .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            }
            "watch" -> {
                val injectWatchManifest =
                    tasks.register<InjectWatchManifestTask>("inject${variant.name.replaceFirstChar { it.uppercase() }}WatchManifest")
                variant.artifacts
                    .use(injectWatchManifest)
                    .wiredWithFiles(
                        InjectWatchManifestTask::mergedManifest,
                        InjectWatchManifestTask::updatedManifest,
                    )
                    .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            }
            "spatial" -> {
                val injectXrManifest =
                    tasks.register<InjectXrManifestTask>("inject${variant.name.replaceFirstChar { it.uppercase() }}XrManifest")
                variant.artifacts
                    .use(injectXrManifest)
                    .wiredWithFiles(
                        InjectXrManifestTask::mergedManifest,
                        InjectXrManifestTask::updatedManifest,
                    )
                    .toTransform(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            }
        }
    }
}

configure<com.android.build.api.dsl.ApplicationExtension> {
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    buildFeatures {
        compose = true
        // Repo-wide DEV_BUILD flag (see buildTypes below). Every app gets a
        // BuildConfig.DEV_BUILD constant: true for assembleDev, false for
        // assembleRelease. Gate experimental/dev-only features on it so
        // R8 strips them from release builds.
        buildConfig = true
    }

    namespace = "com.vayunmathur${path.replace(":", ".")}"
    compileSdk {
        // Platform 37.1+ for the current Compose train (BOM 2026.09.00).
        version = release(37) {
            minorApiLevel = 1
        }
    }
    //compileSdkExtension = 19

    androidResources {
        generateLocaleConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // Repo-wide Robolectric default SDK: build-logic/shared-test-resources holds a
    // robolectric.properties with `sdk=<ROBOLECTRIC_DEFAULT_SDK>` (see TestCoverage.kt),
    // merged by Robolectric as the base config for every test class without an explicit
    // `@Config(sdk = ...)`. Per-module `testOptions.unitTests.isReturnDefaultValues`
    // settings are untouched — that flag is never set here (it hides bugs).
    sourceSets.getByName("test").resources.srcDir(File(rootDir, "build-logic/shared-test-resources"))
    // Shared deterministic test-await helper (see DeterministicAwait.kt):
    // one Kotlin source dir shared by every module's unit tests, mirroring
    // the shared-test-resources wiring above. No new Gradle module.

    lint {
        checkDependencies = true
        // `abortOnError` is the only switch that lets lint fail anything. AGP's
        // AndroidLintTextOutputTask returns early on lint's error exit code unless it is
        // set, and it reads the same DSL value for `lintVitalRelease` — so while this was
        // off, `fatal` below was decorative and neither `./gradlew lint` nor
        // `assembleRelease` could fail on a Toast.
        //
        // It does not distinguish Error from Fatal, so the two gates below only work if
        // every other issue is demoted to `warning` first. There is no wildcard for that:
        // `lintConfig` with `id="all"` would also enable every default-off check, so the
        // backlog is listed by id. A new Error-severity check appearing (an AGP bump, a
        // new detector) will fail every module until it is triaged into this list or
        // fixed - that is the intended failure mode, not a surprise.
        abortOnError = true
        // Don't fail on missing translations - empty skeletons exist for Weblate.
        disable += listOf("MissingTranslation")
        // Advisory: reported by `./gradlew lint`, never blocking. Each of these is Error
        // (ExtraTranslation is Fatal) by default and has a pre-existing backlog.
        // Lint sweep (warn-then-error): the three comment detectors land here
        // as warnings; they promote to fatal with the rest at promotion.
        warning += listOf(
            "HardcodedText",
            // Built-in checks.
            "ContextCastToActivity",
            "ExtraTranslation",
            "ForegroundServicePermission",
            "GestureBackNavigation",
            "LintError",
            "LocalContextGetResourceValueCall",
            "MissingIntentFilterForMediaSearch",
            "MissingPermission",
            "MissingQuantity",
            "NewApi",
            "NonObservableLocale",
            "NotificationPermission",
            "PermissionImpliesUnsupportedChromeOsHardware",
            "ProtectedPermissions",
            "QueryAllPackagesPermission",
            "RestrictedApi",
            "StartActivityAndCollapseDeprecated",
            "StateFlowValueCalledInComposition",
            "UnsafeOptInUsageError",
            "WrongConstant",
        )
        // Every Modern-Apps lint issue is blocking. A finding must be fixed in
        // code; it may not be demoted, suppressed, or baselined to land.
        // Toast is banned repo-wide, DirectComposeAnimation keeps motion in
        // the shared helpers, and FileLength caps Kotlin file size (350 ui /
        // 800 elsewhere): oversized screen files hide brace-imbalance
        // breakage and rot into helper grab-bags. Split first.
        fatal += listOf(
            "ToastUsage",
            "DirectAndroidLog",
            "DirectBuildDatabase",
            "DirectComposeAnimation",
            "FileLength",
            "OneComposablePerFile",
            "PackageStructure",
            "RawScaffoldInApp",
            "ScaffoldLoading",
            "ScaffoldSearch",
            "Room2Usage",
            "WindowInsetsInReusableComponent",
            "ExceptionMarkerFormat",
            "TodoEvasion",
            "CommentedOutCode",
            "RouteScreenshotCoverage",
            "DialogAsRoute",
            "FixtureDeterminism",
            "NoDeadClick",
            "LibraryUiString",
            "StringScreenshotCoverage",
            "XliffPlaceholder",
            "StringCategory",
        )
    }

    // Every app declares the same res/resources.properties (unqualifiedResLocale) for
    // per-app locale config. Share a single committed copy instead of one file per app.
    // (Generated res dirs are NOT scanned by extractSupportedLocales, so this must be a
    // real res source directory.)
    sourceSets.getByName("main").res.directories.add(File(rootDir, "build-logic/shared-res").absolutePath)
    val formFactorResDir = File(projectDir, "src/$formFactor/res")
    if (formFactorResDir.isDirectory) {
        sourceSets.getByName("main").res.directories.add(formFactorResDir.absolutePath)
    }

    ndkVersion = NDK_VERSION

    defaultConfig {
        minSdk = 31
        versionCode = appVersionCode
        versionName = appVersionName
        targetSdk = 37
        // Launch-no-crash tests run on-device (connectedDevAndroidTest). Mirrors
        // :library:map, the only other module with an androidTest source set.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // arm64-v8a only by default — all phones/tablets + Apple Silicon emulator are
        // arm64. AGP otherwise configures buildCMakeDebug for armeabi-v7a/x86/x86_64
        // which wastes time and broke when offline router's sqlite3.c was removed.
        // finalizeDsl above adjusts this per form factor (watch clears it
        // for armeabi-v7a only; tv adds armeabi-v7a alongside).
        ndk {
            abiFilters.add(ABI_ARM64)
            // `-PemulatorAbi=x86_64` additionally packages x86_64, so a native module can
            // be run in an emulator on an x86_64 host. Off unless asked for, so no release
            // build is affected. `rustNativeLib` automatically builds x86_64 alongside the
            // form-factor ABI whenever this property is set.
            if (emulatorX86_64) {
                abiFilters.add(ABI_X86_64)
            }
        }
    }

    signingConfigs {
        // Only create the release config when every required property is
        // present; release builds are gated on this below (see
        // verifyReleaseSigning), while dev keeps using the debug config.
        val isSigningConfigAvailable = missingReleaseSigningProperties.isEmpty()

        if (isSigningConfigAvailable) {
            create("release") {
                storeFile = file(project.property("RELEASE_STORE_FILE") as String)
                storePassword = project.property("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.property("RELEASE_KEY_ALIAS") as String
                keyPassword = project.property("RELEASE_KEY_PASSWORD") as String

                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                // Emits the `<apk>.idsig` sidecar. PackageInstallerSession calls
                // enableFsVerityToAddedApksWithIdsig() for any non-incremental install that
                // stages one, which is the only way to get fs-verity onto an APK - and
                // GrapheneOS refuses to update a preinstalled system app without it. Incremental
                // install, the other route to fs-verity, is barred for system packages. So
                // without this a preinstalled Modern App can only be changed by a full OS build.
                // The APK itself is unchanged; consumers that copy `*-release.apk` (collect-apks.sh,
                // the F-Droid publish) simply ignore the sidecar.
                enableV4Signing = true
            }
        }
    }

    // AGP auto-creates a `debug` build type; this repo only ships `dev` and `release`.
    // Point all test tasks at `dev` before dropping `debug` in the block below.
    testBuildType = "dev"

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Without a release config this still names `debug` so that `dev`
            // (initWith(release) below) keeps its developer signing. A real
            // `release` build never reaches signing in that state:
            // verifyReleaseSigning is wired into preReleaseBuild /
            // assembleRelease / bundleRelease / packageRelease below and
            // fails first with releaseSigningFailureMessage.
            signingConfig = if (signingConfigs.findByName("release") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"), proguardFile.absolutePath,
            )
            if (providers.gradleProperty("modernapps.r8NoOptimize").orNull == "true") {
                proguardFiles(File(rootDir, "build-logic/proguard-fast-local.pro").absolutePath)
            }
            // App-specific keeps belong next to the app, not in the shared root file.
            // Resolved to an absolute path here at configuration time so no Project
            // reference is captured in a task action (configuration cache).
            val appProguardFile = File(projectDir, "proguard-rules.pro")
            if (appProguardFile.exists()) {
                proguardFiles(appProguardFile.absolutePath)
            }
            buildConfigField("boolean", "DEV_BUILD", "false")
        }
        create("dev") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            // Dev variants are not debuggable (owner direction): a dev APK
            // installed on a device must not expose a debugger attach point.
            // initWith(release) already leaves this false; it is stated here
            // so the intent survives any change to the release type. The
            // Compose screenshot-test render tasks are host-side renders of
            // the testBuildType variant and do not need the installed APK to
            // be debuggable.
            isDebuggable = false
            // Project libraries publish a real `dev` variant (see
            // common-conventions-library), so `dev` consumers match it by
            // exact name — no fallback is exercised for any project library,
            // and assembleDev shares the one library variant that library
            // unit tests (testDevUnitTest) build. This fallback list only
            // ever applies to external (Maven) AARs, which ship just
            // debug/release.
            matchingFallbacks += listOf("debug", "release")
            ndk {
                abiFilters.clear()
                abiFilters.add(ABI_ARM64)
                if (emulatorX86_64) {
                    abiFilters.add(ABI_X86_64)
                }
            }
            // initWith(release) copied DEV_BUILD=false; dev is a developer build, so flip it on.
            buildConfigField("boolean", "DEV_BUILD", "true")
            // Coverage for the launch-no-crash rollout and everything after it:
            // unit-test coverage via createDevUnitTestCoverageReport, on-device
            // coverage via the connectedDevAndroidTest + coverage report tasks.
            // Enable coverage for unit tests
            enableUnitTestCoverage = true
            // Enable coverage for instrumentation tests
            enableAndroidTestCoverage = true
        }
    }

    packaging {
        resources {
            // Multiple dependencies ship license/notice/metadata files and
            // JVM-only coroutine debug probes or Kotlin reflection builtins
            // that collide on merge or bloat every release APK unnecessarily.
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/androidx/**",
                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "META-INF/proguard/**",
                "META-INF/com.android.tools/**",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "kotlin/*.kotlin_builtins",
                "kotlin/**/*.kotlin_builtins",
            )
            // protoc copies every .proto it compiles into the jar's resources, so any app
            // depending on a protobuf module ships its schemas plus protobuf's well-known
            // types - on the order of 100 KB of source that nothing reads. Every protobuf
            // module here (:appstore via grpc-protobuf-lite, :youpipe:extractor,
            // :auto:protocol) is lite, and lite never looks at a .proto at runtime; only
            // full-protobuf descriptor reflection would, and nothing in the repo uses it.
            excludes += setOf("**/*.proto", "*.proto")
        }
        // Left at the AGP default (false), which stores .so and .dex uncompressed so the
        // platform can mmap them straight out of the APK. MAOS ships these same APKs as
        // presigned prebuilts in the system image, and Soong requires `preprocessed: true`
        // for a presigned prebuilt targeting SDK >= 30 (otherwise it would re-zipalign and
        // wreck the v2 signature). A preprocessed APK is installed byte-for-byte, so Soong
        // rejects any compressed .so, and any compressed dex in a priv-app.
        //
        // This costs download size on :appstore, where the stored bytes _are_ the download
        // and native code plus dex is the bulk of every APK (dex ~236 MB and .so ~165 MB
        // across the repo, both roughly halving under deflate). It buys back install size
        // and first-launch time, since the libs no longer get extracted.
        jniLibs {
            useLegacyPackaging = false
        }
        dex {
            useLegacyPackaging = false
        }
    }
}

// Fail release builds loudly when release signing is not configured. This is
// deliberately execution-time and release-task-scoped, not a configuration-
// time throw: configuring a project (dev compiles, unit tests, lint, task
// listing) must keep working on machines without the release keystore. The
// failure is wired into preReleaseBuild so it fires before compilation/R8,
// and directly into the release assemble/bundle/package tasks as a backstop
// for any entry point that bypasses preReleaseBuild. Configuration-cache
// compatible: the task action captures only the plain failure-message String
// computed above; no Project reference crosses into it.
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

dependencies {
    constraints {
        // Align WorkManager/Glance's transitive androidx.sqlite:2.5.0 with the
        // catalog's 2.7.1 without adding sqlite to apps that don't use it.
        implementation(libs.androidx.sqlite)
        implementation(libs.androidx.sqlite.framework)
    }

    // Kotlin Coroutines — align main/runtime classpaths with kotlinx-coroutines-test
    // so devRuntimeClasspath, releaseRuntimeClasspath, and androidTest classpaths all
    // resolve the catalog's kotlinxCoroutines version without AGP strict-downgrade skew.
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // AndroidX Core & Lifecycle
    implementation(libs.kotlinx.datetime)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose UI (BOM Managed)
    implementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    // Material 3 is intentionally NOT declared here. Apps must consume Material only
    // through `:library:ui` (which exposes it via `api`), so all Material usage goes
    // through the curated wrappers in `com.vayunmathur.library.ui`.

    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    // Baseline + Startup Profiles (Android App Performance Score): every app
    // ships the ProfileInstaller runtime. An app opts into profiles by
    // dropping human-readable rule files at src/main/baseline-prof.txt
    // (methods/classes ART should AOT-compile) and src/main/startup-prof.txt
    // (startup classes AGP orders into the primary DEX); AGP compiles them
    // into assets/dexopt/baseline.prof / startup.prof in release APKs with
    // no per-app build wiring. Automated generation: add a Macrobenchmark
    // :baselineprofile module (androidx.baselineprofile plugin) that drives
    // cold start + critical journeys on a device and regenerates those files;
    // generation needs a device, authoring the HRF files does not. Reference
    // profile: notes/src/main/baseline-prof.txt + startup-prof.txt (cold-start
    // path). Verify a shipped profile with:
    //   apkanalyzer dex packages <apk> / unzip -l <apk> | grep dexopt
    implementation(libs.androidx.profileinstaller)

    implementation(project(":library"))
    implementation(project(":library:ui"))
    // Repo-wide logging facade (com.vayunmathur.library.log.Log). Direct
    // android.util.Log use is banned by the DirectAndroidLog lint check.
    implementation(project(":library:log"))
    // Repo-wide pure-Rust seccomp-BPF syscall allowlist installed automatically at
    // process startup via SeccompInitProvider.
    implementation(project(":library:seccomp"))

    // Repo-specific lint checks (currently: no Toast).
    lintChecks(project(":lint-rules"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)

    // JVM unit-test harness shared by every app (plain JUnit, Robolectric including
    // Compose-under-Robolectric via createComposeRule, coroutines-test). The compose
    // test artifact version comes from the BOM, like the main-source Compose deps.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Bare ComponentActivity for Robolectric Compose tests (createComposeRule needs the
    // manifest entry; the artifact ships only a manifest, no code). Scoped to `dev`,
    // the variant unit tests run against (testBuildType = "dev"). `devImplementation`
    // has no static Kotlin-DSL accessor (the `dev` build type is repo-custom, unlike the
    // standard `debug`/`release`), so this uses add() like any custom configuration.
    add("devImplementation", libs.androidx.compose.ui.test.manifest)

    // Launch-no-crash tests (src/androidTest, run on-device via assemble +
    // `am instrument`). Wired once here so no app build file needs its own
    // block; modules without an androidTest source set compile nothing extra.
    // NOTE on compose ui-test below: its Espresso idle-sync reflects on hidden
    // InputManager APIs that no longer exist on current releases, so an on-device
    // compose-rule test still dies before its first line. The artifact is present so
    // androidTest sources resolve (and UiDevice polling, which covers Compose and
    // non-Compose screens alike with no Espresso involved, needs no rule at all);
    // prefer UiDevice polling on-device and createComposeRule only under Robolectric.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
}

// Merged coverage: a Gradle JacocoReport combining the unit-test .exec (Robolectric
// included) with the on-device .ec files ./test pulls to build/outputs/coverage-manual.
// AGP's own createDevUnitTestCoverageReport cannot take excludes (AGP-internal task
// type), so this task applies MERGED_COVERAGE_EXCLUDES (see TestCoverage.kt) and writes
// XML+HTML to build/reports/coverage/merged/. It depends on testDevUnitTest, so invoking
// it runs the unit tests first; whichever of .exec/.ec exist are merged (fileTrees are
// lenient about missing inputs). Skipped only when there is no execution data at all.
// Configuration-cache safe: all inputs are lazy file collections, no Project capture.
//
// NOTE: this intentionally does NOT apply the Gradle `jacoco` plugin. AGP wires its own
// JaCoCo agent onto unit-test tasks when enableUnitTestCoverage is on, and expects the
// Test tasks to carry no Gradle JacocoTaskExtension (`testDevUnitTest` fails to even
// materialize when one is present). The report below reuses AGP's own `jacocoAnt`
// configuration instead of adding another one — looked up lazily at task-registration
// time (AGP creates it when its JacocoPlugin applies, which can be after this script
// runs), pinned by AGP to the same version family as its own coverage agent so
// .exec/.ec files read cleanly.
val jacocoAntClasspath: FileCollection = objects.fileCollection().from(
    provider { configurations.getByName("jacocoAnt") },
)

tasks.register<JacocoReport>(MERGED_COVERAGE_TASK) {
    group = "verification"
    description = "Merged JaCoCo report for the dev variant: unit-test .exec, " +
        "<task>Native companion .exec, plus androidTest .ec files (whichever " +
        "exist), with generated-code excludes."
    dependsOn("testDevUnitTest")
    setJacocoClasspath(jacocoAntClasspath)
    classDirectories.from(mergedCoverageClassDirs(APP_UNIT_TEST_VARIANT))
    executionData.from(
        files(layout.buildDirectory.dir("outputs/unit_test_code_coverage/devUnitTest"))
            .asFileTree.matching { include("*.exec") },
        // The <task>Native companions (see RustNative.kt splitNativeLoadingTests)
        // are plain Gradle Test tasks, not AGP unit-test tasks, so their JaCoCo
        // agent writes build/jacoco/<task>Native.exec instead of AGP's
        // outputs/unit_test_code_coverage dir. Without this the quarantined
        // (native-loading / isolated) classes report 0% in every split module.
        files(layout.buildDirectory.dir("jacoco"))
            .asFileTree.matching { include("*Native.exec") },
        files(layout.buildDirectory.dir("outputs/coverage-manual"))
            .asFileTree.matching { include("*.ec") },
    )
    sourceDirectories.from(
        files(layout.projectDirectory.dir("src/main/java")),
        files(layout.projectDirectory.dir("src/main/kotlin")),
    )
    reports {
        xml.required.set(true)
        xml.outputLocation.set(layout.buildDirectory.file(MERGED_COVERAGE_XML_PATH))
        html.required.set(true)
        html.outputLocation.set(layout.buildDirectory.dir(MERGED_COVERAGE_HTML_PATH))
        csv.required.set(false)
    }
    onlyIf("there is unit or instrumented execution data to report on") {
        executionData.files.isNotEmpty()
    }
}

fun DependencyHandlerScope.justSoItShowsAsUsedSomewhere() {
    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)
}

// Apps consume Material only through `:library:ui` wrappers, but some re-exported
// Material 3 types (sheets, tabs, adaptive, etc.) are still marked @RequiresOptIn.
// Opt in globally so app code doesn't need to import Material's markers.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.optIn.addAll(
        "androidx.compose.material3.ExperimentalMaterial3Api",
        "androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        "androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi",
    )
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Reproducible builds: log SOURCE_DATE_EPOCH if present for verification
providers.environmentVariable("SOURCE_DATE_EPOCH").orNull?.let {
    logger.lifecycle("Reproducible build: SOURCE_DATE_EPOCH=$it")
}

// Shared deterministic test-await helper: AGP's variant API adds the
// shared Kotlin dir to every variant's unit-test component (the AGP 9
// replacement for Android/Kotlin source-set wiring). Unit tests only: the
// screenshotTest host component (Compose preview renders) shares the hostTests
// map but not the unit-test classpath (no compose-ui-test-junit4, no
// Robolectric), so adding the helper there breaks every preview-metadata
// module's `compile*ScreenshotTestKotlin`.
extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        variant.hostTests.forEach { (name, hostTest) ->
            if (name.equals("unitTest", ignoreCase = true)) {
                hostTest.sources.kotlin?.addStaticSourceDirectory(
                    rootDir.resolve("build-logic/shared-test/java").absolutePath,
                )
            }
        }
    }
}
