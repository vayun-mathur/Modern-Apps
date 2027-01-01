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
 * hardening attributes (`android:memtagMode="sync"` for synchronous ARM MTE tag
 * checking and `android:networkSecurityConfig="@xml/network_security_config"`
 * unless the app supplies its own manual config) to every app module.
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
    @get:Optional
    abstract val networkSecurityConfig: Property<String>

    @get:OutputFile
    abstract val outputManifest: RegularFileProperty

    @TaskAction
    fun generate() {
        val mode = memtagMode.get()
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
                |        android:networkSecurityConfig="$nsc"
                |        tools:replace="android:networkSecurityConfig" />
                |</manifest>
                |
                """.trimMargin()
            } else {
                """
                |<?xml version="1.0" encoding="utf-8"?>
                |<manifest xmlns:android="http://schemas.android.com/apk/res/android">
                |    <application android:memtagMode="$mode" />
                |</manifest>
                |
                """.trimMargin()
            }
        file.writeText(content)
    }
}
