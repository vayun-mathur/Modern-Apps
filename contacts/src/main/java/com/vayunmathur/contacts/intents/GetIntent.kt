package com.vayunmathur.contacts.intents

import android.provider.ContactsContract
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.serialization.InternalSerializationApi
import kotlinx.serialization.serializer

@OptIn(InternalSerializationApi::class)
/** Assistant intent returning every contact's name and phone number from the provider. */
class GetIntent: AssistantIntent<Unit, List<ContactData>>(serializer<Unit>(), serializer<List<ContactData>>()) {

    private companion object {
        /** Binder guard: sorted provider query, hard cap (host steers to search_contacts). */
        const val MAX_RESULTS = 200
    }

    override suspend fun performCalculation(input: Unit): List<ContactData> {
        val contacts = mutableListOf<ContactData>()
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (contacts.size < MAX_RESULTS && cursor.moveToNext()) {
                    contacts.add(ContactData(
                        name = cursor.getString(nameIdx) ?: "",
                        phoneNumber = cursor.getString(numberIdx) ?: ""
                    ))
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: android.database.SQLException) {
            return emptyList()
        } catch (_: IllegalArgumentException) {
            return emptyList()
        }
        return contacts
    }
}
