pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

// Deterministic R8 (reproducible release APKs, see gradle.properties
// android.r8.threadPoolSize): R8 9.5 races its worker threads while recording
// argument-type-strengthened signatures, so its output (method protos in
// classes.dex and the mapping hash embedded as the map id) depends on thread
// timing, CPU count and how many R8 tasks share AGP's in-process thread pool.
// Running each R8 task in its own worker process gives it its own pool, which
// gradle.properties sizes to one thread: every APK is then byte-identical on
// any machine (F-Droid's builder included) while tasks still run in parallel
// across apps (android.r8.maxWorkers). The version must equal `agp` in
// gradle/libs.versions.toml (settings plugins cannot read the catalog).
plugins {
    id("com.android.settings") version "9.5.0-alpha09"
}

android {
    execution {
        profiles {
            create("deterministicR8") {
                r8 {
                    runInSeparateProcess = true
                    jvmOptions += listOf(
                        "-Xmx3g", "-XX:+UseParallelGC", "-Dfile.encoding=UTF-8",
                        "-XX:ActiveProcessorCount=1",
                        "-Djava.util.concurrent.ForkJoinPool.common.parallelism=1",
                        "-Dcom.android.tools.r8.deterministicdebugging=true",
                    )
                }
            }
            // Local/dev release builds (`./install`): F-Droid / default Gradle builds
            // stay on `deterministicR8` above.
            //   - `fastR8` (`-Pmodernapps.fastR8=true`): bounded 4-thread R8 worker
            //     processes for `all` / large batches (48 workers x 4 threads = 192 vCPUs).
            //   - `fastR8Single` (`-Pmodernapps.fastR8=single`): 16-thread R8 worker
            //     processes for small multi-app batches (2-8 apps in parallel).
            //   - `fastR8InProc` (`-Pmodernapps.fastR8=inproc`): in-process R8 inside
            //     the warm Gradle daemon for 1-app incremental installs (zero JVM
            //     startup overhead, warm C2 JIT across builds).
            create("fastR8") {
                r8 {
                    runInSeparateProcess = true
                    jvmOptions += listOf(
                        "-Xmx3g", "-XX:+UseParallelGC", "-Dfile.encoding=UTF-8",
                        "-XX:ActiveProcessorCount=4",
                        "-XX:ParallelGCThreads=2",
                        "-XX:CICompilerCount=2",
                    )
                }
            }
            create("fastR8Single") {
                r8 {
                    runInSeparateProcess = true
                    jvmOptions += listOf(
                        "-Xmx6g", "-XX:+UseParallelGC", "-Dfile.encoding=UTF-8",
                        "-XX:ActiveProcessorCount=16",
                        "-XX:ParallelGCThreads=4",
                        "-XX:CICompilerCount=4",
                    )
                }
            }
            create("fastR8InProc") {
                r8 {
                    runInSeparateProcess = false
                }
            }
        }
        defaultProfile =
            when (providers.gradleProperty("modernapps.fastR8").orNull) {
                "single" -> "fastR8Single"
                "inproc" -> "fastR8InProc"
                "true" -> "fastR8"
                else -> "deterministicR8"
            }
    }
}

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // RingRTC is published by Signal, not to Maven Central. Scoped to org.signal so nothing else
        // resolves through it.
        maven("https://build-artifacts.signal.org/libraries/maven/") {
            content { includeGroup("org.signal") }
        }
    }
}

rootProject.name = "apps"
include(":lint-rules")
include(":library")
include(":library:network")
include(":library:biometric")
include(":library:downloadservice")
include(":library:ui")
include(":library:room")
include(":library:ink")
include(":library:e2ee-p2p")
include(":library:e2ee-openpgp")
include(":library:everysync-core")
include(":library:findfamily-core")
include(":library:widgets")
include(":library:work")
include(":library:ocr")
include(":library:map")
include(":library:ml")
include(":library:avatar")
include(":library:image")
include(":library:media")
include(":library:log")
include(":library:seccomp")
include(":library:rageshake")
include(":library:format")
include(":library:wearlink")
include(":library:weartiles")
include(":watch")
include(":watch:wear")
project(":watch:wear").projectDir = file("watch-wear")
// Resource-only Watch Face Format faces (one APK per face, hasCode=false).
// Generated by watch-faces/generate_wff.py; see watch-faces/README.md.
include(":watch-faces-analog")
project(":watch-faces-analog").projectDir = file("watch-faces/analog")
include(":watch-faces-pilot")
project(":watch-faces-pilot").projectDir = file("watch-faces/pilot")
include(":watch-faces-concentric")
project(":watch-faces-concentric").projectDir = file("watch-faces/concentric")
include(":watch-faces-digitalbold")
project(":watch-faces-digitalbold").projectDir = file("watch-faces/digital_bold")
include(":watch-faces-modular")
project(":watch-faces-modular").projectDir = file("watch-faces/modular")
include(":watch-faces-analogarcs")
project(":watch-faces-analogarcs").projectDir = file("watch-faces/analog_arcs")
include(":watch-faces-analogbold")
project(":watch-faces-analogbold").projectDir = file("watch-faces/analog_bold")
include(":watch-faces-pilotbold")
project(":watch-faces-pilotbold").projectDir = file("watch-faces/pilot_bold")
include(":watch-faces-adventure")
project(":watch-faces-adventure").projectDir = file("watch-faces/adventure")
include(":watch-faces-field")
project(":watch-faces-field").projectDir = file("watch-faces/field")
include(":watch-faces-expedition")
project(":watch-faces-expedition").projectDir = file("watch-faces/expedition")
include(":watch-faces-pacific")
project(":watch-faces-pacific").projectDir = file("watch-faces/pacific")
include(":watch-faces-chronograph")
project(":watch-faces-chronograph").projectDir = file("watch-faces/chronograph")
include(":watch-faces-vista")
project(":watch-faces-vista").projectDir = file("watch-faces/vista")
include(":watch-faces-largescale")
project(":watch-faces-largescale").projectDir = file("watch-faces/large_scale")
include(":watch-faces-boldutility")
project(":watch-faces-boldutility").projectDir = file("watch-faces/bold_utility")
include(":watch-faces-reveal")
project(":watch-faces-reveal").projectDir = file("watch-faces/reveal")
include(":watch-faces-prime")
project(":watch-faces-prime").projectDir = file("watch-faces/prime")
include(":watch-faces-corsa")
project(":watch-faces-corsa").projectDir = file("watch-faces/corsa")
include(":watch-faces-rotation")
project(":watch-faces-rotation").projectDir = file("watch-faces/rotation")
include(":watch-faces-create")
project(":watch-faces-create").projectDir = file("watch-faces/create")
include(":watch-faces-active")
project(":watch-faces-active").projectDir = file("watch-faces/active")
include(":watch-faces-bedtime")
project(":watch-faces-bedtime").projectDir = file("watch-faces/bedtime")
include(":watch-faces-downtime")
project(":watch-faces-downtime").projectDir = file("watch-faces/downtime")
include(":watch-faces-school")
project(":watch-faces-school").projectDir = file("watch-faces/school")
include(":watch-faces-track")
project(":watch-faces-track").projectDir = file("watch-faces/track")
include(":watch-faces-timeintime")
project(":watch-faces-timeintime").projectDir = file("watch-faces/time_in_time")
include(":watch-faces-abstract")
project(":watch-faces-abstract").projectDir = file("watch-faces/abstract")
include(":watch-faces-artsculture")
project(":watch-faces-artsculture").projectDir = file("watch-faces/arts_culture")
include(":watch-faces-colorform")
project(":watch-faces-colorform").projectDir = file("watch-faces/colorform")
include(":watch-faces-shapes")
project(":watch-faces-shapes").projectDir = file("watch-faces/shapes")
include(":watch-faces-ink")
project(":watch-faces-ink").projectDir = file("watch-faces/ink")
include(":watch-faces-weave")
project(":watch-faces-weave").projectDir = file("watch-faces/weave")
include(":watch-faces-curry")
project(":watch-faces-curry").projectDir = file("watch-faces/curry")
include(":library:carhost")
include(":calendar")
include(":contacts")
include(":pdf")
include(":openassistant")
include(":office")
include(":passwords")
include(":notes")
include(":news")
include(":podcasts")
include(":flashcards")
include(":files")
include(":photos")
include(":health")
include(":recipes")
include(":youpipe")
include(":youpipe:extractor")
include(":uniflix")
include(":findfamily")
include(":maps")
include(":games:chess")
include(":games:unblockjam")
include(":games:wordmaker")
include(":music")
include(":musichoarder")
include(":clock")
include(":games:pipes")
include(":games:solitaire")
include(":games:logicgate")
include(":games:voxels")
include(":games:sudoku")
include(":games:minesweeper")
include(":games:nonogram")
include(":games:arrows")
include(":games:kart")
include(":games:hub")
include(":email")
include(":securemail")
include(":weather")
include(":camera")
include(":sdk:openassistant")
include(":sdk:games")
include(":sdk:cast")
include(":sdk:controller")
include(":things")
include(":todo")
include(":education")
include(":everysync")
include(":travel")
include(":astronomy")
include(":translate")
include(":calculator")
include(":code")
include(":keyboard")
include(":speech")
include(":vpn")
include(":web")
include(":wallet")
include(":appstore")
include(":library:locationprovider")
include(":library:aosp-stubs")
include(":library:tv")
include(":library:xr")
include(":library:xr-stub")
include(":networklocation")
include(":fooddelivery")
include(":measure")
include(":taxi")
include(":communicate")
include(":communicate-dev")
include(":euicc")
include(":globalesim")
include(":backup")
include(":books")
include(":recorder")
include(":rewind")
include(":shop")
include(":share")
include(":launcher")
include(":cast")
include(":cast:protocol")
include(":home")
include(":home:protocol")
include(":remote")
include(":tuner")
include(":setupwizard")
include(":logviewer")
include(":rageshake")
include(":updater")
include(":parentalcontrols")
include(":screentime")
include(":emergency")
include(":auto")
include(":auto:protocol")

// Personal / private app modules live under personal/ (gitignored). Included only
// when present so the public repo still configures without them.
if (file("personal/dooraccess").exists()) {
    include(":personal:dooraccess")
}
if (file("personal/amazon").exists()) {
    include(":personal:amazon")
}
if (file("personal/kaiser").exists()) {
    include(":personal:kaiser")
}
if (file("personal/uniflix_strem").exists()) {
    include(":personal:uniflix_strem")
}

// Desktop JVM shells (Phase 2): host-side sync over the shared core.
include(":desktop:notes")
include(":desktop:passwords")
