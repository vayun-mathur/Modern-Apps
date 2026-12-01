package com.vayunmathur.library.room

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Regression: a password containing a single quote must encrypt a plaintext DB. */
@RunWith(AndroidJUnit4::class)
class QuotedPasswordDeviceTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun encryptExistingDatabaseWithQuotedPassword() {
        val name = "device-quoted-pw"
        val file = context.getDatabasePath(name)
        file.delete()
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
        File("${file.path}-journal").delete()
        file.parentFile?.mkdirs()
        val plain = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null)
        plain.execSQL("CREATE TABLE Note (body TEXT)")
        plain.execSQL("INSERT INTO Note VALUES ('hello')")
        plain.close()

        encryptExistingDatabase(context, name, "don't")

        loadSqlCipher()
        val db = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
            file.absolutePath, "don't", null,
            net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READONLY, null,
        )
        db.rawQuery("SELECT body FROM Note", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("hello", cursor.getString(0))
        }
        db.close()
        file.delete()
    }
}
