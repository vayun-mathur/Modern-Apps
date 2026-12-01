package com.vayunmathur.appstore.data
import com.vayunmathur.appstore.platform.rank

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * F-Droid publishes some apps as one APK per architecture within a single release, all
 * sharing the same `added` timestamp. Handing the wrong one to the installer produces a
 * failure only Android can detect, at the very end of the install, so this selection is
 * the only place the mistake can be caught.
 */
class FDroidVersionSelectionTest {

    private val arm64Device = listOf("arm64-v8a", "armeabi-v7a", "armeabi")

    private fun version(
        added: Long,
        fileName: String,
        versionCode: Long = 1L,
        nativeCode: List<String> = emptyList(),
        requiredSplitTypes: List<String> = emptyList(),
        size: Long = 0L,
    ) = FDroidRepository.VersionCandidate(
        added = added,
        fileName = fileName,
        versionCode = versionCode,
        nativeCode = nativeCode,
        requiredSplitTypes = requiredSplitTypes,
        size = size,
    )

    @Test
    fun `picks the variant matching the device architecture`() {
        val release = listOf(
            version(200, "/app_x86_64.apk", versionCode = 14, nativeCode = listOf("x86_64")),
            version(200, "/app_arm64.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
            version(200, "/app_armv7.apk", versionCode = 13, nativeCode = listOf("armeabi-v7a")),
        )

        assertEquals("/app_arm64.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `prefers the primary ABI over a secondary one the device also supports`() {
        val release = listOf(
            version(200, "/app_armv7.apk", nativeCode = listOf("armeabi-v7a")),
            version(200, "/app_arm64.apk", nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app_arm64.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `prefers an architecture-specific build over a universal one`() {
        val release = listOf(
            version(200, "/app_universal.apk"),
            version(200, "/app_arm64.apk", nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app_arm64.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `a newer universal release beats an older architecture-specific release`() {
        // Distinct versionNames are distinct releases: the universal 2.0 build
        // runs on this device, so the older ABI-specific 1.0 must not shadow it
        // merely because a specific build ranks ahead of a universal one
        // *within* a release.
        val versions = listOf(
            FDroidRepository.VersionCandidate(
                added = 100,
                fileName = "/app_old_arm64.apk",
                versionName = "1.0",
                versionCode = 100,
                nativeCode = listOf("arm64-v8a"),
            ),
            FDroidRepository.VersionCandidate(
                added = 200,
                fileName = "/app_new_universal.apk",
                versionName = "2.0",
                versionCode = 200,
            ),
        )

        assertEquals("/app_new_universal.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `a newer release on a secondary ABI beats an older release on the primary ABI`() {
        val versions = listOf(
            FDroidRepository.VersionCandidate(
                added = 100,
                fileName = "/app_old_arm64.apk",
                versionName = "1.0",
                versionCode = 100,
                nativeCode = listOf("arm64-v8a"),
            ),
            FDroidRepository.VersionCandidate(
                added = 200,
                fileName = "/app_new_armv7.apk",
                versionName = "2.0",
                versionCode = 200,
                nativeCode = listOf("armeabi-v7a"),
            ),
        )

        assertEquals("/app_new_armv7.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `architecture preference still applies within one release`() {
        // Same versionName: one release published per-ABI, where the specific
        // build may carry the lower versionCode (per-ABI offsets). The ABI
        // preference must survive the cross-release fix.
        val versions = listOf(
            FDroidRepository.VersionCandidate(
                added = 200,
                fileName = "/app_universal.apk",
                versionName = "2.0",
                versionCode = 210,
            ),
            FDroidRepository.VersionCandidate(
                added = 200,
                fileName = "/app_arm64.apk",
                versionName = "2.0",
                versionCode = 200,
                nativeCode = listOf("arm64-v8a"),
            ),
        )

        assertEquals("/app_arm64.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `falls back to the universal build when no variant matches`() {
        val release = listOf(
            version(200, "/app_x86_64.apk", nativeCode = listOf("x86_64")),
            version(200, "/app_universal.apk"),
        )

        assertEquals("/app_universal.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `newest release still wins over an older one`() {
        val versions = listOf(
            version(100, "/app_old_arm64.apk", nativeCode = listOf("arm64-v8a")),
            version(200, "/app_new_arm64.apk", nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app_new_arm64.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `highest versionCode wins even when a lower versionCode was added later`() {
        val versions = listOf(
            version(200, "/app_reindexed_old.apk", versionCode = 11, nativeCode = listOf("arm64-v8a")),
            version(100, "/app_latest.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app_latest.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `added breaks the tie between equal versionCodes`() {
        val versions = listOf(
            version(100, "/app_first.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
            version(200, "/app_second.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app_second.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `falls back to an older release when the newest has no build for this device`() {
        val versions = listOf(
            version(100, "/app_old_arm64.apk", nativeCode = listOf("arm64-v8a")),
            version(200, "/app_new_x86.apk", nativeCode = listOf("x86_64")),
        )

        assertEquals("/app_old_arm64.apk", FDroidRepository.selectVersion(versions, arm64Device)?.fileName)
    }

    @Test
    fun `drops a package with no runnable build at all`() {
        val versions = listOf(
            version(200, "/app_x86_64.apk", nativeCode = listOf("x86_64")),
            version(100, "/app_x86.apk", nativeCode = listOf("x86")),
        )

        assertNull(FDroidRepository.selectVersion(versions, arm64Device))
    }

    @Test
    fun `drops a package with no versions`() {
        assertNull(FDroidRepository.selectVersion(emptyList(), arm64Device))
    }

    @Test
    fun `treats a multi-ABI build as matching on its best ABI`() {
        val release = listOf(
            version(200, "/app_armv7_only.apk", nativeCode = listOf("armeabi-v7a")),
            version(200, "/app_arm.apk", nativeCode = listOf("armeabi-v7a", "arm64-v8a")),
        )

        assertEquals("/app_arm.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `prefers a split-set base over a same-version module with no split types`() {
        // GMS (issue: "not a valid signed app file"): the base and its Dynamite
        // modules share one versionCode and ABI rank, so everything ties and the
        // encounter order (index hash order) used to elect a module.
        val release = listOf(
            version(200, "/gms/module-CronetDynamite_installtime.apk", nativeCode = listOf("arm64-v8a")),
            version(200, "/gms/base.apk", nativeCode = listOf("arm64-v8a"), requiredSplitTypes = listOf("base__density")),
        )

        assertEquals("/gms/base.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `prefers the larger file when split types also tie`() {
        val release = listOf(
            version(200, "/app_small.apk", nativeCode = listOf("arm64-v8a")),
            version(200, "/app_big.apk", nativeCode = listOf("arm64-v8a")),
        ).map {
            // Sizes stand in for base (192MB) vs module (12MB) when an index
            // hasn't recorded split types on either side.
            if (it.fileName.contains("big")) it.copy(size = 192_000_000L) else it.copy(size = 12_000_000L)
        }

        assertEquals("/app_big.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `never advertises a config split of a split-set release`() {
        // Proprietary mirror (issue #844): each release is a universal base plus its
        // config splits under one versionCode, and the splits carry no
        // requiredSplitTypes of their own. The ABI config split outranked its own
        // base on ABI fit and was advertised as the installable APK; the OS then
        // refused the session ("couldn't install X: it isn't built for this device").
        val release = listOf(
            version(200, "/app-12-config.arm64_v8a.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
            version(200, "/app-12.apk", versionCode = 12, requiredSplitTypes = listOf("base__abi", "base__density"), size = 100_000_000L),
            version(200, "/app-12-config.xxhdpi.apk", versionCode = 12),
        )

        assertEquals("/app-12.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `monolithic releases are unaffected by the split-set filter`() {
        val release = listOf(
            version(200, "/app-12.apk", versionCode = 12, nativeCode = listOf("arm64-v8a")),
            version(100, "/app-11.apk", versionCode = 11, nativeCode = listOf("arm64-v8a")),
        )

        assertEquals("/app-12.apk", FDroidRepository.selectVersion(release, arm64Device)?.fileName)
    }

    @Test
    fun `identifies Dynamite runtime modules by the installtime infix`() {
        assertEquals(true, FDroidRepository.isDynamiteModule("/gms/264230035/gms-264230035-CronetDynamite_installtime.apk"))
        assertEquals(true, FDroidRepository.isDynamiteModule("/gms/CronetDynamite_INSTALLTIME.apk"))
        assertEquals(false, FDroidRepository.isDynamiteModule("/gms/264230035/gms-264230035.apk"))
        assertEquals(false, FDroidRepository.isDynamiteModule("/gms/264230035/gms-264230035-config.en.apk"))
    }
}
