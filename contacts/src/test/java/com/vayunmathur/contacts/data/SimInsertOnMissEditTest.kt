package com.vayunmathur.contacts.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.persistSimContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Issue #936 against a fake ICC provider modelling the Android 16 modem
 * phonebook behaviour the legacy cache did not have: update-by-search that
 * misses *inserts* the new record and still reports success, so the app
 * cannot tell "replaced" from "inserted alongside the old row" by the
 * update result. The modelled miss is a stored ANR the provider compares
 * but does not expose: its ADN cursor has no `anrs` column, so the app
 * reads the row without the ANR and its old record can never match.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SimInsertOnMissEditTest {

    data class Row(
        val name: String,
        val number: String,
        val emails: List<String> = emptyList(),
        val anrs: List<String> = emptyList(),
    )

    class InsertOnMissIccProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?,
        ): Cursor {
            // No "anrs" column: this provider never exposes ANRs to queries.
            val cursor = MatrixCursor(arrayOf("name", "number", "emails", "_id"))
            rows.forEachIndexed { index, row ->
                cursor.addRow(
                    arrayOf<Any?>(
                        row.name,
                        row.number,
                        row.emails.takeIf { it.isNotEmpty() }
                            ?.joinToString("") { "$it," },
                        index.toLong(),
                    )
                )
            }
            return cursor
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            rows += values.toRow(newKeys = false)
            return "content://icc/adn/0".toUri()
        }

        override fun update(
            uri: Uri, values: ContentValues?, selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val index = rows.indexOf(values.toRow(newKeys = false))
            if (index == -1) {
                // Android 16 phonebook cache: an unmatched update inserts.
                rows += values.toRow(newKeys = true)
            } else {
                rows[index] = values.toRow(newKeys = true)
            }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            var name: String? = null
            var number: String? = null
            var emails: List<String>? = null
            selection.orEmpty().split(" AND ").forEach { param ->
                val pair = param.split("=", limit = 2)
                if (pair.size != 2) return@forEach
                val value = pair[1].trim().removeSurrounding("'")
                when (pair[0].trim()) {
                    "tag", "name" -> name = value
                    "number" -> number = value
                    "emails" -> emails = split(value, ',')
                }
            }
            val index = rows.indexOfFirst { row ->
                (name == null || row.name == name) &&
                    (number == null || row.number == number) &&
                    (emails == null || row.emails == emails)
            }
            if (index == -1) return 0
            rows.removeAt(index)
            return 1
        }

        override fun getType(uri: Uri): String? = null

        companion object {
            val rows = mutableListOf<Row>()

            fun split(raw: String?, separator: Char): List<String> =
                raw?.split(separator)?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

            fun reset(seed: List<Row>) {
                rows.clear()
                rows += seed
            }
        }
    }

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        ShadowContentResolver.registerProviderInternal("icc", InsertOnMissIccProvider())
        InsertOnMissIccProvider.reset(
            listOf(Row("Aisha Rahman", "+14155550102", listOf("aisha@x.com"), listOf("+999")))
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun editingASimContactWhoseOldRecordMissesLeavesOnlyTheEditedRow() {
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        val projected = SimContactsDataSource.simContactsAsContacts(ctx).single()
        val edited = projected.copy(
            details = projected.details.copy(
                names = listOf(Name(0, "", "Aisha", "", "Khan", "")),
                phoneNumbers = listOf(PhoneNumber(0, "+222", CDKPhone.TYPE_MOBILE)),
                emails = listOf(Email(0, "khan@x.com", CDKEmail.TYPE_HOME)),
            )
        )
        assertTrue(runBlocking { vm.persistSimContact(edited) })
        // The provider inserted the edit alongside the old row; the save
        // must have removed the old row instead of duplicating the contact.
        assertEquals(
            listOf(Row("Aisha Khan", "+222", listOf("khan@x.com"))),
            InsertOnMissIccProvider.rows.toList(),
        )
        assertEquals(1, SimContactsDataSource.listSimContacts(ctx).size)
    }

    @Test
    fun editingASimContactTheProviderMatchesStillReplacesIt() {
        InsertOnMissIccProvider.reset(listOf(Row("Bob", "+111")))
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        val projected = SimContactsDataSource.simContactsAsContacts(ctx).single()
        val edited = projected.copy(
            details = projected.details.copy(
                phoneNumbers = listOf(PhoneNumber(0, "+222", CDKPhone.TYPE_MOBILE)),
            )
        )
        assertTrue(runBlocking { vm.persistSimContact(edited) })
        assertEquals(
            listOf(Row("Bob", "+222")),
            InsertOnMissIccProvider.rows.toList(),
        )
    }

    @Test
    fun editingOneOfIdenticalSimContactsKeepsOtherDuplicatesIntact() {
        // Issue #1000 (reopen of #968): editing one of multiple identical SIM
        // entries must only edit that single row and leave duplicates untouched.
        InsertOnMissIccProvider.reset(
            listOf(
                Row("Dup", "+111", listOf("dup@x.com")),
                Row("Dup", "+111", listOf("dup@x.com")),
                Row("Dup", "+111", listOf("dup@x.com")),
            )
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        val projected = SimContactsDataSource.simContactsAsContacts(ctx)
        assertEquals(3, projected.size)
        val edited = projected[0].copy(
            details = projected[0].details.copy(
                names = listOf(Name(0, "", "Dup Edited", "", "", "")),
                phoneNumbers = listOf(PhoneNumber(0, "+999", CDKPhone.TYPE_MOBILE)),
                emails = listOf(Email(0, "dup@x.com", CDKEmail.TYPE_HOME)),
            )
        )
        assertTrue(runBlocking { vm.persistSimContact(edited) })
        assertEquals(
            listOf(
                Row("Dup Edited", "+999", listOf("dup@x.com")),
                Row("Dup", "+111", listOf("dup@x.com")),
                Row("Dup", "+111", listOf("dup@x.com")),
            ),
            InsertOnMissIccProvider.rows.toList(),
        )
    }

    @Test
    fun editingOneOfIdenticalSimContactsWithInsertOnMissRemovesOnlyOneOldCopy() {
        // Combines #936 (provider inserts alongside on hidden-ANR miss) with
        // #1000 (multiple identical rows): only the single un-replaced copy is
        // removed, leaving the edited row plus the untouched duplicate.
        InsertOnMissIccProvider.reset(
            listOf(
                Row("Dup", "+111", listOf("dup@x.com"), anrs = listOf("+555")),
                Row("Dup", "+111", listOf("dup@x.com"), anrs = listOf("+555")),
            )
        )
        val vm = ContactViewModel(app)
        runBlocking { vm.syncFromSystem() }
        val projected = SimContactsDataSource.simContactsAsContacts(ctx)
        assertEquals(2, projected.size)
        val edited = projected[0].copy(
            details = projected[0].details.copy(
                names = listOf(Name(0, "", "Dup Edited", "", "", "")),
                phoneNumbers = listOf(PhoneNumber(0, "+999", CDKPhone.TYPE_MOBILE)),
                emails = listOf(Email(0, "dup@x.com", CDKEmail.TYPE_HOME)),
            )
        )
        assertTrue(runBlocking { vm.persistSimContact(edited) })
        assertEquals(
            listOf(
                Row("Dup", "+111", listOf("dup@x.com"), anrs = listOf("+555")),
                Row("Dup Edited", "+999", listOf("dup@x.com")),
            ),
            InsertOnMissIccProvider.rows.toList(),
        )
    }
}

private fun ContentValues?.toRow(newKeys: Boolean): SimInsertOnMissEditTest.Row {
    fun key(new: String, old: String) = if (newKeys) new else old
    return SimInsertOnMissEditTest.Row(
        name = this?.getAsString(key("newTag", "tag")).orEmpty(),
        number = this?.getAsString(key("newNumber", "number")).orEmpty(),
        emails = SimInsertOnMissEditTest.InsertOnMissIccProvider.split(
            this?.getAsString(key("newEmails", "emails")), ','
        ),
        anrs = SimInsertOnMissEditTest.InsertOnMissIccProvider.split(
            this?.getAsString(key("newAnrs", "anrs")), ':'
        ),
    )
}
