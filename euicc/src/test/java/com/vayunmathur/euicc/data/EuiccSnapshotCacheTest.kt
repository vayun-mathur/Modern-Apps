package com.vayunmathur.euicc.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class EuiccSnapshotCacheTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        EuiccSnapshotCache.clear(app)
    }

    @Test
    fun `missing cache returns null`() {
        EuiccSnapshotCache.clear(app)
        assertNull(EuiccSnapshotCache.read(app))
    }

    @Test
    fun `write and read round-trip full snapshot`() {
        val snapshot =
            EuiccSnapshot(
                eid = "89044000001234567890123456789012",
                info =
                    EuiccInfo(
                        svn = "2.2.0",
                        ciPkIdListForVerification = listOf("aa", "bb"),
                        ciPkIdListForSigning = listOf("cc"),
                    ),
                profiles =
                    listOf(
                        Profile(
                            iccid = "9810",
                            iccidDisplay = "8901",
                            state = "enabled",
                            profileClass = "operational",
                            nickname = "Work",
                            serviceProvider = "Example Mobile",
                            name = "Plan 5G",
                        ),
                    ),
                notifications =
                    listOf(
                        Notification(
                            seqNumber = 4,
                            operation = "install",
                            address = "smdp.example.com",
                            iccidDisplay = "8901",
                        ),
                    ),
            )
        EuiccSnapshotCache.write(app, snapshot)
        assertTrue(EuiccSnapshotCache.cacheFile(app).exists())
        assertEquals(snapshot, EuiccSnapshotCache.read(app))
    }

    @Test
    fun `corrupt json recovers by deleting file and returning null`() {
        val file = EuiccSnapshotCache.cacheFile(app)
        file.parentFile?.mkdirs()
        file.writeText("{not valid json")
        assertNull(EuiccSnapshotCache.read(app))
        assertFalse(file.exists())
    }

    @Test
    fun `incompatible version recovers by deleting file and returning null`() {
        val file = EuiccSnapshotCache.cacheFile(app)
        file.parentFile?.mkdirs()
        file.writeText("""{"version":999,"profiles":[]}""")
        assertNull(EuiccSnapshotCache.read(app))
        assertFalse(file.exists())
    }

    @Test
    fun `clear removes cached snapshot`() {
        EuiccSnapshotCache.write(app, EuiccSnapshot(eid = "8904"))
        assertTrue(EuiccSnapshotCache.cacheFile(app).exists())
        EuiccSnapshotCache.clear(app)
        assertFalse(EuiccSnapshotCache.cacheFile(app).exists())
        assertNull(EuiccSnapshotCache.read(app))
    }
}
