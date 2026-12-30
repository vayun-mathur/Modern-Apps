package com.vayunmathur.library.room

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.util.databases
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A database whose companion exists but does not carry migrations. */
@Database(entities = [TestItem::class], version = 1, exportSchema = false)
abstract class CompanionNoMigrationsDatabase : RoomDatabase() {
    abstract fun itemDao(): TestItemDao

    companion object {
        const val LABEL = "no-migrations"
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SqlCipherBranchesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() = FakeAndroidKeyStore.install()

    @AfterTest
    fun tearDown() {
        databases.values.forEach { runCatching { it.close() } }
        databases.clear()
    }

    @Test
    fun `default argument masks for the class overloads build and cache`() {
        val byNameOnly = context.buildDatabase(TestDatabase::class.java, dbName = "mask-class-a")
        assertSame(byNameOnly, databases[TestDatabase::class])
        databases.clear()
        val byPasswordOnly = context.buildDatabase(TestDatabase::class.java, encryptionPassword = "pw")
        assertSame(byPasswordOnly, databases[TestDatabase::class])
        databases.clear()
        val uncached = context.buildDatabaseUncached(TestDatabase::class.java, dbName = "mask-uncached")
        assertNull(databases[TestDatabase::class])
        uncached.close()
        val uncachedByPassword =
            context.buildDatabaseUncached(
                TestDatabase::class.java,
                encryptionPassword = "pw",
            )
        assertNotSame(uncached, uncachedByPassword)
        uncachedByPassword.close()
    }

    @Test
    fun `a companion that is not a migrations holder yields no migrations`() {
        assertTrue(CompanionNoMigrationsDatabase.LABEL.isNotEmpty())
        val db =
            context.buildDatabase(
                CompanionNoMigrationsDatabase::class.java,
                null,
                "pw",
                "companion-db",
            )
        assertSame(db, databases[CompanionNoMigrationsDatabase::class])
    }

    @Test
    fun `device protected build skips moves when the device side is already populated`() {
        val deviceContext = context.createDeviceProtectedStorageContext()
        val deviceFile = deviceContext.getDatabasePath("dps-settled-db")
        deviceFile.parentFile?.mkdirs()
        deviceFile.writeBytes("SQLite format 3\u0000".toByteArray(Charsets.UTF_8) + ByteArray(48))
        deviceContext
            .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("dk", "dv")
            .commit()
        context
            .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("ck", "cv")
            .commit()
        try {
            val db =
                context.buildDatabase(
                    TestDatabase::class.java,
                    null,
                    "pw",
                    "dps-settled-db",
                    useDeviceProtectedStorage = true,
                )
            assertSame(db, databases[TestDatabase::class])
            assertTrue(deviceFile.exists())
        } finally {
            deviceFile.delete()
            deviceContext
                .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            context
                .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
        }
    }

    @Test
    fun `device protected build with nothing to move still builds`() {
        val db =
            context.buildDatabase(
                PlainDatabase::class.java,
                null,
                "pw",
                "dps-empty-db",
                useDeviceProtectedStorage = true,
            )
        assertSame(db, databases[PlainDatabase::class])
    }

    @Test
    fun `export with a parentless output file writes the plaintext sqlite bytes`() {
        val dbFile = context.getDatabasePath("export-parentless-db")
        dbFile.parentFile?.mkdirs()
        val sqlite =
            android.database.sqlite.SQLiteDatabase
                .openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE t (x INTEGER)")
        sqlite.execSQL("INSERT INTO t VALUES (42)")
        sqlite.close()

        val output = File("export-parentless-out.db")
        if (output.exists()) output.delete()
        try {
            SqlCipherDbCodec.exportDatabase(context, "export-parentless-db", "", output)
            assertTrue(output.exists(), "export should write parentless output")
            assertTrue(SqlCipherV4Decryptor.isPlaintextSqlite(output))
        } finally {
            dbFile.delete()
            output.delete()
        }
    }

    @Test
    fun `reified overload with every default builds cleanly`() {
        val db = context.buildDatabase<TestDatabase>()
        assertSame(db, databases[TestDatabase::class])
        databases.clear()
        val named =
            context.buildDatabase<TestDatabase>(
                dbName = "reified-dps-db",
                encryptionPassword = "pw",
                useDeviceProtectedStorage = true,
            )
        assertSame(named, databases[TestDatabase::class])
    }

    @Test
    fun `the reified inline stub refuses direct reflective invocation`() {
        val stub =
            Class
                .forName("com.vayunmathur.library.room.SqlCipherKt")
                .methods
                .firstOrNull { it.name == "buildDatabase" && it.parameterCount == 5 }
                ?: return
        stub.isAccessible = true
        val thrown =
            kotlin.test.assertFailsWith<java.lang.reflect.InvocationTargetException> {
                stub.invoke(null, context, null, "pw", "stub-db", false)
            }
        assertTrue(thrown.cause is UnsupportedOperationException)
    }
}
