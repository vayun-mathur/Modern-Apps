import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/**
 * Injects the fleet-wide Android XR manifest entries into every app's merged
 * manifest (wired from `common-conventions-app` as a MERGED_MANIFEST
 * transform, so no app hand-writes them):
 *
 * - `android.software.xr.api.spatial` plus the controller, hand-tracking and
 *   eye-tracking input features, all `required="false"` — the same APK must
 *   install on phones, watches, TVs and headsets alike.
 * - The application-level start-mode property pinned to
 *   `XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED` (owner decision: no app uses
 *   Home Space).
 *
 * Entries already present with the same name are left untouched, so the
 * transform is idempotent and never duplicates an entry an app declared
 * itself.
 */
@CacheableTask
abstract class InjectXrManifestTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    abstract val updatedManifest: RegularFileProperty

    @TaskAction
    fun inject() {
        val androidNs = "http://schemas.android.com/apk/res/android"
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(mergedManifest.get().asFile)
        val root = document.documentElement

        fun directChildren(parent: Element, tagName: String): List<Element> {
            val out = mutableListOf<Element>()
            val nodes = parent.childNodes
            for (i in 0 until nodes.length) {
                val node = nodes.item(i)
                if (node is Element && node.tagName == tagName) out += node
            }
            return out
        }

        fun hasFeature(name: String): Boolean =
            directChildren(root, "uses-feature").any { it.getAttributeNS(androidNs, "name") == name }

        for (name in XR_FEATURES) {
            if (hasFeature(name)) continue
            val el = document.createElement("uses-feature")
            el.setAttributeNS(androidNs, "android:name", name)
            el.setAttributeNS(androidNs, "android:required", "false")
            root.appendChild(el)
        }

        val app = directChildren(root, "application").firstOrNull()
        if (app != null) {
            // Inspect only direct children of <application>: getElementsByTagName
            // would also match an <activity>-level <property>, falsely skipping
            // the application-level default.
            val hasProperty = directChildren(app, "property").any {
                it.getAttributeNS(androidNs, "name") == XR_START_MODE_PROPERTY
            }
            if (!hasProperty) {
                val el = document.createElement("property")
                el.setAttributeNS(androidNs, "android:name", XR_START_MODE_PROPERTY)
                el.setAttributeNS(androidNs, "android:value", XR_START_MODE_VALUE)
                app.appendChild(el)
            }
        }

        val transformer = TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.ENCODING, "utf-8")
        }
        val outFile = updatedManifest.get().asFile
        outFile.parentFile?.mkdirs()
        outFile.outputStream().use { out ->
            transformer.transform(DOMSource(document), StreamResult(out))
        }
    }

    private companion object {
        const val XR_START_MODE_PROPERTY = "android.window.PROPERTY_XR_ACTIVITY_START_MODE"
        const val XR_START_MODE_VALUE = "XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED"
        val XR_FEATURES = listOf(
            "android.software.xr.api.spatial",
            "android.hardware.xr.input.controller",
            "android.hardware.xr.input.hand_tracking",
            "android.hardware.xr.input.eye_tracking",
        )
    }
}
