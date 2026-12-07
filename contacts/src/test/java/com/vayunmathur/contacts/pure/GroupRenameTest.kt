package com.vayunmathur.contacts.pure

import com.vayunmathur.contacts.data.Contact
import com.vayunmathur.contacts.data.ContactDetails
import com.vayunmathur.contacts.data.ContactGroup
import com.vayunmathur.contacts.data.GroupMembership
import com.vayunmathur.contacts.domain.GroupRename
import com.vayunmathur.contacts.domain.GroupRenamePlan
import com.vayunmathur.contacts.domain.GroupRenameRejection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins group-rename validation and the id-preserving rename that keeps memberships intact. */
class GroupRenameTest {
    private val groups = listOf(ContactGroup(1, "Family"), ContactGroup(2, "Friends"))

    private fun memberOf(vararg groupIds: Long): Contact =
        Contact(
            1, null, null, false,
            ContactDetails.empty().copy(groups = groupIds.map { GroupMembership(0, it) }),
        )

    @Test
    fun renameTrimsTheNewName() {
        assertEquals(GroupRenamePlan.Rename("Relatives"), GroupRename.plan("Family", "  Relatives  "))
        assertEquals("Relatives", GroupRename.normalizedName("  Relatives  "))
    }

    @Test
    fun blankNamesAreRejected() {
        assertEquals(
            GroupRenamePlan.Rejected(GroupRenameRejection.Blank),
            GroupRename.plan("Family", "   "),
        )
        assertEquals(groups, GroupRename.renamed(groups, 1, "Family", "   "))
    }

    @Test
    fun unchangedNameIsANoOp() {
        assertEquals(GroupRenamePlan.Unchanged, GroupRename.plan("Family", " Family "))
        assertEquals(groups, GroupRename.renamed(groups, 1, "Family", "Family"))
    }

    @Test
    fun renameKeepsIdAndMemberships() {
        val renamed = GroupRename.renamed(groups, 1, "Family", "Relatives")
        assertEquals(listOf(ContactGroup(1, "Relatives"), ContactGroup(2, "Friends")), renamed)
        // Memberships reference the group by id, so members stay in the renamed group.
        val member = memberOf(1)
        assertEquals(
            listOf("Relatives"),
            renamed.filter { g -> member.details.groups.any { it.groupId == g.id } }.map { it.name },
        )
    }

    @Test
    fun renamingToAnExistingNameIsAllowedLikeCreate() {
        // Create-group only blocks blank names and the provider has no unique
        // title constraint, so a duplicate title renames rather than merging.
        val renamed = GroupRename.renamed(groups, 1, "Family", "Friends")
        assertEquals(listOf(ContactGroup(1, "Friends"), ContactGroup(2, "Friends")), renamed)
        assertTrue(renamed.distinctBy { it.id }.size == 2)
    }

    @Test
    fun unknownGroupIdLeavesListUnchanged() {
        assertEquals(groups, GroupRename.renamed(groups, 99, "Family", "Relatives"))
    }
}
