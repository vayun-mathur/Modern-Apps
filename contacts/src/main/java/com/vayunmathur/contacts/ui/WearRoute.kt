package com.vayunmathur.contacts.ui

/** Watch navigation destinations: detail is a route carrying the contact id, never selection state. */
sealed interface WearRoute {
    /** Watch contacts list destination. */
    data object ContactList : WearRoute

    /** Watch contact detail destination for [contactId]. */
    data class ContactDetail(val contactId: Long) : WearRoute
}
