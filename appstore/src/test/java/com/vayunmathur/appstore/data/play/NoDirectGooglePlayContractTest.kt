package com.vayunmathur.appstore.data.play

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Static contract guard: `appstore/src/main` must contain ZERO direct Google Play /
 * Aurora / FDFE / checkin / protobuf / `TrustBundle` / `BundledTrust` references.
 */
class NoDirectGooglePlayContractTest {
    private val forbiddenTokens =
        listOf(
            "android.clients.google.com",
            "auroraoss.com",
            "com.aurora.store",
            "/fdfe/",
            "/checkin",
            "PlayProtoCodec",
            "TrustBundle",
            "BundledTrust",
        )

    private fun locateAppstoreMainDir(): File {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val candidates =
            listOf(
                File(cwd, "src/main"),
                File(cwd, "appstore/src/main"),
            )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate appstore/src/main from ${cwd.absolutePath}")
    }

    @Test
    fun `appstore main sources contain zero direct Google Play or Aurora references`() {
        val mainDir = locateAppstoreMainDir()
        val javaDir = File(mainDir, "java")
        assertTrue(javaDir.isDirectory, "Missing ${javaDir.absolutePath}")

        val files =
            javaDir
                .walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .toList()
        assertTrue(files.isNotEmpty(), "Expected Kotlin sources under ${javaDir.absolutePath}")

        val violations = mutableListOf<String>()
        for (file in files) {
            val content = file.readText(Charsets.UTF_8)
            for (token in forbiddenTokens) {
                if (content.contains(token)) {
                    violations += "${file.relativeTo(mainDir).path}: contains forbidden '$token'"
                }
            }
        }
        assertTrue(
            violations.isEmpty(),
            "Direct Play / non-first-party violations found:\n${violations.joinToString("\n")}",
        )

        val legacyDeviceProps = File(mainDir, "res/raw/play_device_px_9a.properties")
        assertFalse(legacyDeviceProps.exists(), "Legacy Pixel 9a Play spoof properties must be deleted")
    }
}
