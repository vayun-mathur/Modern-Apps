package com.vayunmathur.education.platform

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.education.data.DB_NAME
import com.vayunmathur.education.data.educationDbConfigs
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.BeforeClass
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
class AppBackupAgentTest {

    companion object {
        @BeforeClass @JvmStatic fun installKeyStore() = FakeAndroidKeyStore.install()
    }

    @Test fun backupAgentDbCodec() {
        val agent = AppBackupAgent()
        assertNotNull(agent.dbCodec)
    }

    @Test fun backupAgentDatastores() {
        assertEquals(listOf("datastore_default"), AppBackupAgent().datastoreNames)
    }

    @Test fun dbConfigsNamePassphrase() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DatabaseHelper(context).storePassphrase("education-backup-test-passphrase")
        val configs = educationDbConfigs(context)
        assertEquals(listOf(DB_NAME to "education-backup-test-passphrase"), configs)
        assertEquals("education-db", DB_NAME)
    }
}
