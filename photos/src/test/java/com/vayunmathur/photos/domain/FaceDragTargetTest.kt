package com.vayunmathur.photos.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FaceDragTargetTest {

    // 3x2 grid: each tile is 100x150 with an 8px gap.
    // Row 0 (y = 0..150):   [0: x=0..100], [1: x=108..208], [2: x=216..316]
    // Row 1 (y = 158..308): [3: x=0..100], [4: x=108..208], [5: x=216..316]
    private val gridSlots = listOf(
        FaceGridSlot(key = 10L, index = 0, left = 0f, top = 0f, width = 100f, height = 150f),
        FaceGridSlot(key = 20L, index = 1, left = 108f, top = 0f, width = 100f, height = 150f),
        FaceGridSlot(key = 30L, index = 2, left = 216f, top = 0f, width = 100f, height = 150f),
        FaceGridSlot(key = 40L, index = 3, left = 0f, top = 158f, width = 100f, height = 150f),
        FaceGridSlot(key = 50L, index = 4, left = 108f, top = 158f, width = 100f, height = 150f),
        FaceGridSlot(key = 60L, index = 5, left = 216f, top = 158f, width = 100f, height = 150f),
    )

    @Test
    fun hoveringOwnSlotReturnsNone() {
        val hit = resolveFaceDragTarget(50f, 75f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots)
        assertEquals(FaceDragTarget.None, hit)
    }

    @Test
    fun hoveringTargetCenterReturnsMerge() {
        // Slot 1 center is (158, 75).
        val hit = resolveFaceDragTarget(158f, 75f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots)
        assertEquals(FaceDragTarget.Merge(targetKey = 20L, targetIndex = 1), hit)
    }

    @Test
    fun mergeZoneBoundaryInclusiveAndExclusive() {
        // Slot 1: centerX=158, width=100, fraction=0.56 -> halfMergeW=28 -> [130, 186]
        // centerY=75, height=150, fraction=0.56 -> halfMergeH=42 -> [33, 117]
        assertEquals(
            FaceDragTarget.Merge(targetKey = 20L, targetIndex = 1),
            resolveFaceDragTarget(130f, 33f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.Merge(targetKey = 20L, targetIndex = 1),
            resolveFaceDragTarget(186f, 117f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Just inside left approach edge (x=129 < 130) when dragging from index 0: stay None so slot 1 doesn't dodge merge.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(129f, 75f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Just past right edge (x=187 > 186) when dragging from index 0: commit reorder to index 1.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 1),
            resolveFaceDragTarget(187f, 75f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
    }

    @Test
    fun draggingLeftAcrossEarlierTileReordersOnFarLeftEdgeOnly() {
        // Dragging slot 2 (index 2) left across slot 1 (index 1, centerX=158, mergeX=[130, 186]).
        // Approaching from right edge (x=195): stays None so user can enter merge zone.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(195f, 75f, draggingKey = 30L, draggingIndex = 2, slots = gridSlots),
        )
        // Center of slot 1: Merge.
        assertEquals(
            FaceDragTarget.Merge(targetKey = 20L, targetIndex = 1),
            resolveFaceDragTarget(158f, 75f, draggingKey = 30L, draggingIndex = 2, slots = gridSlots),
        )
        // Crossing past slot 1 into its left outer edge (x=120): Reorder to index 1.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 1),
            resolveFaceDragTarget(120f, 75f, draggingKey = 30L, draggingIndex = 2, slots = gridSlots),
        )
    }

    @Test
    fun verticalDragDownApproachesMergeThenReordersPastBottom() {
        // Dragging slot 0 (index 0) straight down onto slot 3 (index 3, y=158..308, centerY=233, mergeY=[191, 275]).
        // Top approach edge (y=170): None so slot 3 stays still for merging.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(50f, 170f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Narrow row gutter (y=154): None.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(50f, 154f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Center of slot 3: Merge.
        assertEquals(
            FaceDragTarget.Merge(targetKey = 40L, targetIndex = 3),
            resolveFaceDragTarget(50f, 233f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Past bottom edge of slot 3 (y=290): Reorder to index 3.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 3),
            resolveFaceDragTarget(50f, 290f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
    }

    @Test
    fun verticalDragUpApproachesMergeThenReordersPastTop() {
        // Dragging slot 3 (index 3) straight up onto slot 0 (index 0, y=0..150, centerY=75, mergeY=[33, 117]).
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(50f, 135f, draggingKey = 40L, draggingIndex = 3, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.Merge(targetKey = 10L, targetIndex = 0),
            resolveFaceDragTarget(50f, 75f, draggingKey = 40L, draggingIndex = 3, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 0),
            resolveFaceDragTarget(50f, 15f, draggingKey = 40L, draggingIndex = 3, slots = gridSlots),
        )
    }

    @Test
    fun diagonalApproachFromTopRightCornerDoesNotPrematurelyReorder() {
        // Dragging slot 2 (index 2) down-left toward slot 3 (index 3, x=0..100, y=158..308).
        // Top-right outer corner of slot 3: x=90 (> 78) and y=170 (< 191) -> stays None.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(90f, 170f, draggingKey = 30L, draggingIndex = 2, slots = gridSlots),
        )
    }

    @Test
    fun horizontalGapsBetweenTilesReorderCleanlyAndIgnoreAdjacentGap() {
        // Gap between slot 0 and slot 1 is x=104, y=75.
        // Slot 0 or slot 1 are already adjacent to that gap -> None.
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(104f, 75f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(104f, 75f, draggingKey = 20L, draggingIndex = 1, slots = gridSlots),
        )
        // Slot 2 (index 2) dragged into gap between slot 0 and slot 1 -> Reorder to index 1.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 1),
            resolveFaceDragTarget(104f, 75f, draggingKey = 30L, draggingIndex = 2, slots = gridSlots),
        )
        // Slot 0 (index 0) dragged into gap between slot 3 and slot 4 (x=104, y=233) -> Reorder to index 3.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 3),
            resolveFaceDragTarget(104f, 233f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        // Slot 5 (index 5) dragged into gap between slot 3 and slot 4 (x=104, y=233) -> Reorder to index 4.
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 4),
            resolveFaceDragTarget(104f, 233f, draggingKey = 60L, draggingIndex = 5, slots = gridSlots),
        )
    }

    @Test
    fun draggingPastGridEdgesTargetsStartAndEnd() {
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 0),
            resolveFaceDragTarget(50f, -20f, draggingKey = 40L, draggingIndex = 3, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.Reorder(toIndex = 5),
            resolveFaceDragTarget(50f, 340f, draggingKey = 10L, draggingIndex = 0, slots = gridSlots),
        )
        assertEquals(
            FaceDragTarget.None,
            resolveFaceDragTarget(50f, 75f, draggingKey = 10L, draggingIndex = 0, slots = emptyList()),
        )
    }

    @Test
    fun reorderListMovesForwardBackwardAndIgnoresNoOps() {
        val items = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), reorderList(items, fromIndex = 0, toIndex = 2))
        assertEquals(listOf("a", "d", "b", "c"), reorderList(items, fromIndex = 3, toIndex = 1))
        assertEquals(items, reorderList(items, fromIndex = 1, toIndex = 1))
        assertEquals(items, reorderList(items, fromIndex = -1, toIndex = 2))
        assertEquals(items, reorderList(items, fromIndex = 0, toIndex = 9))
    }

    @Test
    fun planFaceMergePreservesNamesAndRejectsSelfMerge() {
        val members = listOf(
            FaceGroupMember(id = 1L, name = null, groupId = null, groupName = null, sortOrder = 0),
            FaceGroupMember(id = 2L, name = "Ada", groupId = null, groupName = null, sortOrder = 1),
            FaceGroupMember(id = 3L, name = "Grace", groupId = null, groupName = null, sortOrder = 2),
        )
        // Unnamed onto named -> keeps target name and target sortOrder.
        val p1 = planFaceMerge(sourceId = 1L, targetId = 2L, all = members)!!
        assertEquals(2L, p1.canonicalGroupId)
        assertEquals(listOf(1L, 2L), p1.memberIds)
        assertEquals("Ada", p1.mergedGroupName)
        assertEquals(1, p1.sortOrder)

        // Named onto unnamed -> preserves source name, keeps target sortOrder.
        val p2 = planFaceMerge(sourceId = 2L, targetId = 1L, all = members)!!
        assertEquals(1L, p2.canonicalGroupId)
        assertEquals("Ada", p2.mergedGroupName)
        assertEquals(0, p2.sortOrder)

        // Named onto named -> target name wins.
        val p3 = planFaceMerge(sourceId = 2L, targetId = 3L, all = members)!!
        assertEquals("Grace", p3.mergedGroupName)

        // Self-merge -> null.
        assertNull(planFaceMerge(sourceId = 2L, targetId = 2L, all = members))
    }
}
