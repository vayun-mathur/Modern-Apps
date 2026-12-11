package com.vayunmathur.watch.wear

import com.vayunmathur.library.wearlink.watchfaces.FaceManifestEntry
import com.vayunmathur.library.wearlink.watchfaces.PreviewSize
import com.vayunmathur.library.wearlink.watchfaces.WatchFaceCatalogueCheck
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Picker-safety contract for the real manifest and preview drawables.
 *
 * Reads the module's actual `AndroidManifest.xml`, strings and preview
 * vectors from `src/main` (the unit-test working directory is the
 * module dir) and runs the pure catalogue validator over them, so a
 * future face that drops its label, points a preview at a missing
 * resource, or ships an unsized/non-square preview fails here instead
 * of stalling the system picker on the watch.
 */
class WatchFaceCatalogueCheckTest {
    private fun moduleFile(path: String): File {
        val direct = File(path)
        if (direct.exists()) return direct
        return File("watch-wear/$path")
    }

    @Test
    fun `every manifest face service is picker safe`() {
        val manifest = moduleFile("src/main/AndroidManifest.xml").readText()
        val strings = moduleFile("src/main/res/values/strings.xml").readText()
        val labelByName =
            Regex("""<string name="(\w+)">([^<]+)</string>""")
                .findAll(strings)
                .associate { it.groupValues[1] to it.groupValues[2] }

        val servicePattern =
            Regex(
                """<service\s+android:name="\.service\.(\w+)"([^>]*)>(.*?)</service>""",
                RegexOption.DOT_MATCHES_ALL,
            )
        val entries =
            servicePattern
                .findAll(manifest)
                .map { match ->
                    val attrs = match.groupValues[2]
                    val body = match.groupValues[3]
                    val labelName =
                        Regex("""android:label="@string/(\w+)"""").find(attrs)?.groupValues?.get(1) ?: ""
                    val permission =
                        Regex("""android:permission="([^"]+)"""").find(attrs)?.groupValues?.get(1) ?: ""
                    FaceManifestEntry(
                        serviceClass = match.groupValues[1],
                        label = labelByName[labelName] ?: "",
                        permission = permission,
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
                val xml = moduleFile("src/main/res/drawable/$fileName").readText()
                PreviewSize(
                    widthDp = intAttr(xml, "android:width"),
                    heightDp = intAttr(xml, "android:height"),
                    viewportWidth = floatAttr(xml, "android:viewportWidth"),
                    viewportHeight = floatAttr(xml, "android:viewportHeight"),
                )
            }
        val wallpaperResources = setOf("@xml/watch_face")

        val problems = WatchFaceCatalogueCheck.validate(entries, previewSizes, wallpaperResources)
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }

    @Test
    fun `validator rejects a face with a missing preview`() {
        val entry =
            FaceManifestEntry(
                serviceClass = "BrokenWatchFaceService",
                label = "Broken",
                permission = WatchFaceCatalogueCheck.WALLPAPER_PERMISSION,
                hasWallpaperAction = true,
                hasWatchFaceCategory = true,
                wallpaperResource = "@xml/watch_face",
                previewResource = "@drawable/face_broken_preview",
                previewCircularResource = "@drawable/face_broken_preview",
            )
        val entries =
            List(WatchFaceCatalogueCheck.EXPECTED_FACE_COUNT) { i ->
                if (i ==
                    0
                ) {
                    entry
                } else {
                    entry.copy(
                        serviceClass = "Face$i",
                        label = "Face $i",
                        previewResource = "@drawable/face_ok_preview",
                        previewCircularResource = "@drawable/face_ok_preview",
                    )
                }
            }
        val problems =
            WatchFaceCatalogueCheck.validate(
                entries,
                mapOf("@drawable/face_ok_preview" to PreviewSize(200, 200, 200f, 200f)),
                setOf("@xml/watch_face"),
            )
        assertTrue(problems.any { it.contains("does not resolve") }, problems.joinToString("\n"))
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
