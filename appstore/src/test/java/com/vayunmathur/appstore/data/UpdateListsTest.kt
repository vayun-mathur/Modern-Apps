package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UpdateListsTest {

    private val self = "com.vayunmathur.appstore"

    private fun app(
        pkg: String,
        source: AppSource = AppSource.MODERN_APPS,
        versionCode: Long = 2L,
    ) = UnifiedApp(packageName = pkg, source = source, name = pkg, versionCode = versionCode)

    private fun installed(
        pkg: String,
        versionCode: Long = 1L,
        installer: String? = self,
    ) = InstalledInfo(
        packageName = pkg,
        name = pkg,
        versionName = null,
        versionCode = versionCode,
        installerPackage = installer,
    )

    private val enabled = setOf(AppSource.MODERN_APPS, AppSource.PLAYSTORE)

    @Test
    fun `own installs are eligible`() {
        val result = partitionUpdates(
            pending = listOf(app("a")),
            installed = mapOf("a" to installed("a")),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(listOf("a"), result.eligible.map { it.packageName })
        assertTrue(result.foreign.isEmpty())
    }

    @Test
    fun `play-installed apps are foreign not eligible`() {
        val result = partitionUpdates(
            pending = listOf(
                app("a", AppSource.PLAYSTORE),
                app("b", AppSource.PLAYSTORE),
            ),
            installed = mapOf(
                "a" to installed("a", installer = "com.android.vending"),
                "b" to installed("b", installer = self),
            ),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(listOf("b"), result.eligible.map { it.packageName })
        assertEquals(listOf("a"), result.foreign.map { it.packageName })
    }

    @Test
    fun `stale and disabled-source rows are dropped before partitioning`() {
        val result = partitionUpdates(
            pending = listOf(
                app("stale", versionCode = 1L),
                app("disabled", source = AppSource.FDROID),
            ),
            installed = mapOf("stale" to installed("stale"), "disabled" to installed("disabled")),
            enabled = setOf(AppSource.MODERN_APPS),
            ownPackage = self,
        )
        assertTrue(result.eligible.isEmpty())
        assertTrue(result.foreign.isEmpty())
    }

    @Test
    fun `a caught-up preferred source does not shadow a newer update from another source`() {
        // The preferred source's snapshot matches what is now installed (the
        // device caught up after the check ran); another source's still-newer
        // row is a real update and must survive the merge.
        val result = partitionUpdates(
            pending = listOf(
                app("a", AppSource.MODERN_APPS, versionCode = 2L),
                app("a", AppSource.PLAYSTORE, versionCode = 3L),
            ),
            installed = mapOf("a" to installed("a", versionCode = 2L)),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(
            listOf(3L),
            result.actionable.map { it.versionCode },
        )
        assertEquals(AppSource.PLAYSTORE, result.actionable.single().source)
    }

    @Test
    fun `an older preferred source does not shadow a newer update from another source`() {
        val result = partitionUpdates(
            pending = listOf(
                app("a", AppSource.MODERN_APPS, versionCode = 1L),
                app("a", AppSource.PLAYSTORE, versionCode = 3L),
            ),
            installed = mapOf("a" to installed("a", versionCode = 2L)),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(listOf(3L), result.actionable.map { it.versionCode })
    }

    @Test
    fun `preferred source still wins when both sources offer a newer version`() {
        val result = partitionUpdates(
            pending = listOf(
                app("a", AppSource.PLAYSTORE, versionCode = 3L),
                app("a", AppSource.MODERN_APPS, versionCode = 2L),
            ),
            installed = mapOf("a" to installed("a", versionCode = 1L)),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(listOf(2L), result.actionable.map { it.versionCode })
        assertEquals(AppSource.MODERN_APPS, result.actionable.single().source)
    }

    @Test
    fun `update owner counts when installer does not`() {
        val info = installed("a", installer = "com.android.vending").copy(
            updateOwnerPackage = self,
        )
        val result = partitionUpdates(
            pending = listOf(app("a")),
            installed = mapOf("a" to info),
            enabled = enabled,
            ownPackage = self,
        )
        assertEquals(listOf("a"), result.eligible.map { it.packageName })
    }

    @Test
    fun `higher priority owner blocks lower priority updates even when ahead`() {
        val owners = highestPriorityOwners(
            offlineIndex = mapOf(
                "fdroid.app" to PackageIndexRow("fdroid.app", AppSource.FDROID.name, 10L),
                "ma.app" to PackageIndexRow("ma.app", AppSource.MODERN_APPS.name, 10L),
            ),
            accrescentPackages = setOf("fdroid.app", "acc.app"),
            enabled = enabled,
        )
        assertEquals(AppSource.FDROID, owners["fdroid.app"])
        assertEquals(AppSource.ACCRESCENT, owners["acc.app"])
        assertEquals(AppSource.MODERN_APPS, owners["ma.app"])

        val result = partitionUpdates(
            pending = listOf(
                app("fdroid.app", AppSource.PLAYSTORE, versionCode = 11L),
                app("fdroid.app", AppSource.ACCRESCENT, versionCode = 11L),
                app("acc.app", AppSource.PLAYSTORE, versionCode = 11L),
                app("ma.app", AppSource.FDROID, versionCode = 11L),
                app("play.only", AppSource.PLAYSTORE, versionCode = 11L),
            ),
            installed = mapOf(
                "fdroid.app" to installed("fdroid.app", versionCode = 10L),
                "acc.app" to installed("acc.app", versionCode = 10L),
                "ma.app" to installed("ma.app", versionCode = 10L),
                "play.only" to installed("play.only", versionCode = 10L),
            ),
            enabled = enabled,
            ownPackage = self,
            knownOwners = owners,
        )
        assertEquals(listOf("play.only"), result.actionable.map { it.packageName })
    }

    @Test
    fun `disabled higher priority source does not block lower priority update`() {
        val withoutFdroid = enabled - AppSource.FDROID
        val owners = highestPriorityOwners(
            offlineIndex = mapOf(
                "fdroid.app" to PackageIndexRow("fdroid.app", AppSource.FDROID.name, 10L),
            ),
            accrescentPackages = emptySet(),
            enabled = withoutFdroid,
        )
        val result = partitionUpdates(
            pending = listOf(app("fdroid.app", AppSource.PLAYSTORE, versionCode = 11L)),
            installed = mapOf("fdroid.app" to installed("fdroid.app", versionCode = 10L)),
            enabled = withoutFdroid,
            ownPackage = self,
            knownOwners = owners,
        )
        assertEquals(listOf("fdroid.app"), result.actionable.map { it.packageName })
    }
}
