package com.vayunmathur.email.data

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The supported EmailDatabase migration chain (DB v17 floor) and the pre-floor fresh start. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class EmailMigrationsW5Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * A minimal v17-shaped database: the tables/columns the v17-onward
     * migrations alter or index, with one account and one message whose
     * data must survive the floor-to-current upgrade.
     */
    private fun openV17(): SQLiteConnection {
        val conn = AndroidSQLiteDriver().open(":memory:")
        conn.execSQL("CREATE TABLE EmailFolder (accountEmail TEXT NOT NULL, fullName TEXT NOT NULL, name TEXT NOT NULL, parentFullName TEXT, holdsMessages INTEGER NOT NULL DEFAULT 1, delimiter TEXT NOT NULL DEFAULT '/', PRIMARY KEY(accountEmail, fullName))")
        conn.execSQL("CREATE TABLE EmailMessage (accountEmail TEXT NOT NULL, folderName TEXT NOT NULL, id INTEGER NOT NULL, serverId TEXT, threadId TEXT, subject TEXT NOT NULL, `from` TEXT NOT NULL, `to` TEXT, cc TEXT, `references` TEXT, date TEXT NOT NULL, dateMillis INTEGER NOT NULL DEFAULT 0, snoozedUntil INTEGER NOT NULL DEFAULT 0, listUnsubscribe TEXT, listUnsubscribePost TEXT, body TEXT, isHtml INTEGER NOT NULL DEFAULT 0, isRead INTEGER NOT NULL DEFAULT 0, hasAttachments INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(accountEmail, folderName, id))")
        conn.execSQL("CREATE TABLE EmailAccount (email TEXT NOT NULL PRIMARY KEY, accessToken TEXT NOT NULL DEFAULT '', refreshToken TEXT, expiresAt INTEGER NOT NULL DEFAULT 0, provider TEXT NOT NULL DEFAULT 'gmail', imapHost TEXT NOT NULL DEFAULT 'imap.gmail.com', imapPort INTEGER NOT NULL DEFAULT 993, imapUseSsl INTEGER NOT NULL DEFAULT 1, smtpHost TEXT NOT NULL DEFAULT 'smtp.gmail.com', smtpPort INTEGER NOT NULL DEFAULT 465, smtpUseSsl INTEGER NOT NULL DEFAULT 1, authType TEXT NOT NULL DEFAULT 'oauth2', passwordEncrypted BLOB, passwordIv BLOB, username TEXT NOT NULL DEFAULT '', signature TEXT NOT NULL DEFAULT '')")
        conn.execSQL("CREATE TABLE Attachment (accountEmail TEXT NOT NULL, folderName TEXT NOT NULL, messageId INTEGER NOT NULL, partId TEXT NOT NULL DEFAULT '', fileName TEXT NOT NULL DEFAULT '', mimeType TEXT NOT NULL DEFAULT '', size INTEGER NOT NULL DEFAULT 0, localUri TEXT, PRIMARY KEY(accountEmail, messageId, partId))")
        conn.execSQL("CREATE TABLE OutboxEntry (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, accountEmail TEXT NOT NULL, `to` TEXT NOT NULL, cc TEXT, bcc TEXT, subject TEXT NOT NULL, body TEXT NOT NULL, attachmentLocalPaths TEXT NOT NULL DEFAULT '[]', inReplyTo TEXT, `references` TEXT, createdAt INTEGER NOT NULL DEFAULT 0, lastError TEXT, attemptCount INTEGER NOT NULL DEFAULT 0, lastAttemptAt INTEGER NOT NULL DEFAULT 0, scheduledAt INTEGER NOT NULL DEFAULT 0, isHtml INTEGER NOT NULL DEFAULT 0)")
        conn.execSQL("CREATE TABLE DraftEntry (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, accountEmail TEXT NOT NULL, `to` TEXT NOT NULL, cc TEXT NOT NULL, bcc TEXT NOT NULL, subject TEXT NOT NULL, body TEXT NOT NULL, updatedAt INTEGER NOT NULL DEFAULT 0)")
        conn.execSQL("CREATE TABLE BlockedSender (address TEXT NOT NULL PRIMARY KEY)")
        conn.execSQL("CREATE TABLE DeletedUid (accountEmail TEXT NOT NULL, folderName TEXT NOT NULL, uid INTEGER NOT NULL, PRIMARY KEY(accountEmail, folderName, uid))")
        conn.execSQL("INSERT INTO EmailAccount (email, username) VALUES ('me@x.com', 'me@x.com')")
        conn.execSQL("INSERT INTO EmailFolder (accountEmail, fullName, name) VALUES ('me@x.com', 'INBOX', 'Inbox')")
        conn.execSQL("INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date, body) VALUES ('me@x.com', 'INBOX', 7, 'Quarterly report', 'boss@work.com', '2026-01-01', 'numbers')")
        return conn
    }

    private fun columns(conn: SQLiteConnection, table: String): Set<String> {
        val out = mutableSetOf<String>()
        conn.prepare("PRAGMA table_info(`$table`)").use {
            while (it.step()) out += it.getText(1)
        }
        return out
    }

    private fun tableExists(conn: SQLiteConnection, table: String): Boolean =
        conn.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name=?").use {
            it.bindText(1, table)
            it.step()
        }

    private fun strings(conn: SQLiteConnection, sql: String): List<String> =
        conn.prepare(sql).use { stmt ->
            val out = mutableListOf<String>()
            while (stmt.step()) out += stmt.getText(0)
            out
        }

    private fun migrate(conn: SQLiteConnection, from: Int, until: Int = Int.MAX_VALUE) = runBlocking {
        EmailDatabase.migrations
            .filter { it.startVersion >= from && it.startVersion < until }
            .sortedBy { it.startVersion }
            .forEach { it.migrate(conn) }
    }

    @Test
    fun migrationChainIsCompleteAndOrdered() {
        assertEquals(
            (17..23).map { it to it + 1 },
            EmailDatabase.migrations.map { it.startVersion to it.endVersion }.sortedBy { it.first },
        )
        assertEquals((1..16).toSet(), EmailDatabase.destructiveMigrationFrom)
    }

    @Test
    fun v17DatabaseUpgradesAllTheWayToV24ShapeWithDataIntact() {
        val conn = openV17()
        migrate(conn, 17)
        assertTrue(tableExists(conn, "OutboxEntry"))
        assertTrue(tableExists(conn, "DraftEntry"))
        assertTrue(tableExists(conn, "BlockedSender"))
        assertTrue(tableExists(conn, "DeletedUid"))
        assertTrue(tableExists(conn, "EmailMessageFts"))
        assertTrue(tableExists(conn, "Attachment"))
        assertTrue(
            columns(conn, "EmailMessage").containsAll(
                setOf("serverId", "dateMillis", "snoozedUntil", "listUnsubscribe", "listUnsubscribePost", "peekContent")
            ),
            columns(conn, "EmailMessage").toString(),
        )
        assertTrue(
            columns(conn, "EmailAccount").containsAll(setOf("provider", "username", "allowInsecureCertificates")),
            columns(conn, "EmailAccount").toString(),
        )
        assertTrue(columns(conn, "OutboxEntry").containsAll(setOf("inlineImageJson", "messageId")), columns(conn, "OutboxEntry").toString())
        assertTrue(columns(conn, "DraftEntry").contains("inlineImageJson"))
        assertEquals(listOf("Quarterly report"), strings(conn, "SELECT subject FROM EmailMessage"))
        assertEquals(listOf("me@x.com"), strings(conn, "SELECT username FROM EmailAccount"))
        conn.close()
    }

    @Test
    fun migration21To22CreatesFtsIndexOverExistingMessages() {
        val conn = openV17()
        migrate(conn, 17, until = 21)
        conn.execSQL("DELETE FROM EmailMessage")
        conn.execSQL(
            "INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date, body) " +
                "VALUES ('me@x.com', 'INBOX', 1, 'Quarterly report', 'boss@work.com', '2026-01-01', 'numbers inside')",
        )
        conn.execSQL(
            "INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date, body) " +
                "VALUES ('me@x.com', 'INBOX', 2, 'Hello', 'friend@x.com', '2026-01-02', 'dinner plans')",
        )
        migrate(conn, 21)
        assertTrue(tableExists(conn, "EmailMessageFts"))
        assertEquals(
            listOf("1"),
            strings(conn, "SELECT docid FROM EmailMessageFts WHERE EmailMessageFts MATCH '\"quarter*\"'"),
        )
        assertEquals(
            listOf("2"),
            strings(conn, "SELECT docid FROM EmailMessageFts WHERE EmailMessageFts MATCH '\"dinner*\"'"),
        )
        conn.close()
    }

    @Test
    fun migration18To19CanonicalizesInboxCasing() {
        val conn = openV17()
        migrate(conn, 17, until = 18)
        conn.execSQL("INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date) VALUES ('me@x.com', 'Inbox', 1, 's', 'a@b.c', 'd')")
        conn.execSQL("INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date) VALUES ('me@x.com', 'inbox/Receipts', 2, 's', 'a@b.c', 'd')")
        conn.execSQL("INSERT INTO EmailMessage (accountEmail, folderName, id, subject, `from`, date) VALUES ('me@x.com', 'Sent', 3, 's', 'a@b.c', 'd')")
        conn.execSQL("INSERT INTO EmailFolder (accountEmail, fullName, name) VALUES ('me@x.com', 'Inbox', 'Inbox')")
        conn.execSQL("INSERT INTO EmailFolder (accountEmail, fullName, name, parentFullName) VALUES ('me@x.com', 'Inbox.Receipts', 'Receipts', 'Inbox')")
        conn.execSQL("INSERT INTO Attachment (accountEmail, folderName, messageId) VALUES ('me@x.com', 'INBOX', 1)")
        conn.execSQL("INSERT INTO DeletedUid (accountEmail, folderName, uid) VALUES ('me@x.com', 'inbox', 9)")

        migrate(conn, 18)
        assertEquals(
            listOf("INBOX", "INBOX/Receipts", "Sent"),
            strings(conn, "SELECT folderName FROM EmailMessage WHERE id IN (1, 2, 3) ORDER BY id"),
        )
        assertEquals(
            listOf("INBOX", "INBOX.Receipts"),
            strings(conn, "SELECT fullName FROM EmailFolder WHERE fullName LIKE 'Inbox%' OR fullName LIKE 'INBOX%' ORDER BY fullName"),
        )
        assertEquals(listOf("INBOX"), strings(conn, "SELECT parentFullName FROM EmailFolder WHERE parentFullName IS NOT NULL"))
        assertEquals(listOf("INBOX"), strings(conn, "SELECT folderName FROM DeletedUid"))
        conn.close()
    }

    @Test
    fun preFloorDatabaseOpensDestructivelyWithoutCrashing() = runBlocking {
        val file = File(context.cacheDir, "email-prefloor-test.db")
        file.delete(); File(file.path + "-wal").delete(); File(file.path + "-shm").delete()
        AndroidSQLiteDriver().open(file.absolutePath).use { conn ->
            conn.execSQL("CREATE TABLE EmailMessage (id INTEGER PRIMARY KEY, subject TEXT)")
            conn.execSQL("INSERT INTO EmailMessage (id, subject) VALUES (1, 'old mail')")
            conn.execSQL("PRAGMA user_version = 16")
        }
        val db = Room.databaseBuilder(context, EmailDatabase::class.java, file.absolutePath)
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(*EmailDatabase.migrations.toTypedArray())
            .fallbackToDestructiveMigrationFrom(true, *EmailDatabase.destructiveMigrationFrom.toIntArray())
            .allowMainThreadQueries()
            .build()
        try {
            // Opening succeeds and the pre-floor rows are gone (fresh database).
            assertEquals(emptyList(), db.accountDao().getAccounts())
        } finally {
            db.close()
            file.delete()
        }
    }
}
