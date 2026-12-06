package com.vayunmathur.library.wearlink.conduit

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Pins the per-app manifest contract the open-on-phone wake depends on:
 * for every app in [OpenOnPhoneContract.OPEN_APP_IDS] the phone manifest
 * must declare an exported `OpenOnPhoneReceiver` guarded by the CONDUIT
 * signature permission and answering [OpenOnPhoneContract.ACTION], the
 * module's `applicationId` must be the `com.vayunmathur.<appId>` package
 * the conduit host derives when no registration is known, a
 * `MainActivity` and an `OpenOnPhoneReceiver` source must exist, and the
 * watch send site must use the exact `/<appId>/open-on-phone` path (or,
 * for camera, the `OPEN_ON_PHONE` op). Reads the repo tree relative to
 * this module; fails loudly when an app drifts.
 */
class OpenOnPhoneManifestContractTest {
    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        while (true) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: fail("repo root not found from ${System.getProperty("user.dir")}")
        }
    }

    @Test
    fun `every open app declares the receiver, package and send path`() {
        val root = repoRoot()
        for (appId in OpenOnPhoneContract.OPEN_APP_IDS) {
            val module = File(root, appId)
            val manifest = File(module, "src/main/AndroidManifest.xml").readText()
            assertTrue(
                manifest.contains("android:name=\".sync.OpenOnPhoneReceiver\""),
                "$appId: OpenOnPhoneReceiver not declared",
            )
            assertTrue(
                manifest.contains("com.vayunmathur.watch.action.OPEN_ON_PHONE"),
                "$appId: OPEN_ON_PHONE action missing",
            )
            // The receiver block must be exported under the CONDUIT permission.
            val receiverBlock =
                manifest
                    .split("<receiver")
                    .firstOrNull { it.contains("OpenOnPhoneReceiver") }
                    ?: fail("$appId: receiver block missing")
            assertTrue(receiverBlock.contains("android:exported=\"true\""), "$appId: receiver not exported")
            assertTrue(
                receiverBlock.contains("android:permission=\"com.vayunmathur.watch.permissions.CONDUIT\""),
                "$appId: receiver not guarded by CONDUIT permission",
            )
            val gradle = File(module, "build.gradle.kts").readText()
            assertTrue(
                gradle.contains("applicationId = \"com.vayunmathur.$appId\""),
                "$appId: applicationId is not com.vayunmathur.$appId",
            )
            assertTrue(
                gradle.contains("wearlink"),
                "$appId: no wearlink dependency (CONDUIT uses-permission is merged from it)",
            )
            // Sources: receiver + a MainActivity for it to launch exist.
            val sources = module.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            assertTrue(sources.any { it.name == "OpenOnPhoneReceiver.kt" }, "$appId: receiver source missing")
            assertTrue(sources.any { it.name == "MainActivity.kt" }, "$appId: MainActivity missing")
            // Watch send site uses the exact contract path (camera: the op).
            val sendSites =
                sources.filter { candidate ->
                    val text = candidate.readText()
                    text.contains("open-on-phone") || text.contains("OPEN_ON_PHONE")
                }
            if (appId == "camera") {
                assertTrue(
                    sendSites.any { it.readText().contains("WearOpKind.OPEN_ON_PHONE") },
                    "camera: OPEN_ON_PHONE op send site missing",
                )
            } else {
                assertTrue(
                    sendSites.any { it.readText().contains("\"/$appId/open-on-phone\"") },
                    "$appId: no watch send site for /$appId/open-on-phone",
                )
            }
        }
        // The shared library manifest is what merges the CONDUIT
        // uses-permission (the sendBroadcast receiver permission) into
        // every consuming app; without it no receiver would be eligible.
        val wearlinkManifest =
            File(root, "library/wearlink/src/main/AndroidManifest.xml").readText()
        assertTrue(
            wearlinkManifest.contains(
                "<uses-permission android:name=\"com.vayunmathur.watch.permissions.CONDUIT\" />",
            ),
            "wearlink library manifest must declare the CONDUIT uses-permission",
        )
    }
}
