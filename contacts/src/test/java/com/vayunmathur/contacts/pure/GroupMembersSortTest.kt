package com.vayunmathur.contacts.pure

import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.ContactGroup
import com.vayunmathur.contacts.data.GroupMembership
import com.vayunmathur.contacts.data.Name
import com.vayunmathur.contacts.domain.ContactSorting
import com.vayunmathur.contacts.domain.ContactSorting.sortedByMode
import com.vayunmathur.contacts.ui.buildGroupsWithContacts
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins that group members are ordered exactly like the main contacts list:
 * the production grouping in [buildGroupsWithContacts] must go through
 * [ContactSorting.sortedByMode] in the current sort mode (locale collation,
 * not code-point order), for fabricated contacts with group memberships.
 * No provider, database or device is touched.
 */
class GroupMembersSortTest {
    private fun contact(id: Long, first: String, last: String, vararg groupIds: Long): Contact =
        Contact(
            id, null, null, false,
            ContactDetails.empty().copy(
                names = listOf(Name(0, "", first, "", last, "")),
                groups = groupIds.map { GroupMembership(0, it) },
            ),
        )

    private fun membersOfFirstNameMode(contacts: List<Contact>): List<String> =
        buildGroupsWithContacts(
            listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.FirstName,
        ).single().contacts.map { it.name.value }

    @Test
    fun groupMembersSortByFirstNameWithLocaleCollation() {
        // Deliberately unsorted input, as the provider-backed flow can deliver it.
        val contacts = listOf(
            contact(1, "Zebra", "Zoo", 1),
            contact(2, "Victor", "Hugo", 1),
            contact(3, "Véronique", "Alix", 1),
            contact(4, "Émile", "Zola", 1),
            contact(5, "Emma", "Stone", 1),
            contact(6, "Alice", "Adams", 1),
        )
        // Code-point order would put Émile after Zebra; locale collation puts
        // Émile under E (before Emma) and Véronique (Ve) before Victor (Vi).
        assertEquals(
            listOf("Alice Adams", "Émile Zola", "Emma Stone", "Véronique Alix", "Victor Hugo", "Zebra Zoo"),
            membersOfFirstNameMode(contacts),
        )
        assertEquals(
            contacts.sortedByMode(ContactSorting.ContactSortMode.FirstName),
            buildGroupsWithContacts(
                listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.FirstName,
            ).single().contacts,
        )
    }

    @Test
    fun groupMembersSortByLastNameWhenModeIsLastName() {
        val contacts = listOf(
            contact(1, "John", "Doe", 1),
            contact(2, "Victor", "Hugo", 1),
            contact(3, "Amy", "Adams", 1),
            contact(4, "Véronique", "Alix", 1),
            contact(5, "Zoe", "Éclair", 1),
            contact(6, "Anna", "Ellis", 1),
        )
        val sorted = buildGroupsWithContacts(
            listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.LastName,
        ).single().contacts
        // Last-name mode sorts on "Last First": Adams < Alix < Doe < Éclair
        // (Ec, accented E collates as E) < Ellis (El) < Hugo.
        assertEquals(
            listOf("Amy Adams", "Véronique Alix", "John Doe", "Zoe Éclair", "Anna Ellis", "Victor Hugo"),
            sorted.map { it.name.value },
        )
        assertEquals(contacts.sortedByMode(ContactSorting.ContactSortMode.LastName), sorted)
    }

    @Test
    fun lastNameModeReordersComparedToFirstNameMode() {
        val contacts = listOf(
            contact(1, "John", "Doe", 1),
            contact(2, "Amy", "Adams", 1),
        )
        assertEquals(
            listOf("Amy Adams", "John Doe"),
            buildGroupsWithContacts(
                listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.FirstName,
            ).single().contacts.map { it.name.value },
        )
        assertEquals(
            listOf("Amy Adams", "John Doe"),
            buildGroupsWithContacts(
                listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.LastName,
            ).single().contacts.map { it.name.value },
        )
        // A pair where the two modes genuinely disagree.
        val disagreeing = listOf(
            contact(3, "Zoe", "Adams", 1),
            contact(4, "Amy", "Zola", 1),
        )
        assertEquals(
            listOf("Amy Zola", "Zoe Adams"),
            buildGroupsWithContacts(
                listOf(ContactGroup(1, "Friends")), disagreeing, ContactSorting.ContactSortMode.FirstName,
            ).single().contacts.map { it.name.value },
        )
        assertEquals(
            listOf("Zoe Adams", "Amy Zola"),
            buildGroupsWithContacts(
                listOf(ContactGroup(1, "Friends")), disagreeing, ContactSorting.ContactSortMode.LastName,
            ).single().contacts.map { it.name.value },
        )
    }

    @Test
    fun onlyMembersAreIncludedAndEachGroupSortsIndependently() {
        val groups = listOf(ContactGroup(1, "Friends"), ContactGroup(2, "Family"), ContactGroup(3, "Empty"))
        val contacts = listOf(
            contact(1, "Victor", "Hugo", 1),
            contact(2, "Alice", "Adams", 2),
            contact(3, "Émile", "Zola", 1, 2),
            contact(4, "Bob", "Brown"),
        )
        val result = buildGroupsWithContacts(groups, contacts, ContactSorting.ContactSortMode.FirstName)
        assertEquals(groups, result.map { it.group })
        assertEquals(listOf("Émile Zola", "Victor Hugo"), result[0].contacts.map { it.name.value })
        assertEquals(listOf("Alice Adams", "Émile Zola"), result[1].contacts.map { it.name.value })
        assertEquals(emptyList(), result[2].contacts)
    }

    @Test
    fun identicalNamesKeepInputOrderLikeMainList() {
        // The main list's sortedByMode has no id tie-break; its stable sort
        // keeps the flow's relative order for equal sort names, and so must
        // group members (here the later id deliberately comes first).
        val contacts = listOf(
            contact(9, "Sam", "Smith", 1),
            contact(3, "Sam", "Smith", 1),
            contact(7, "Ann", "Smith", 1),
        )
        val sorted = buildGroupsWithContacts(
            listOf(ContactGroup(1, "Friends")), contacts, ContactSorting.ContactSortMode.FirstName,
        ).single().contacts
        assertEquals(listOf(7L, 9L, 3L), sorted.map { it.id })
    }
}
