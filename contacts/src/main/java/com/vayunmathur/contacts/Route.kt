@file:Suppress("MaxLineLength")

package com.vayunmathur.contacts

import com.vayunmathur.contacts.data.ContactPrefill
import com.vayunmathur.library.util.NavKey
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

// SCREENSHOT COVERAGE EXCEPTION: Settings: settings page reads ViewModel account/provider flows; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EditContact: editor reads ViewModel + contacts-provider state; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: InsertOrEditContact: editor reads ViewModel + contacts-provider state; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: ImportVcf: import reads SAF file URIs and provider writes; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: CropPhoto: crop needs a decoded bitmap from a content URI, which Layoutlib cannot load
// SCREENSHOT COVERAGE EXCEPTION: AddToGroupDialog: dialog reads ViewModel group/contact flows; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: EventDatePickerDialog: date picker dispatches through the nav result registry and a live back stack; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: EventDeleteConfirmDialog: dialog deletes through the ViewModel contacts provider; no stateless slice for Layoutlib
// SCREENSHOT COVERAGE EXCEPTION: AddAccountDialog: dialog creates accounts through the ViewModel account framework; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: RenameAccountDialog: dialog renames through the ViewModel account framework; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: RenameGroupDialog: dialog renames through the ViewModel contacts provider; no stateless slice
// SCREENSHOT COVERAGE EXCEPTION: DeleteAccountDialog: dialog deletes through the ViewModel account framework; no stateless slice
/** Navigation destinations for the contacts host: sibling tab routes, the rest push onto the back stack. */
sealed interface Route: NavKey {
    @Serializable
    /** Startup loading destination shown until the initial contacts load completes. */
    data object Loading : Route

    @Serializable
    /** Contacts tab destination (sibling route, the home tab). */
    object ContactsList : Route

    @Serializable
    /** Groups tab destination (sibling route), optionally expanding the group with [expandGroupId]. */
    data class GroupsList(val expandGroupId: Long? = null) : Route

    @Serializable
    /** Dialog destination adding [contactIds] to a chosen group. */
    data class AddToGroupDialog(val contactIds: List<Long>) : Route

    @Serializable
    /** Detail page destination for the contact with [contactId]. */
    data class ContactDetail(val contactId: Long) : Route

    @Serializable
    /** Editor destination for [contactId] (null creates a contact), seeded by [prefill] when present. */
    data class EditContact(
        val contactId: Long?,
        val prefill: ContactPrefill? = null
    ) : Route

    @Serializable
    /** Insert-or-edit destination seeded by [prefill], used by dialer-style intents. */
    data class InsertOrEditContact(
        val prefill: ContactPrefill? = null
    ) : Route

    @Serializable
    /** Date-picker dialog destination identified by [id], starting at [initialDate]. */
    data class EventDatePickerDialog(val id: String, val initialDate: LocalDate?): Route

    @Serializable
    /** Delete-confirmation dialog destination for [contactId], labelled with [contactName]. */
    data class EventDeleteConfirmDialog(val contactId: Long, val contactName: String?): Route

    @Serializable
    /** Settings tab destination (sibling route). */
    object Settings : Route

    @Serializable
    /** Dialog destination for creating a new contacts account. */
    object AddAccountDialog : Route

    @Serializable
    /** Dialog destination for creating a new group (FAB on [GroupsList]). */
    object AddGroupDialog : Route

    @Serializable
    /** Rename dialog destination for the group with [groupId] (current name read from the groups flow). */
    data class RenameGroupDialog(val groupId: Long) : Route

    @Serializable
    /** Confirmation dialog destination for deleting the group with [groupId]. */
    data class DeleteGroupDialog(val groupId: Long) : Route

    @Serializable
    /** Confirmation dialog destination for deleting the selected contacts with [contactIds]. */
    data class DeleteSelectedContactsDialog(val contactIds: List<Long>) : Route

    @Serializable
    /** Rename dialog destination for the local account identified by [accountName] and [accountType]. */
    data class RenameAccountDialog(val accountName: String, val accountType: String) : Route

    @Serializable
    /** Delete confirmation dialog destination for the local account identified by [accountName] and [accountType]. */
    data class DeleteAccountDialog(val accountName: String, val accountType: String) : Route

    @Serializable
    /** Photo-crop destination for the image at [uri]. */
    data class CropPhoto(val uri: String) : Route

    @Serializable
    /** vCard import destination for the files at [uris]. */
    data class ImportVcf(val uris: List<String>) : Route
}
