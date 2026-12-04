package com.vayunmathur.contacts.ui

/** Watch navigation destinations: detail is a route carrying the contact id, never selection state. */
sealed interface WearRoute {
    data object ContactList : WearRoute

    data class ContactDetail(val contactId: Long) : WearRoute
}
