package com.vayunmathur.photos.domain

/** Minimal pure view of a Person row for grouping, merge planning and ordering. */
data class FaceGroupMember(
    val id: Long,
    val name: String?,
    val groupId: Long?,
    val groupName: String?,
    val sortOrder: Int?,
)

/** Result of planning a merge of two face clusters or existing groups. */
data class FaceMergePlan(
    val canonicalGroupId: Long,
    val memberIds: List<Long>,
    val mergedGroupName: String?,
    val sortOrder: Int?,
)

/** A grouped People-grid unit built from one or more [FaceGroupMember]s. */
data class ResolvedFaceGroup(
    val id: Long,
    val name: String?,
    val isMergedGroup: Boolean,
    val memberIds: List<Long>,
    val sortOrder: Int?,
)

/**
 * Resolve all constituent [FaceGroupMember]s belonging to [id] (either a merged
 * group's canonical `groupId` or an individual cluster's `id`).
 */
fun membersForIdOrGroup(id: Long, all: List<FaceGroupMember>): List<FaceGroupMember> {
    val byGroup = all.filter { it.groupId == id }
    if (byGroup.isNotEmpty()) return byGroup
    val single = all.firstOrNull { it.id == id } ?: return emptyList()
    val gid = single.groupId
    return if (gid != null) all.filter { it.groupId == gid } else listOf(single)
}

/**
 * Effective display name of a set of members forming one People tile.
 * Merged groups prefer their [FaceGroupMember.groupName] and fall back to the
 * first non-null member [FaceGroupMember.name]; single clusters prefer their own name.
 */
fun effectiveGroupName(members: List<FaceGroupMember>): String? =
    if (members.size >= 2) {
        members.firstNotNullOfOrNull { it.groupName } ?: members.firstNotNullOfOrNull { it.name }
    } else {
        members.firstOrNull()?.let { it.name ?: it.groupName }
    }

/**
 * Plan a lossless merge of [sourceId] onto [targetId].
 *
 * Returns null if either side does not exist or both already belong to the same group.
 * Target name wins when both sides are named; an existing name on either side is
 * preserved when the other is unnamed. Target's custom [FaceGroupMember.sortOrder]
 * is kept so the merged tile stays in the drop target's slot.
 */
fun planFaceMerge(
    sourceId: Long,
    targetId: Long,
    all: List<FaceGroupMember>,
): FaceMergePlan? {
    val source = membersForIdOrGroup(sourceId, all)
    val target = membersForIdOrGroup(targetId, all)
    if (source.isEmpty() || target.isEmpty()) return null
    val sourceIds = source.map { it.id }.toSet()
    val targetIds = target.map { it.id }.toSet()
    if (sourceIds == targetIds) return null

    val canonicalGroupId = target.firstNotNullOfOrNull { it.groupId } ?: target.first().id
    val mergedName = effectiveGroupName(target) ?: effectiveGroupName(source)
    val mergedSortOrder = target.mapNotNull { it.sortOrder }.minOrNull()
        ?: source.mapNotNull { it.sortOrder }.minOrNull()
    val combinedIds = (targetIds + sourceIds).sorted()
    return FaceMergePlan(
        canonicalGroupId = canonicalGroupId,
        memberIds = combinedIds,
        mergedGroupName = mergedName,
        sortOrder = mergedSortOrder,
    )
}

/**
 * Collapse flat [members] into People-grid units: rows sharing a non-null `groupId`
 * (with 2+ members) form one merged group; everything else stays an individual cluster.
 */
fun groupFaceMembers(members: List<FaceGroupMember>): List<ResolvedFaceGroup> {
    val grouped = LinkedHashMap<Pair<Boolean, Long>, MutableList<FaceGroupMember>>()
    for (member in members) {
        val key = if (member.groupId != null) {
            true to member.groupId
        } else {
            false to member.id
        }
        grouped.getOrPut(key) { mutableListOf() } += member
    }
    return grouped.values.map { list ->
        val isMerged = list.size >= 2
        val id = if (isMerged) list.first().groupId!! else list.single().id
        ResolvedFaceGroup(
            id = id,
            name = effectiveGroupName(list),
            isMergedGroup = isMerged,
            memberIds = list.map { it.id }.sorted(),
            sortOrder = list.mapNotNull { it.sortOrder }.minOrNull(),
        )
    }
}

/**
 * Sort comparator for People tiles: custom-ordered items (`sortOrder != null`) come
 * first in `sortOrder` ascending order; unordered / newly discovered items follow in
 * descending [photoCount] order, tie-broken by [id].
 */
fun <T> faceGroupComparator(
    sortOrderOf: (T) -> Int?,
    photoCountOf: (T) -> Int,
    idOf: (T) -> Long,
): Comparator<T> = compareBy<T> { sortOrderOf(it) == null }
    .thenBy { sortOrderOf(it) ?: Int.MAX_VALUE }
    .thenByDescending { photoCountOf(it) }
    .thenBy { idOf(it) }
