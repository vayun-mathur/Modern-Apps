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
// `:module:ktlintCheck`). Mirrors common-conventions-app.
ktlint {
    version.set("1.5.0")
    filter {
        exclude("**/generated/**", "**/*.kts")
    }
}

// AGP 9 registers the unit-test Kotlin source set after the ktlint plugin
// builds its aggregate, so plain `ktlintFormat` misses
// ktlintTestSourceSetFormat. Wire it in by name (lazy).
tasks.named("ktlintFormat") {
    dependsOn("ktlintTestSourceSetFormat")
}

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

wireRoomSchemaLocation()
includeRobolectricClassesInCoverage()

val proguardFile
    get() = File(rootDir, "proguard-rules.pro")

val (releaseVersionCode, appVersionName) = readVersionInfoOnce()
val appVersionCode: Int = resolveAppVersionCode(releaseVersionCode)

// Release signing properties: all four are required together. Mirrors
// common-conventions-app: never silently sign a release APK with the debug key
// when RELEASE_STORE_FILE (or any sibling property) is absent.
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
// (same mechanism as common-conventions-app). Each app declares its symbol via
// `launcherIcon { symbol = "..." }`.
val launcherIcon = extensions.create("launcherIcon", LauncherIconExtension::class.java).apply {
    scale.convention(0.435)
}
val materialSymbolsRef = "819d78680a849ceef4c78f863d8753e3160b7c89"
val materialSymbolsCache = File(gradle.gradleUserHomeDir, "material-symbols-cache")

val networkSecurity = extensions.create("networkSecurity", NetworkSecurityExtension::class.java).apply {
    baseTrust.convention("")
    baseCleartext.convention(false)
    domainRules.convention(emptyList())
}
val networkCaAssetsDir = File(rootDir, "build-logic/ca")
val mainManifestFile = File(projectDir, "src/main/AndroidManifest.xml")
val hasManualNetworkSecurityConfig =
    mainManifestFile.isFile && mainManifestFile.readText().contains("android:networkSecurityConfig")

extensions.configure<com.android.build.api.variant.ApplicationAndroidComponentsExtension> {
    // Only `dev` and `release` ship, mirroring common-conventions-app and
    // common-conventions-library. Disabling `debug` ensures unit tests and
    // preview renders resolve against repo libraries' `dev` variant.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
    onVariants { variant ->
        val gen = tasks.register(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}LauncherIcon",
            GenerateLauncherIconTask::class.java,
        ) {
            symbol.set(launcherIcon.symbol)
            scale.set(launcherIcon.scale)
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

        // Shared deterministic test-await helper for unit tests only (never
        // screenshotTest, which has no compose-ui-test-junit4/Robolectric).
        variant.hostTests.forEach { (name, hostTest) ->
            if (name.equals("unitTest", ignoreCase = true)) {
                hostTest.sources.kotlin?.addStaticSourceDirectory(
                    rootDir.resolve("build-logic/shared-test/java").absolutePath,
                )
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
        buildConfig = true
    }

    // Hyphens are not valid in a Java package: `:watch:wear` -> `com.vayunmathur.watch.wear`.
    namespace = "com.vayunmathur${path.replace(":", ".").replace("-", ".")}"
    compileSdk {
        // Platform 37.1+ for the current Compose train (BOM 2026.09.00).
        version = release(37) {
            minorApiLevel = 1
        }
    }

    androidResources {
        generateLocaleConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    sourceSets.getByName("test").resources.srcDir(File(rootDir, "build-logic/shared-test-resources"))

    lint {
        checkDependencies = true
        abortOnError = true
        disable += listOf("MissingTranslation")
        warning += listOf(
            "HardcodedText",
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

    ndkVersion = NDK_VERSION

    defaultConfig {
        minSdk = 30
        versionCode = appVersionCode
        versionName = appVersionName
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Wear OS devices ship both 64-bit (arm64-v8a) and 32-bit (armeabi-v7a, e.g.
        // Pixel Watch) ABIs, so include both by default.
        ndk {
            abiFilters.add(ABI_ARM64)
            abiFilters.add(ABI_ARMV7)
            if (providers.gradleProperty("emulatorAbi").orNull?.trim() == ABI_X86_64) {
                abiFilters.add(ABI_X86_64)
            }
        }
    }

    signingConfigs {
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
                enableV4Signing = true
            }
        }
    }

    // Point all test tasks (and preview screenshot renders) at `dev`, matching
    // common-conventions-app and common-conventions-library.
    testBuildType = "dev"

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Without a release config this still names `debug` so that `dev`
            // (initWith(release) below) keeps its developer signing. A real
            // `release` build never reaches signing in that state:
            // verifyReleaseSigning below fails first with releaseSigningFailureMessage.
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
            // Dev variants are not debuggable (owner direction), matching
            // common-conventions-app's `dev`.
            isDebuggable = false
            // Project libraries publish a real `dev` variant, matched by
            // exact name; `debug`/`release` remain only as the external-AAR fallback.
            matchingFallbacks += listOf("debug", "release")
            buildConfigField("boolean", "DEV_BUILD", "true")
            enableUnitTestCoverage = true
            enableAndroidTestCoverage = true
        }
    }

    packaging {
        resources {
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
            excludes += setOf("**/*.proto", "*.proto")
        }
        jniLibs {
            useLegacyPackaging = false
        }
        dex {
            useLegacyPackaging = false
        }
    }
}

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
        implementation(libs.androidx.sqlite)
        implementation(libs.androidx.sqlite.framework)
    }

    // Kotlin Coroutines — align main/runtime classpaths with kotlinx-coroutines-test
    // so devRuntimeClasspath, releaseRuntimeClasspath, and test classpaths all
    // resolve the catalog's kotlinxCoroutines version without version skew.
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // AndroidX Core & Lifecycle
    implementation(libs.kotlinx.datetime)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)

    // Compose UI (BOM Managed)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)

    // Wear Compose
    implementation(libs.androidx.wear.compose.material)
    implementation(libs.androidx.wear.compose.foundation)

    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    // Repo-wide logging facade (com.vayunmathur.library.log.Log). Direct
    // android.util.Log use is banned by the DirectAndroidLog lint check.
    implementation(project(":library:log"))
    // Repo-wide pure-Rust seccomp-BPF syscall allowlist installed automatically at
    // process startup via SeccompInitProvider.
    implementation(project(":library:seccomp"))

    // Repo-specific lint checks.
    lintChecks(project(":lint-rules"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    add("devImplementation", libs.androidx.compose.ui.test.manifest)
}

val jacocoAntClasspath: FileCollection = objects.fileCollection().from(
    provider { configurations.getByName("jacocoAnt") },
)

tasks.register<JacocoReport>(MERGED_COVERAGE_TASK) {
    group = "verification"
    description = "Merged JaCoCo report for the dev variant: unit-test .exec " +
        "plus androidTest .ec files (whichever exist), with generated-code excludes."
    dependsOn("testDevUnitTest")
    setJacocoClasspath(jacocoAntClasspath)
    classDirectories.from(mergedCoverageClassDirs(APP_UNIT_TEST_VARIANT))
    executionData.from(
        files(layout.buildDirectory.dir("outputs/unit_test_code_coverage/devUnitTest"))
            .asFileTree.matching { include("*.exec") },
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

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// Reproducible builds: log SOURCE_DATE_EPOCH if present for verification
providers.environmentVariable("SOURCE_DATE_EPOCH").orNull?.let {
    logger.lifecycle("Reproducible build: SOURCE_DATE_EPOCH=$it")
}
