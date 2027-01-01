package com.vayunmathur.appstore.data

import android.content.Context
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies the one-way prefs migration from the legacy two-toggle (`PROPRIETARY` +
 * `PLAYSTORE` / `play_store_enabled`) configuration into the single unified
 * [AppSource.PROPRIETARY] toggle, plus deduplication between signed `proprietary/repo`
 * listings and on-demand `api.maproj.org/api/play/` results.
 */
@RunWith(RobolectricTestRunner::class)
class UnifiedProprietaryToggleMigrationTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `legacy proprietary true and play false migrates to unified true`() {
        val prefs =
            mutablePreferencesOf(
                SettingsRepository.KEY_DISABLED_SOURCES to
                    setOf(
                        SettingsRepository.LEGACY_PLAYSTORE_SOURCE_NAME,
                        AppSource.FDROID.name,
                        AppSource.IZZY.name,
                        AppSource.ACCRESCENT.name,
                    ),
            )
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertTrue(SettingsRepository.migrateUnifiedProprietaryPrefs(prefs))
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertFalse(
            SettingsRepository.LEGACY_PLAYSTORE_SOURCE_NAME in
                prefs[SettingsRepository.KEY_DISABLED_SOURCES].orEmpty(),
        )
        assertEquals(true, prefs[SettingsRepository.KEY_UNIFIED_PROPRIETARY_MIGRATED])
    }

    @Test
    fun `legacy proprietary false and play true migrates to unified true`() {
        val prefs =
            mutablePreferencesOf(
                SettingsRepository.KEY_DISABLED_SOURCES to
                    setOf(
                        AppSource.PROPRIETARY.name,
                        AppSource.FDROID.name,
                        AppSource.IZZY.name,
                        AppSource.ACCRESCENT.name,
                    ),
            )
        // Before migration write: pure resolver already promotes unified PROPRIETARY to ON.
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        // Persisted migration removes PROPRIETARY from disabled_sources and marks migrated.
        assertTrue(SettingsRepository.migrateUnifiedProprietaryPrefs(prefs))
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertFalse(AppSource.PROPRIETARY.name in prefs[SettingsRepository.KEY_DISABLED_SOURCES].orEmpty())
    }

    @Test
    fun `legacy proprietary false and play false stays disabled`() {
        val prefs =
            mutablePreferencesOf(
                SettingsRepository.KEY_DISABLED_SOURCES to
                    setOf(
                        AppSource.PROPRIETARY.name,
                        SettingsRepository.LEGACY_PLAYSTORE_SOURCE_NAME,
                        AppSource.FDROID.name,
                        AppSource.IZZY.name,
                        AppSource.ACCRESCENT.name,
                    ),
            )
        assertFalse(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertTrue(SettingsRepository.migrateUnifiedProprietaryPrefs(prefs))
        assertFalse(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertTrue(AppSource.PROPRIETARY.name in prefs[SettingsRepository.KEY_DISABLED_SOURCES].orEmpty())
        assertFalse(
            SettingsRepository.LEGACY_PLAYSTORE_SOURCE_NAME in
                prefs[SettingsRepository.KEY_DISABLED_SOURCES].orEmpty(),
        )
    }

    @Test
    fun `legacy boolean play_store_enabled true promotes unified toggle to true`() {
        val prefs =
            mutablePreferencesOf(
                SettingsRepository.KEY_DISABLED_SOURCES to
                    setOf(
                        AppSource.PROPRIETARY.name,
                        SettingsRepository.LEGACY_PLAYSTORE_SOURCE_NAME,
                    ),
                SettingsRepository.KEY_LEGACY_PLAY_STORE_ENABLED to true,
            )
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertTrue(SettingsRepository.migrateUnifiedProprietaryPrefs(prefs))
        assertTrue(AppSource.PROPRIETARY in SettingsRepository.resolveEnabledSources(prefs))
        assertEquals(null, prefs[SettingsRepository.KEY_LEGACY_PLAY_STORE_ENABLED])
    }

    @Test
    fun `datastore round-trip migrates legacy play-only user and allows later disabling`() =
        runTest {
            SettingsRepository.editForTest(context) { prefs ->
                prefs.clear()
                prefs[SettingsRepository.KEY_DISABLED_SOURCES] =
                    setOf(
                        AppSource.PROPRIETARY.name,
                        AppSource.FDROID.name,
                        AppSource.IZZY.name,
                        AppSource.ACCRESCENT.name,
                    )
            }
            val scope = CoroutineScope(Dispatchers.Unconfined)
            try {
                val repo = SettingsRepository(context, scope)
                val migrated = repo.readEnabledSources()
                assertTrue(AppSource.PROPRIETARY in migrated)
                assertTrue(AppSource.MODERN_APPS in migrated)
                assertFalse(AppSource.FDROID in migrated)

                // Once migrated, disabling PROPRIETARY persists and stays OFF across re-reads.
                repo.setSourceEnabled(AppSource.PROPRIETARY, false)
                assertFalse(AppSource.PROPRIETARY in repo.readEnabledSources())
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `deduplicateCatalogAndRemote keeps one unified entry preferring signed proprietary repo when current`() {
        val repoWhatsApp =
            UnifiedApp(
                packageName = "com.whatsapp",
                source = AppSource.PROPRIETARY,
                name = "WhatsApp",
                versionCode = 100L,
                apkUrl = "https://static.maproj.org/proprietary/repo/whatsapp.apk",
                apkSha256 = "aaaa",
            )
        val proxyWhatsAppSame =
            UnifiedApp(
                packageName = "com.whatsapp",
                source = AppSource.PROPRIETARY,
                name = "WhatsApp",
                versionCode = 100L,
                apkUrl = null,
            )
        val proxyWhatsAppNewer =
            UnifiedApp(
                packageName = "com.whatsapp",
                source = AppSource.PROPRIETARY,
                name = "WhatsApp",
                versionCode = 101L,
                apkUrl = null,
            )
        val proxySpotify =
            UnifiedApp(
                packageName = "com.spotify.music",
                source = AppSource.PROPRIETARY,
                name = "Spotify",
                versionCode = 50L,
                apkUrl = null,
            )
        val fdroidAegis =
            UnifiedApp(
                packageName = "com.beemdevelopment.aegis",
                source = AppSource.FDROID,
                name = "Aegis",
                versionCode = 300L,
                apkUrl = "https://static.maproj.org/mirrors/fdroid/repo/aegis.apk",
            )
        val proxyAegis =
            UnifiedApp(
                packageName = "com.beemdevelopment.aegis",
                source = AppSource.PROPRIETARY,
                name = "Aegis",
                versionCode = 301L,
                apkUrl = null,
            )

        // Same version: signed proprietary/repo entry wins, no duplicate card.
        val mergedCurrent =
            deduplicateCatalogAndRemote(
                local = listOf(repoWhatsApp, fdroidAegis),
                remote = listOf(proxyWhatsAppSame, proxySpotify, proxyAegis),
            )
        assertEquals(3, mergedCurrent.size)
        val wa = mergedCurrent.single { it.packageName == "com.whatsapp" }
        assertEquals("https://static.maproj.org/proprietary/repo/whatsapp.apk", wa.apkUrl)
        // F-Droid reproducible build still outranks Proprietary even when remote has a higher versionCode.
        val aegis = mergedCurrent.single { it.packageName == "com.beemdevelopment.aegis" }
        assertEquals(AppSource.FDROID, aegis.source)
        // Uncached remote app appears once.
        assertEquals(1, mergedCurrent.count { it.packageName == "com.spotify.music" })

        // Strictly newer remote version beats stale proprietary/repo row without duplicating.
        val mergedNewer =
            deduplicateCatalogAndRemote(
                local = listOf(repoWhatsApp),
                remote = listOf(proxyWhatsAppNewer),
            )
        assertEquals(1, mergedNewer.size)
        assertEquals(101L, mergedNewer.single().versionCode)
        assertEquals(null, mergedNewer.single().apkUrl)
    }
}
