package com.vayunmathur.uniflix.data

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Targeted identity updates: each converts the row to its own kind and
 * clears the other kind's source column, preserving config, enabled state,
 * priority and dbId; a missing row reports 0 instead of resurrecting it.
 */
@RunWith(RobolectricTestRunner::class)
class AddonTargetedUpdateTest {

    private fun db(): UniflixDatabase {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        return Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    private fun dao(): AddonDao {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, UniflixDatabase::class.java)
            .allowMainThreadQueries().build()
        return db.addonDao()
    }

    @Test fun updateManifestIdentity_convertsJsRowToHttp() = runTest {
        val dao = dao()
        val dbId = dao.upsert(
            AddonEntity(
                manifestUrl = "js:shared.id", baseUrl = "", addonId = "shared.id",
                name = "Shared", version = "1", enabled = false, priority = 3,
                configJson = """{"username":"u"}""", kind = "js", jsSource = "// src",
            ),
        )
        val rows = dao.updateManifestIdentity(
            dbId, "https://a.example/manifest.json", "https://a.example",
            "shared.id", "Shared HTTP", "2", updatedAt = 99L,
        )
        assertEquals(1, rows)
        val row = dao.getById(dbId)!!
        assertEquals("http", row.kind)
        assertEquals("", row.jsSource)
        assertEquals("https://a.example", row.baseUrl)
        assertEquals("https://a.example/manifest.json", row.manifestUrl)
        assertEquals("Shared HTTP", row.name)
        assertEquals("2", row.version)
        assertEquals(99L, row.updatedAt)
        assertNull(row.lastError)
        // Preserved user state.
        assertEquals("""{"username":"u"}""", row.configJson)
        assertEquals(false, row.enabled)
        assertEquals(3, row.priority)
    }

    @Test fun updateJsPlugin_convertsHttpRowToJs() = runTest {
        val dao = dao()
        val dbId = dao.upsert(
            AddonEntity(
                manifestUrl = "https://a.example/manifest.json",
                baseUrl = "https://a.example", addonId = "shared.id",
                name = "Shared", version = "1", priority = 2,
                configJson = """{"region":"EU"}""", kind = "http",
            ),
        )
        val rows = dao.updateJsPlugin(
            dbId, "js:shared.id", "shared.id", "Shared JS", "3", "// new src",
            updatedAt = 100L,
        )
        assertEquals(1, rows)
        val row = dao.getById(dbId)!!
        assertEquals("js", row.kind)
        assertEquals("", row.baseUrl)
        assertEquals("js:shared.id", row.manifestUrl)
        assertEquals("// new src", row.jsSource)
        assertEquals("Shared JS", row.name)
        assertEquals("""{"region":"EU"}""", row.configJson)
        assertEquals(2, row.priority)
    }

    @Test fun targetedUpdates_missingRowReturnZeroAndCreateNothing() = runTest {
        val dao = dao()
        assertEquals(
            0,
            dao.updateManifestIdentity(42L, "https://a/manifest.json", "https://a", "x", "X", "1", 1L),
        )
        assertEquals(0, dao.updateJsPlugin(42L, "js:x", "x", "X", "1", "// s", 1L))
        assertTrue(dao.observeAllOrdered().first().isEmpty())
        assertNull(dao.getById(42L))
    }

    @Test fun getByAddonId_findsRowAcrossKinds() = runTest {
        val dao = dao()
        dao.upsert(
            AddonEntity(
                manifestUrl = "js:shared.id", baseUrl = "", addonId = "shared.id",
                name = "Shared", kind = "js", jsSource = "// src",
            ),
        )
        assertEquals("shared.id", dao.getByAddonId("shared.id")?.addonId)
        assertNull(dao.getByAddonId("missing.id"))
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
        assertEquals(0, dao.updateJsPlugin(id, "js:p.one", "p.one", "Plugin", "2", "// v2", 42L))
        assertEquals(0, dao.count())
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
        val rows = dao.updateJsPlugin(id, "js:p.one", "p.one", "Plugin", "2", "// v2", 42L)
        assertEquals(1, rows)
        val after = dao.getById(id)!!
        assertEquals("// v2", after.jsSource)
        assertEquals("2", after.version)
        assertEquals("""{"username":"u"}""", after.configJson)
        assertEquals(false, after.enabled)
        assertEquals(5, after.priority)
        assertEquals(1, dao.observeAllOrdered().first().size)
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
}
