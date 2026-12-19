import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    id("common-conventions-wear")
    id("common-conventions-preview-metadata")
}

launcherIcon {
    symbol = "watch"
}

/**
 * Copies only the Watch Face Push APKs (`*.apk`) and their validation tokens
 * (`tokens.json`) from `watch-faces/apks/` into a variant-scoped generated
 * assets directory, excluding `.apk.idsig` sidecars, `README.md`, and
 * `build_push_apks.py`. Configuration-cache safe via injected [FileSystemOperations].
 */
abstract class FilterWatchFacePushAssetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun syncAssets() {
        fs.sync {
            from(sourceDir) {
                include("*.apk", "tokens.json")
            }
            into(outputDir)
        }
    }
}

android {
    // Same applicationId + signing as the phone Watch app: the conduit
    // handshake and the signature permission require one identity.
    namespace = "com.vayunmathur.watch.wear"
    defaultConfig {
        applicationId = "com.vayunmathur.watch"
        minSdk = 31
    }
}

androidComponents {
    val watchFacesApksDir = layout.projectDirectory.dir("../watch-faces/apks")
    onVariants { variant ->
        val syncTask = tasks.register<FilterWatchFacePushAssetsTask>(
            "sync${variant.name.replaceFirstChar { it.uppercase() }}WatchFacePushAssets",
        ) {
            sourceDir.set(watchFacesApksDir)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(
            syncTask,
            FilterWatchFacePushAssetsTask::outputDir,
        )
    }
}

dependencies {
    implementation(project(":library:ui"))
    implementation(project(":library:wearlink"))
    implementation(libs.androidx.wear.ongoing)
    implementation(libs.androidx.wear.watchface)
    implementation(libs.androidx.wear.watchface.complications.data.source.ktx)
    implementation(libs.androidx.wear.watchfacepush)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    // On-device UiAutomator e2e (src/androidTest): the wear convention wires
    // unit-test deps only, so the instrumented deps are declared here,
    // mirroring common-conventions-app's androidTest block.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.uiautomator)
}
