package com.vayunmathur.contacts.domain

import com.vayunmathur.contacts.data.ContactGroup

/** Why a proposed group rename cannot be applied. */
enum class GroupRenameRejection {
    /** The trimmed name is empty. */
    Blank,
}

/**
 * Outcome of validating a group rename: either the trimmed name to store,
 * a rejection, or an unchanged no-op (the trimmed name already is the name).
 */
sealed interface GroupRenamePlan {
    /** Store [name] (already trimmed) as the group's new title. */
    data class Rename(val name: String) : GroupRenamePlan

    /** The trimmed name equals the current name; no provider write is needed. */
    data object Unchanged : GroupRenamePlan

    /** The name cannot be stored; [reason] says why. */
    data class Rejected(val reason: GroupRenameRejection) : GroupRenamePlan
}

/**
 * Pure group-name rules shared by create and rename.
 *
 * Mirrors the create-group rule (`AddGroupDialog` only blocks a blank name):
 * the system contacts provider stores groups by id with no unique-title
 * constraint, and creating a second group with an existing title is already
 * allowed, so renaming to an existing title is allowed too — the two groups
 * stay distinct by id and memberships (which reference the id) are untouched.
 */
object GroupRename {
    /** The stored form of a user-typed group name. */
    fun normalizedName(raw: String): String = raw.trim()

    /**
     * Plans renaming the group currently called [currentName] to [rawNewName].
     * Blank after trimming is rejected; an unchanged name is a no-op.
     */
    fun plan(currentName: String, rawNewName: String): GroupRenamePlan {
        val name = normalizedName(rawNewName)
        return when {
            name.isEmpty() -> GroupRenamePlan.Rejected(GroupRenameRejection.Blank)
            name == currentName -> GroupRenamePlan.Unchanged
            else -> GroupRenamePlan.Rename(name)
        }
    }

    /**
     * This list with group [groupId] renamed to the trimmed [rawNewName],
     * or unchanged when the plan is not a rename. Ids and order are preserved,
     * so memberships keyed by group id keep pointing at the renamed group.
     */
    fun renamed(
        groups: List<ContactGroup>,
        groupId: Long,
        currentName: String,
        rawNewName: String,
    ): List<ContactGroup> =
        when (val plan = plan(currentName, rawNewName)) {
            is GroupRenamePlan.Rename -> groups.map { group ->
                if (group.id == groupId) group.copy(name = plan.name) else group
            }
            else -> groups
        }
}
