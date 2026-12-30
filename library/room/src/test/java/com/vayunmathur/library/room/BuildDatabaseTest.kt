package com.vayunmathur.library.room

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.util.databases
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildDatabaseTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        databases.values.forEach { runCatching { it.close() } }
        databases.clear()
    }

    @Test
    fun `buildDatabase caches one instance per database class`() {
        val first = context.buildDatabase(TestDatabase::class.java, null, "pw-one", "cache-db")
        val second = context.buildDatabase(TestDatabase::class.java, null, "pw-two", "cache-db")
        assertSame(first, second, "the cache wins over a second call, whatever it passes")
        assertSame(first, databases[TestDatabase::class])
    }

    @Test
    fun `reified buildDatabase returns the same cached instance`() {
        val byClass = context.buildDatabase(TestDatabase::class.java, null, "pw", "reified-db")
        val byType = context.buildDatabase<TestDatabase>(null, "pw", "reified-db")
        assertSame(byClass, byType)
    }

    @Test
    fun `uncached builds are distinct instances`() {
        val first = context.buildDatabaseUncached(TestDatabase::class.java, null, "pw", "uncached-a")
        val second = context.buildDatabaseUncached(TestDatabase::class.java, null, "pw", "uncached-a")
        assertNotSame(first, second)
        assertNull(databases[TestDatabase::class], "uncached builds must not populate the cache")
        first.close()
        second.close()
    }

    @Test
    fun `a database without a companion gets no migrations and still builds`() {
        val db = context.buildDatabase(PlainDatabase::class.java, null, "pw", "plain-db")
        assertSame(db, databases[PlainDatabase::class])
    }

    @Test
    fun `explicit migrations win over the companion`() {
        val db = context.buildDatabase(TestDatabase::class.java, emptyList(), "pw", "explicit-db")
        assertSame(db, databases[TestDatabase::class])
    }

    @Test
    fun `repository builds lazily once and exposes the application context`() {
        val repo = TestRepository(context)
        assertSame(context.applicationContext, repo.applicationContext)
        val first = repo.database
        assertSame(first, repo.database)
        assertSame(first, databases[TestDatabase::class])
    }

    @Test
    fun `repository with defaults constructs without touching the database`() {
        val repo = DefaultRepository(context)
        assertSame(context.applicationContext, repo.applicationContext)
        assertNull(databases[TestDatabase::class], "nothing is built until db is touched")
    }

    @Test
    fun `openAuxiliary builds a separate instance under another name`() {
        val repo = TestRepository(context)
        val main = repo.database
        val aux = repo.auxiliary("legacy-name-db")
        assertNotSame(main, aux)
        aux.close()
    }

    @Test
    fun `device protected storage builds against the device context`() {
        val db =
            context.buildDatabase(
                TestDatabase::class.java,
                null,
                "pw",
                "dps-db",
                useDeviceProtectedStorage = true,
            )
        assertSame(db, databases[TestDatabase::class])
    }

    @Test
    fun `device protected build moves an existing database and prefs over`() {
        val credentialFile = context.getDatabasePath("dps-move-db")
        credentialFile.parentFile?.mkdirs()
        credentialFile.writeBytes("SQLite format 3\u0000".toByteArray(Charsets.UTF_8) + ByteArray(48))
        context
            .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("k", "v")
            .commit()
        val deviceContext = context.createDeviceProtectedStorageContext()
        try {
            val db =
                context.buildDatabase(
                    TestDatabase::class.java,
                    null,
                    "pw",
                    "dps-move-db",
                    useDeviceProtectedStorage = true,
                )
            assertSame(db, databases[TestDatabase::class])
            assertTrue(
                deviceContext.getDatabasePath("dps-move-db").exists(),
                "the database should have moved to device-protected storage",
            )
        } finally {
            credentialFile.delete()
            deviceContext.getDatabasePath("dps-move-db").delete()
            context
                .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
    }

    @Test
    fun `fresh database builds cleanly without requiring AndroidKeyStore`() {
        val db = context.buildDatabase<TestDatabase>()
        assertSame(db, databases[TestDatabase::class])
    }

    @Test
    fun `uncached build through defaults`() {
        val db = context.buildDatabaseUncached(TestDatabase::class.java, null, "pw", "uncached-defaults")
        assertNull(databases[TestDatabase::class])
        db.close()
    }

    @Test
    fun `reified overload with partially omitted arguments uses the defaults mask`() {
        val a = context.buildDatabase<TestDatabase>(encryptionPassword = "pw", dbName = "mask-a-db")
        assertSame(a, databases[TestDatabase::class])
        databases.clear()
        val b = context.buildDatabase<TestDatabase>(null, "pw", "mask-b-db", false)
        assertSame(b, databases[TestDatabase::class])
        databases.clear()
        val c = context.buildDatabase<TestDatabase>(migrations = emptyList(), encryptionPassword = "pw")
        assertSame(c, databases[TestDatabase::class])
    }

    @Test
    fun `synthetic defaults method refuses direct invocation for the reified overload`() {
        val method =
            Class
                .forName("com.vayunmathur.library.room.SqlCipherKt")
                .getDeclaredMethod(
                    "buildDatabase\u0024default",
                    Context::class.java,
                    List::class.java,
                    String::class.java,
                    String::class.java,
                    Boolean::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Any::class.java,
                )
        method.isAccessible = true
        val thrown =
            kotlin.test.assertFailsWith<java.lang.reflect.InvocationTargetException> {
                method.invoke(null, context, null, "pw", "defaultmask-db", false, 1, null)
            }
        assertTrue(thrown.cause is UnsupportedOperationException)
    }

    @Test
    fun `repository can read and write rows via AndroidSQLiteDriver on Robolectric`() =
        runTest {
            val repo = TestRepository(context, name = "dao-rw-db")
            assertNotNull(repo.database.itemDao())
            repo.add("first")
            repo.add("second")
            assertEquals(listOf("first", "second"), repo.names())
        }
}
