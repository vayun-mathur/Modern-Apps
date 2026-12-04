package com.vayunmathur.travel.platform

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.room.SqlCipherDbCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Host-side wiring proof for travel platform backup: the SQLCipher codec
 * itself needs a device (native SQLCipher + AndroidKeyStore), so this
 * pins the parts a host JVM can prove — the manifest selects
 * [AppBackupAgent] with allowBackup, the agent carries the codec and the
 * shared DataStore file, and both extraction-rule channels exclude the
 * raw encrypted DB and its wrapped passphrase.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TravelBackupAgentTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun manifestSelectsBackupAgentWithAllowBackup() {
        val info = ctx.packageManager.getApplicationInfo(ctx.packageName, 0)
        assertTrue(info.flags and ApplicationInfo.FLAG_ALLOW_BACKUP != 0)
        assertEquals(
            "com.vayunmathur.travel.platform.AppBackupAgent",
            info.backupAgentName,
        )
    }

    @Test
    fun agentCarriesSqlCipherCodecAndDatastore() {
        val agent = AppBackupAgent()
        assertSame(SqlCipherDbCodec, agent.dbCodec)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
    }

    @Test
    fun extractionRulesExcludeRawDbAndSecurePrefsOnBothChannels() {
        val resId = ctx.resources.getIdentifier("data_extraction_rules", "xml", ctx.packageName)
        assertTrue(resId != 0, "manifest dataExtractionRules resource resolves")
        val parser: XmlResourceParser = ctx.resources.getXml(resId)
        val sections = mutableMapOf<String, MutableSet<String>>()
        var section: String? = null
        var event = parser.eventType
        while (event != XmlResourceParser.END_DOCUMENT) {
            if (event == XmlResourceParser.START_TAG) {
                when (parser.name) {
                    "cloud-backup", "device-transfer" -> {
                        section = parser.name
                        sections[section] = mutableSetOf()
                    }
                    "exclude", "include" -> section?.let {
                        sections.getValue(it).add(
                            "${parser.name}:${parser.getAttributeValue(null, "domain")}:${parser.getAttributeValue(null, "path")}",
                        )
                    }
                }
            }
            if (event == XmlResourceParser.END_TAG && parser.name in sections) section = null
            event = parser.next()
        }
        for (channel in listOf("cloud-backup", "device-transfer")) {
            val rules = sections[channel].orEmpty()
            assertTrue("exclude:database:travel-db" in rules, "$channel must exclude raw travel-db, was $rules")
            assertTrue("exclude:database:travel-db-wal" in rules, "$channel must exclude travel-db-wal, was $rules")
            assertTrue("exclude:sharedpref:secure_prefs.xml" in rules, "$channel must exclude secure_prefs, was $rules")
        }
    }
}
