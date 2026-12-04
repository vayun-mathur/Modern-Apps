package com.vayunmathur.games.hub.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Platform backup must carry the hub database (via its codec), not just prefs. */
@RunWith(RobolectricTestRunner::class)
class AppBackupAgentTest {

    @Test
    fun backupAgentDeclaresDbCodecAndDatastore() {
        val agent = AppBackupAgent()
        // The codec is what turns the SQLCipher DB into a restorable payload;
        // without it BaseBackupAgent silently skips every dbConfig.
        assertNotNull(agent.dbCodec)
        assertEquals(listOf("datastore_default"), agent.datastoreNames)
    }
}
