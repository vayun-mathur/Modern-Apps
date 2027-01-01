import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Generates an overlay Android manifest that applies fleet-wide `<application>`
 * hardening attributes to every app module:
 * - `android:memtagMode="sync"` for synchronous ARM MTE tag checking
 * - `android:nativeHeapZeroInitialized="true"` (API 31+) to zero-initialize native heap allocations
 * - `android:allowCrossUidActivitySwitchFromBelow="false"` (API 34+) to block background cross-UID
 *   task-stack hijacking (silently ignored on API 30–33)
 * - `android:networkSecurityConfig="@xml/network_security_config"` unless the app supplies its own
 *   manual config
 *
 * Companion fleet-wide manifest hardening enforced without source-manifest duplication:
 * - `android:extractNativeLibs="false"` is injected into every app's merged manifest by AGP from
 *   `packaging.jniLibs.useLegacyPackaging = false` in `common-conventions-app` and
 *   `common-conventions-wear` (specifying it in a source manifest triggers an AGP deprecation
 *   warning).
 * - `android:allowUntrustedActivityEmbedding` is an `<activity>`/`<activity-alias>` attribute (not
 *   an `<application>` attribute in `attrs_manifest.xml`) and already defaults to `false`; omitting
 *   `android:knownActivityEmbeddingCerts` trusts no external embedding certificates.
 *
 * Wired into every variant's manifest merger via
 * `variant.sources.manifests.addGeneratedManifestFile(...)` from
 * `common-conventions-app` and `common-conventions-wear` so app-wide hardening
 * stays owned by `build-logic` rather than any library module.
 */
@CacheableTask
abstract class GenerateHardeningManifestTask : DefaultTask() {
    @get:Input
    abstract val memtagMode: Property<String>

    @get:Input
    abstract val nativeHeapZeroInitialized: Property<Boolean>

    @get:Input
    abstract val allowCrossUidActivitySwitchFromBelow: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val networkSecurityConfig: Property<String>

    @get:OutputFile
    abstract val outputManifest: RegularFileProperty

    @TaskAction
    fun generate() {
        val mode = memtagMode.get()
        val zeroInit = nativeHeapZeroInitialized.get()
        val crossUid = allowCrossUidActivitySwitchFromBelow.get()
        val nsc = networkSecurityConfig.orNull?.takeIf { it.isNotBlank() }
        val file = outputManifest.get().asFile
        file.parentFile?.mkdirs()
        val content =
            if (nsc != null) {
                """
                |<?xml version="1.0" encoding="utf-8"?>
                |<manifest xmlns:android="http://schemas.android.com/apk/res/android"
                |    xmlns:tools="http://schemas.android.com/tools">
                |    <application
                |        android:memtagMode="$mode"
                |        android:nativeHeapZeroInitialized="$zeroInit"
                |        android:allowCrossUidActivitySwitchFromBelow="$crossUid"
                |        android:networkSecurityConfig="$nsc"
                |        tools:ignore="UnusedAttribute"
                |        tools:replace="android:networkSecurityConfig" />
                |</manifest>
                |
                """.trimMargin()
            } else {
                """
                |<?xml version="1.0" encoding="utf-8"?>
                |<manifest xmlns:android="http://schemas.android.com/apk/res/android"
                |    xmlns:tools="http://schemas.android.com/tools">
                |    <application
                |        android:memtagMode="$mode"
                |        android:nativeHeapZeroInitialized="$zeroInit"
                |        android:allowCrossUidActivitySwitchFromBelow="$crossUid"
                |        tools:ignore="UnusedAttribute" />
                |</manifest>
                |
                """.trimMargin()
            }
        file.writeText(content)
    }
}
