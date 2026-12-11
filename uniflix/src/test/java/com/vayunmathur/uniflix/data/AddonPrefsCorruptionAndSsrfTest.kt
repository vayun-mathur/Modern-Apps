package com.vayunmathur.uniflix.data

import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.uniflix.domain.ManifestError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Verifies [AddonPrefs] corruption recovery and [AddonStreamProvider] SSRF
 * alignment against non-standard IP literal encodings.
 */
@RunWith(RobolectricTestRunner::class)
class AddonPrefsCorruptionAndSsrfTest {
    @Test
    fun corruptAddonPrefsRecoversToEmptyDefaults() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val storeFile = context.preferencesDataStoreFile("uniflix_addons")
            storeFile.parentFile?.mkdirs()
            storeFile.writeBytes(byteArrayOf(0x00, 0xFF.toByte(), 0x7F, 0x11, 0x22))

            val prefs = AddonPrefs(context)
            assertNull(prefs.defaultAddonDbId.first())
            assertNull(prefs.subtitleLanguage.first())
            assertNull(prefs.audioLanguage.first())
        }

    @Test
    fun addonFetchUrlRejectsNonStandardPrivateIpLiterals() {
        assertFailsWith<ManifestError.Parse> {
            AddonStreamProvider.validateAddonFetchUrl("https://127.1/manifest.json")
        }
        assertFailsWith<ManifestError.Parse> {
            AddonStreamProvider.validateAddonFetchUrl("https://0177.0.0.1/manifest.json")
        }
        assertFailsWith<ManifestError.Parse> {
            AddonStreamProvider.validateAddonFetchUrl("https://2130706433/manifest.json")
        }
        assertFailsWith<ManifestError.Parse> {
            AddonStreamProvider.validateAddonFetchUrl("https://[::ffff:7f00:1]/manifest.json")
        }
    }
}
