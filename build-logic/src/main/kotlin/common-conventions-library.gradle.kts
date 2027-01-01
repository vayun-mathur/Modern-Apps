import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.testing.Test
import org.gradle.testing.jacoco.tasks.JacocoReport

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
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

extensions.configure<com.android.build.api.variant.LibraryAndroidComponentsExtension> {
    // Only `dev` and `release` exist, mirroring common-conventions-app. AGP
    // always creates a `debug` build type and forbids removing it, so disable
    // its variants instead — no debug variant means no assembleDebug /
    // compileDebugKotlin tasks are generated, and the single non-release
    // library variant (`dev`) is the one app dev builds and unit tests share.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        variant.enable = false
    }
}

configure<com.android.build.api.dsl.LibraryExtension> {
    // Same unit-test setup as common-conventions-app: merged manifest/resources for
    // Robolectric, plus the shared robolectric.properties (default sdk).
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    sourceSets.getByName("test").resources.srcDir(File(rootDir, "build-logic/shared-test-resources"))
    // Shared deterministic test-await helper (see DeterministicAwait.kt):
    // one Kotlin source dir shared by every module's unit tests, mirroring
    // the shared-test-resources wiring above. No new Gradle module.

    buildFeatures {
        compose = true
    }

    namespace = "com.vayunmathur${path.replace(":", ".").replace("-", "")}"
    compileSdk {
        // Platform 37.1+ for the current Compose train (BOM 2026.09.00).
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        minSdk = 31
    }

    // AGP auto-creates a `debug` build type; this repo only ships `dev` and
    // `release`. Point all test tasks at `dev` (its variants stay enabled
    // while `debug` variants are disabled above).
    testBuildType = "dev"

    buildTypes {
        named("release") {
            // Coverage for unit tests, mirroring common-conventions-app so
            // library modules report into the same per-module tasks.
            // Enable coverage for unit tests
            enableUnitTestCoverage = true
        }
        create("dev") {
            // initWith(release): dev variants are not debuggable (owner
            // direction), and `release` is the non-debuggable build type.
            // The library DSL has no `isDebuggable` accessor (that lives on
            // the application DSL), so initialising from release is also how
            // the variant's debuggable attribute stays false — matching app
            // `dev`, which sets isDebuggable = false explicitly.
            initWith(getByName("release"))
            // Libraries never minify, so dev/release code is identical apart
            // from coverage below; stating it keeps the variant honest if a
            // library ever opts into minification.
            isMinifyEnabled = false
            // Same coverage flags app `dev` sets (common-conventions-app).
            // `dev` is a developer build and never ships.
            // Enable coverage for unit tests
            enableUnitTestCoverage = true
            // Enable coverage for instrumentation tests (the :library:map
            // on-device renderer harness).
            enableAndroidTestCoverage = true
            // Project libraries all publish a `dev` variant, so consumers
            // match it by exact name; this fallback only ever applies to
            // external (Maven) AARs, which ship just debug/release.
            matchingFallbacks += listOf("debug", "release")
        }
    }

    lint {
        // Every Modern-Apps lint issue is blocking in library modules too.
        // A finding must be fixed in code; it may not be demoted, suppressed,
        // or baselined to land. Toast is banned repo-wide, FileLength caps
        // Kotlin file size (split first), and DirectAndroidLog keeps all
        // logging on the repo facade.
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
            "XliffPlaceholder",
            "StringCategory",
        )
    }
}

dependencies {
    constraints {
        implementation(libs.androidx.sqlite)
        implementation(libs.androidx.sqlite.framework)
    }

    // Repo-specific lint checks (currently: no Toast).
    lintChecks(project(":lint-rules"))

    // Repo-wide logging facade (com.vayunmathur.library.log.Log). Direct
    // android.util.Log use is banned by the DirectAndroidLog lint check.
    // Self-excluded: this convention also applies to :library:log itself, and a
    // module depending on itself is a task-graph cycle (bundleLibCompileToJar
    // <-> compileJavaWithJavac). Configuration-time branch, cache-safe.
    if (project.path != ":library:log") {
        implementation(project(":library:log"))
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
    implementation(libs.androidx.compose.material3)

    // Kotlin Serialization
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)

    // JVM unit-test harness shared by every library (plain JUnit, Robolectric including
    // Compose-under-Robolectric via createComposeRule, coroutines-test). The compose
    // test artifact version comes from the BOM, like the main-source Compose deps.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // Bare ComponentActivity for Robolectric Compose tests (createComposeRule needs the
    // manifest entry; the artifact ships only a manifest, no code). It lands on the
    // unit-test classpath, whose variant is `dev` (testBuildType above).
    testImplementation(libs.androidx.compose.ui.test.manifest)

    // On-device test harness (src/androidTest; e.g. :library:map's renderer harness).
    // Same Espresso caveat as the app convention: the compose test artifact is present
    // so sources resolve, but prefer UiDevice polling on-device and createComposeRule
    // only under Robolectric.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
}

// Merged coverage: same shape as the app convention's task (see TestCoverage.kt), for
// the `dev` variant libraries test (testDevUnitTest). Writes XML+HTML to
// build/reports/coverage/merged/ with the shared generated-code excludes. Like the app
// side, this deliberately avoids the Gradle `jacoco` plugin (AGP owns the Test-task
// agent wiring) and reuses AGP's own `jacocoAnt` configuration for the report runtime,
// looked up lazily (AGP creates it when its JacocoPlugin applies).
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
    classDirectories.from(mergedCoverageClassDirs(LIBRARY_UNIT_TEST_VARIANT))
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

// Compile-only stub modules have no meaningful merged coverage; see
// COMPILE_ONLY_STUB_MODULES in TestCoverage.kt for the rationale.
if (project.path in COMPILE_ONLY_STUB_MODULES) {
    tasks.named(MERGED_COVERAGE_TASK) {
        onlyIf("compile-only stub module (see TestCoverage.kt)") { false }
    }
    // No real tests: the shared-test helper is injected into every library's
    // test source set, so Gradle 9 sees sources but discovers zero tests and
    // would fail the task. Allow empty discovery for stub modules only.
    // Lazy: AGP creates testDevUnitTest after this convention applies.
    tasks.withType<Test>().configureEach {
        if (name == "testDevUnitTest") {
            failOnNoDiscoveredTests.set(false)
        }
    }
}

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

// Shared deterministic test-await helper: same variant-API wiring as
// common-conventions-app (unit-test component only; never screenshotTest,
// which lacks the unit-test Robolectric/compose-test classpath).
extensions.configure<com.android.build.api.variant.LibraryAndroidComponentsExtension> {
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
