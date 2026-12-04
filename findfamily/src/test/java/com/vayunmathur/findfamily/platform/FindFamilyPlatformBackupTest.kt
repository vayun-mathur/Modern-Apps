package com.vayunmathur.findfamily.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.data.FindFamilyDbBackupCodec
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Host-side wiring proof for stock-OS platform backup. SQLCipher is native,
 * so the codec round-trip itself cannot run here; what can be proven on the
 * host is exactly what the platform would consult: the manifest's agent,
 * the agent's codec/config surface (database only — no DataStore, prefs or
 * files that could carry identity key material), and the merged
 * data-extraction rules that govern device transfer (and cloud, if the
 * agent were ever removed).
 */
@RunWith(AndroidJUnit4::class)
class FindFamilyPlatformBackupTest {

    private val app: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun manifestDeclaresBackupAgentWithAllowBackup() {
        val info = app.packageManager.getApplicationInfo(app.packageName, 0)
        assertEquals(
            "com.vayunmathur.findfamily.platform.AppBackupAgent",
            info.backupAgentName,
        )
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
    }

    @Test
    fun agentCarriesOnlyTheSanitizedDatabase() {
        val agent = AppBackupAgent()
        // The codec is the sanitizing wrapper, not the raw SQLCipher codec:
        // the plaintext export is scrubbed before it enters the payload.
        assertSame(FindFamilyDbBackupCodec, agent.dbCodec)
        // No identity-bearing stores ride along: the default DataStore holds
        // the userid and the ff_pqc identity keypair, secure_prefs holds the
        // wrapped DB passphrase. Neither may be copied in any form.
        assertTrue(agent.datastoreNames.isEmpty(), "no DataStore in platform backup")
        assertTrue(agent.prefNames.isEmpty(), "no shared prefs in platform backup")
        assertTrue(agent.extraFiles.isEmpty(), "no extra files in platform backup")
    }

    /** Parses the merged rules into section -> (kind, domain, path) triples. */
    private fun extractionRules(): Map<String, List<Triple<String, String, String>>> {
        val resId = app.resources.getIdentifier("data_extraction_rules", "xml", app.packageName)
        assertTrue(resId != 0, "manifest dataExtractionRules resource resolves")
        val parser: XmlResourceParser = app.resources.getXml(resId)
        val sections = mutableMapOf<String, MutableList<Triple<String, String, String>>>()
        var section: String? = null
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> {
                        section = parser.name
                        sections[section] = mutableListOf()
                    }
                    "exclude", "include" -> section?.let {
                        sections.getValue(it).add(
                            Triple(
                                parser.name,
                                parser.getAttributeValue(null, "domain") ?: "",
                                parser.getAttributeValue(null, "path") ?: "",
                            )
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        return sections
    }

    @Test
    fun extractionRulesExcludeRawDatabaseAndKeyStoresOnBothChannels() {
        val sections = extractionRules()
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            fun excluded(domain: String, path: String) =
                Triple("exclude", domain, path) in rules
            // The raw SQLCipher file (passphrase wrapped by a non-exportable
            // keystore key) would restore unopenable; sidecars included.
            for (path in listOf("passwords-db", "passwords-db-wal", "passwords-db-shm", "passwords-db-journal")) {
                assertTrue(excluded("database", path), "$channel must exclude raw $path, was $rules")
            }
            // The wrapped passphrase and the identity DataStore never copy.
            assertTrue(excluded("sharedpref", "secure_prefs.xml"), "$channel, was $rules")
            assertTrue(
                excluded("file", "datastore_default.preferences_pb"),
                "$channel must exclude the identity DataStore, was $rules",
            )
            // The decrypted watch snapshot is regenerated from Room, never
            // carried as a raw file.
            assertTrue(
                excluded("file", "wear-findfamily-snapshot.json"),
                "$channel, was $rules",
            )
        }
        // Coherent channels: cloud and device-transfer apply the same rules,
        // so neither can ship what the other forbids.
        assertEquals(sections["cloud-backup"], sections["device-transfer"])
    }
}
