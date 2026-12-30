import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/**
 * Generates an overlay Android manifest that applies fleet-wide `<application>`
 * hardening attributes (currently `android:memtagMode="sync"` for synchronous
 * ARM MTE tag checking on all memory reads and writes) to every app module.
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

    @get:OutputFile
    abstract val outputManifest: RegularFileProperty

    @TaskAction
    fun generate() {
        val mode = memtagMode.get()
        val file = outputManifest.get().asFile
        file.parentFile?.mkdirs()
        file.writeText(
            """
            |<?xml version="1.0" encoding="utf-8"?>
            |<manifest xmlns:android="http://schemas.android.com/apk/res/android">
            |    <application android:memtagMode="$mode" />
            |</manifest>
            |
            """.trimMargin(),
        )
    }
}
