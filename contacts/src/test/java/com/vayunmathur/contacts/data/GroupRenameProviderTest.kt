package com.vayunmathur.contacts.data

import android.app.Application
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.contacts.platform.ContactViewModel
import com.vayunmathur.contacts.platform.renameGroup
import com.vayunmathur.contacts.platform.renameGroupInProvider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/** Rename against the fake contacts provider: the TITLE update persists and memberships survive. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GroupRenameProviderTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        ShadowContentResolver.registerProviderInternal(
            ContactsContract.AUTHORITY, FakeProviderPass2Test.FakeContactsProvider(),
        )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun groupTitles(): Map<Long, String?> {
        val titles = mutableMapOf<Long, String?>()
        app.contentResolver.query(
            ContactsContract.Groups.CONTENT_URI,
            arrayOf(ContactsContract.Groups._ID, ContactsContract.Groups.TITLE),
            null, null, null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups._ID)
            val titleIdx = cursor.getColumnIndexOrThrow(ContactsContract.Groups.TITLE)
            while (cursor.moveToNext()) titles[cursor.getLong(idIdx)] = cursor.getString(titleIdx)
        }
        return titles
    }

    @Test
    fun providerRenamePersistsTrimmedTitleAndKeepsMembership() {
        assertTrue(renameGroupInProvider(app.contentResolver, 11L, "Relatives"))
        assertEquals("Relatives", groupTitles()[11L])
        // Aisha's membership row still references group 11, now under its new name.
        val aisha = Contact.getAllContacts(app).first { it.id == 7L }
        assertEquals(listOf(11L), aisha.details.groups.map { it.groupId })
    }

    @Test
    fun providerRenameOfUnknownGroupReportsFailure() {
        assertFalse(renameGroupInProvider(app.contentResolver, 999L, "Nope"))
    }

    @Test
    fun viewModelRenameTrimsAndPersists() = runBlocking {
        val vm = ContactViewModel(app)
        vm.syncFromSystem()
        var result: Boolean? = null
        vm.renameGroup(11L, "  Relatives  ") { result = it }
        // Deadline polling for the IO write, not a timing fixture.
        var waited = 0L
        while (groupTitles()[11L] != "Relatives" && waited < 10_000L) {
            delay(50)
            waited += 50
        }
        assertEquals("Relatives", groupTitles()[11L])
        assertEquals(true, result)
    }

    @Test
    fun viewModelRenameRejectsBlankWithoutWrite() {
        val vm = ContactViewModel(app)
        var result: Boolean? = null
        vm.renameGroup(11L, "   ") { result = it }
        assertEquals(false, result)
        assertEquals("Family", groupTitles()[11L])
    }
}
