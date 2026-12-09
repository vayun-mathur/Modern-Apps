package com.vayunmathur.uniflix.data

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M1: refresh/re-import write targeted columns by dbId only. A stale
 * snapshot must never revert concurrent config/enable/priority writes, and
 * an addon deleted mid-refresh must not resurrect.
 */
@RunWith(RobolectricTestRunner::class)
class AddonTargetedUpdateTest {

    private fun db(): UniflixDatabase {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @Test fun manifestIdentityUpdatePreservesUserState() = runTest {
        val dao = db().addonDao()
        val id = dao.upsert(
            AddonEntity(
                manifestUrl = "https://a.example/manifest.json", baseUrl = "https://a.example",
                addonId = "a", name = "Alpha", version = "1", priority = 7,
                configJson = """{"cookie":"sess=1"}""",
            ),
        )
        // Concurrent writes land after the refresh read its snapshot:
        // config rotated (sign-in), addon disabled, priority changed.
        dao.setConfig(id, """{"cookie":"rotated"}""")
        dao.setEnabled(id, false)
        dao.setPriority(id, 3)
        val rows = dao.updateManifestIdentity(
            id, "https://a.example/manifest.json", "https://a.example",
            "a.fresh", "Alpha Fresh", "2", 99L,
        )
        assertEquals(1, rows)
        val after = dao.getById(id)!!
        assertEquals("a.fresh", after.addonId)
        assertEquals("Alpha Fresh", after.name)
        assertEquals("2", after.version)
        assertNull(after.lastError)
        assertEquals("""{"cookie":"rotated"}""", after.configJson)
        assertEquals(false, after.enabled)
        assertEquals(3, after.priority)
    }

    @Test fun manifestIdentityUpdateDoesNotResurrectDeleted() = runTest {
        val dao = db().addonDao()
        val id = dao.upsert(
            AddonEntity(
                manifestUrl = "https://a.example/manifest.json", baseUrl = "https://a.example",
                addonId = "a", name = "Alpha",
            ),
        )
        dao.deleteById(id)
        val rows = dao.updateManifestIdentity(
            id, "https://a.example/manifest.json", "https://a.example",
            "a.fresh", "Alpha Fresh", "2", 99L,
        )
        assertEquals(0, rows)
        assertEquals(0, dao.count())
        assertNull(dao.getById(id))
    }

    @Test fun jsReimportUpdatePreservesUserStateAndReplacesSource() = runTest {
        val dao = db().addonDao()
        val id = dao.upsert(
            AddonEntity(
                manifestUrl = "js:p.one", baseUrl = "", addonId = "p.one",
                name = "Plugin", version = "1", priority = 5, kind = "js",
                jsSource = "// v1", configJson = """{"username":"u"}""",
            ),
        )
        dao.setEnabled(id, false)
        val rows = dao.updateJsPlugin(id, "p.one", "Plugin", "2", "// v2", 42L)
        assertEquals(1, rows)
        val after = dao.getById(id)!!
        assertEquals("// v2", after.jsSource)
        assertEquals("2", after.version)
        assertEquals("""{"username":"u"}""", after.configJson)
        assertEquals(false, after.enabled)
        assertEquals(5, after.priority)
        assertEquals(1, dao.observeAllOrdered().first().size)
    }

    @Test fun jsReimportUpdateDoesNotResurrectDeleted() = runTest {
        val dao = db().addonDao()
        val id = dao.upsert(
            AddonEntity(
                manifestUrl = "js:p.one", baseUrl = "", addonId = "p.one",
                name = "Plugin", kind = "js", jsSource = "// v1",
            ),
        )
        dao.deleteById(id)
        assertEquals(0, dao.updateJsPlugin(id, "p.one", "Plugin", "2", "// v2", 42L))
        assertEquals(0, dao.count())
    }
}
