package com.vayunmathur.library.wearlink.watchfaces

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Picker-safety contract over the real Watch face files.
 *
 * Runs in this module's (working) unit tests and reads the watch-wear
 * manifest, strings and preview vectors plus the phone app's bundled
 * preview copies, so a face whose label, preview meta-data or preview
 * size would stall the system picker fails here. See
 * [WatchFaceCatalogueCheck] for why each rule matters.
 */
class WatchFaceCatalogueFilesTest {
    private fun repoFile(path: String): File {
        // Unit-test working directory is this module dir (library/wearlink).
        val fromModule = File("../../$path")
        if (fromModule.exists()) return fromModule
        return File(path)
    }

    @Test
    fun `watch wear manifest faces and phone preview copies are picker safe`() {
        val manifest = repoFile("watch-wear/src/main/AndroidManifest.xml").readText()
        val strings = repoFile("watch-wear/src/main/res/values/strings.xml").readText()
        val labelByName =
            Regex("""<string name="(\w+)">([^<]+)</string>""")
                .findAll(strings)
                .associate { it.groupValues[1] to it.groupValues[2] }

        val entries =
            Regex(
                """<service\s+android:name="\.service\.(\w+)"([^>]*)>(.*?)</service>""",
                RegexOption.DOT_MATCHES_ALL,
            ).findAll(manifest)
                .map { match ->
                    val attrs = match.groupValues[2]
                    val body = match.groupValues[3]
                    val labelName = Regex("""android:label="@string/(\w+)"""").find(attrs)?.groupValues?.get(1) ?: ""
                    FaceManifestEntry(
                        serviceClass = match.groupValues[1],
                        label = labelByName[labelName] ?: "",
                        permission = Regex("""android:permission="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: "",
                        hasWallpaperAction = body.contains("android.service.wallpaper.WallpaperService"),
                        hasWatchFaceCategory =
                            body.contains(
                                "com.google.android.wearable.watchface.category.WATCH_FACE",
                            ),
                        wallpaperResource = metaResource(body, "android.service.wallpaper"),
                        previewResource = metaResource(body, "com.google.android.wearable.watchface.preview"),
                        previewCircularResource =
                            metaResource(
                                body,
                                "com.google.android.wearable.watchface.preview_circular",
                            ),
                    )
                }.filter { it.hasWatchFaceCategory }
                .toList()

        val previewSizes =
            entries.map { it.previewResource }.distinct().associateWith { resource ->
                val fileName = resource.removePrefix("@drawable/") + ".xml"
                val wearXml = repoFile("watch-wear/src/main/res/drawable/$fileName")
                assertTrue(wearXml.exists(), "missing watch preview $fileName")
                // The phone app bundles an identical copy for its face list.
                val phoneXml = repoFile("watch/src/main/res/drawable/$fileName")
                assertTrue(phoneXml.exists(), "missing phone preview copy $fileName")
                assertTrue(phoneXml.readText() == wearXml.readText(), "phone preview copy differs: $fileName")
                val xml = wearXml.readText()
                PreviewSize(
                    widthDp = intAttr(xml, "android:width"),
                    heightDp = intAttr(xml, "android:height"),
                    viewportWidth = floatAttr(xml, "android:viewportWidth"),
                    viewportHeight = floatAttr(xml, "android:viewportHeight"),
                )
            }

        val problems = WatchFaceCatalogueCheck.validate(entries, previewSizes, setOf("@xml/watch_face"))
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    private fun metaResource(
        body: String,
        name: String,
    ): String =
        Regex("""<meta-data\s+android:name="${Regex.escape(name)}"\s+android:resource="([^"]+)"""")
            .find(body)
            ?.groupValues
            ?.get(1) ?: ""

    private fun intAttr(
        xml: String,
        attr: String,
    ): Int =
        Regex("""$attr="(\d+)dp"""")
            .find(xml)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull() ?: 0

    private fun floatAttr(
        xml: String,
        attr: String,
    ): Float =
        Regex("""$attr="([\d.]+)"""")
            .find(xml)
            ?.groupValues
            ?.get(1)
            ?.toFloatOrNull() ?: 0f
}
