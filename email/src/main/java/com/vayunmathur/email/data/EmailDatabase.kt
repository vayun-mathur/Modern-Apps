package com.vayunmathur.email.data

import android.content.Context
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import com.vayunmathur.library.util.DatabaseMigrations
import com.vayunmathur.email.data.EmailFolder
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.OutboxEntry
import com.vayunmathur.email.data.DraftEntry
import com.vayunmathur.email.data.BlockedSender
import com.vayunmathur.email.data.DeletedUid
import com.vayunmathur.email.data.Attachment

@Database(
    entities = [
        EmailFolder::class,
        EmailMessage::class,
        EmailAccount::class,
        Attachment::class,
        OutboxEntry::class,
        DraftEntry::class,
        BlockedSender::class,
        DeletedUid::class,
        EmailMessageFts::class,
    ],
    version = 24,
    exportSchema = true,
)
/** Room database holding email folders, messages, accounts and outbox state. */
abstract class EmailDatabase : RoomDatabase() {
    abstract fun accountDao(): EmailAccountDao
    abstract fun messageDao(): EmailMessageDao
    abstract fun queryDao(): EmailQueryDao
    abstract fun outboxDao(): EmailOutboxDao

    /** Provides the singleton EmailDatabase instance and its migrations. */
    companion object : DatabaseMigrations {
        @Volatile
        private var instance: EmailDatabase? = null

        private val MIGRATION_17_18 = Migration(17, 18) {
            it.execSQL("ALTER TABLE OutboxEntry ADD COLUMN inlineImageJson TEXT NOT NULL DEFAULT '[]'")
            it.execSQL("ALTER TABLE DraftEntry ADD COLUMN inlineImageJson TEXT NOT NULL DEFAULT '[]'")
        }

        /**
         * Office 365 / Exchange IMAP reports the inbox as "Inbox", while Gmail and
         * friends report "INBOX". RFC 3501 defines the name case-insensitively, but
         * SQLite TEXT comparison is not, so Outlook rows persisted as "Inbox" never
         * matched the `folderName = 'INBOX'` predicate behind the unified inbox.
         * Fold those legacy rows onto the canonical name. `OR REPLACE` collapses the
         * duplicates created when the IDLE push path (which hardcoded "INBOX") and
         * the sync worker (which used the server's casing) both stored the same UID.
         */
        private val MIGRATION_18_19 = Migration(18, 19) {
            // Matches a mixed-case spelling of the inbox itself ("Inbox", "inbox", ...).
            fun isInbox(column: String) = "$column <> 'INBOX' AND $column = 'INBOX' COLLATE NOCASE"

            // Matches a child of a mixed-case inbox, e.g. "Inbox/Receipts" or "Inbox.Receipts".
            fun isUnderInbox(column: String) =
                "length($column) > 5 AND substr($column, 1, 5) = 'INBOX' COLLATE NOCASE " +
                    "AND substr($column, 1, 5) <> 'INBOX' AND substr($column, 6, 1) IN ('/', '.')"

            // Rewrites just the leading "Inbox" segment, preserving the rest of the path.
            fun canonical(column: String) = "'INBOX' || substr($column, 6)"

            for ((table, column) in listOf(
                "EmailMessage" to "folderName",
                "DeletedUid" to "folderName",
                "Attachment" to "folderName",
                "EmailFolder" to "fullName",
            )) {
                it.execSQL("UPDATE OR REPLACE $table SET $column = 'INBOX' WHERE ${isInbox(column)}")
                it.execSQL("UPDATE OR REPLACE $table SET $column = ${canonical(column)} WHERE ${isUnderInbox(column)}")
            }
            it.execSQL("UPDATE EmailFolder SET parentFullName = 'INBOX' WHERE ${isInbox("parentFullName")}")
            it.execSQL(
                "UPDATE EmailFolder SET parentFullName = " +
                    "${canonical("parentFullName")} WHERE ${isUnderInbox("parentFullName")}",
            )
        }

        /**
         * Adds the stored `peekContent` snippet column (see [EmailMessage.peekContent]).
         * Purely additive: existing rows get `''` and are backfilled from their body on
         * app start ([PeekContentBackfill]); the matching `@ColumnInfo(defaultValue = "")`
         * on the entity keeps the generated schema in sync so Room's post-migration
         * validation passes. No existing data is read or modified.
         */
        private val MIGRATION_19_20 = Migration(19, 20) {
            it.execSQL("ALTER TABLE EmailMessage ADD COLUMN peekContent TEXT NOT NULL DEFAULT ''")
        }

        /** Per-account TLS opt-in; existing accounts stay strict (0). */
        private val MIGRATION_20_21 = Migration(20, 21) {
            it.execSQL("ALTER TABLE EmailAccount ADD COLUMN allowInsecureCertificates INTEGER NOT NULL DEFAULT 0")
        }

        /**
         * Restores full-text search: an FTS4 virtual table over subject,
         * sender and body, backed by [EmailMessage] as its content table
         * (unicode61, diacritics removed). Room generates and maintains the
         * `room_fts_content_sync_*` triggers itself (fresh installs get them
         * from the generated open delegate; migrated installs get them from
         * its post-migrate step), so this migration only creates the index
         * and rebuilds it from the messages already on disk. The SQL mirrors
         * the generated schema exactly so post-migration validation passes.
         */
        private val MIGRATION_21_22 = Migration(21, 22) {
            it.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS `EmailMessageFts` USING FTS4(" +
                    "`subject` TEXT NOT NULL, `from` TEXT NOT NULL, `body` TEXT, " +
                    "tokenize=unicode61 `remove_diacritics=1`, content=`EmailMessage`)",
            )
            it.execSQL("INSERT INTO `EmailMessageFts`(`EmailMessageFts`) VALUES('rebuild')")
        }

        /** v22 → v23: indices for folder/unified/thread reads ordered by dateMillis. */
        private val MIGRATION_22_23 = Migration(22, 23) {
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_EmailMessage_folderName_dateMillis` " +
                    "ON `EmailMessage` (`folderName`, `dateMillis`)",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_EmailMessage_accountEmail_folderName_dateMillis` " +
                    "ON `EmailMessage` (`accountEmail`, `folderName`, `dateMillis`)",
            )
            it.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_EmailMessage_threadId` ON `EmailMessage` (`threadId`)",
            )
        }

        /**
         * v23 → v24: stable Message-ID for outbox entries. Minted once at
         * enqueue time and reused on every retry, so an SMTP timeout after
         * DATA cannot deliver a duplicate under a regenerated ID. Existing
         * rows stay null; the worker mints and persists one on first retry.
         */
        private val MIGRATION_23_24 = Migration(23, 24) {
            it.execSQL("ALTER TABLE OutboxEntry ADD COLUMN messageId TEXT")
        }

        /** Database versions before the supported floor (DB v17): opening one starts fresh. */
        override val destructiveMigrationFrom: Set<Int> = (1..16).toSet()

        /** Every supported migration (DB v17 onward), registered via [DatabaseMigrations]. */
        override val migrations: List<Migration> = listOf(
            MIGRATION_17_18,
            MIGRATION_18_19,
            MIGRATION_19_20,
            MIGRATION_20_21,
            MIGRATION_21_22,
            MIGRATION_22_23,
            MIGRATION_23_24,
        )

        fun getInstance(context: Context): EmailDatabase =
            EmailRepository.get(context).getDatabase()
    }
}
