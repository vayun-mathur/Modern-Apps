package com.vayunmathur.photos.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.photos.R
import com.vayunmathur.photos.Route
import com.vayunmathur.photos.data.Photo
import com.vayunmathur.photos.domain.PhotoSource
import com.vayunmathur.photos.platform.PeopleUiState
import com.vayunmathur.photos.platform.PersonCluster
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * UI tests for issue #950 People-screen redesign:
 * - No 3-dot menu, no hide, and no delete on individual unmerged face clusters.
 * - 3-dot menu with "Ungroup" ONLY on merged face groups.
 * - Tapping name / "Unnamed" triggers rename on both single and merged tiles.
 */
@RunWith(RobolectricTestRunner::class)
class PeopleMergeReorderUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun photo(id: Long) = Photo(
        id = id,
        name = "img_$id.jpg",
        uri = "content://media/$id",
        date = 1_752_580_800_000L + id * 1_000L,
        width = 400,
        height = 300,
        dateModified = 1_752_580_800L,
        exifSet = true,
        lat = null,
        long = null,
        videoData = null,
        panoData = null,
    )

    private fun cluster(
        id: Long,
        name: String?,
        isMergedGroup: Boolean = false,
        memberIds: List<Long> = listOf(id),
    ): PersonCluster {
        val p = photo(id)
        return PersonCluster(
            id = id,
            name = name,
            coverPhoto = p,
            faceLeft = 0.1f,
            faceTop = 0.1f,
            faceRight = 0.6f,
            faceBottom = 0.6f,
            photos = listOf(p),
            isMergedGroup = isMergedGroup,
            memberIds = memberIds,
        )
    }

    @Test
    fun unmergedClustersHaveNoOverflowMenuAndNoHideOrDelete() {
        val singleNamed = cluster(1L, "Ada", isMergedGroup = false)
        val singleUnnamed = cluster(2L, null, isMergedGroup = false)
        composeRule.setContent {
            PeopleScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.People)),
                state = PeopleUiState(people = listOf(singleNamed, singleUnnamed)),
                faceThumbnail = { person, modifier ->
                    Box(modifier.background(Color.Gray).testTag("face-${person.id}"))
                },
            )
        }
        composeRule.onNodeWithText("Ada").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.people_unnamed)).assertIsDisplayed()
        // No 3-dot overflow menu button anywhere when every face cluster is unmerged.
        composeRule.onAllNodesWithContentDescription("More").assertCountEquals(0)
        composeRule.onNodeWithText(context.getString(R.string.people_ungroup)).assertDoesNotExist()
    }

    @Test
    fun mergedGroupOnlyShowsOverflowMenuWithUngroupAndTriggersCallback() {
        val merged = cluster(10L, "Ada", isMergedGroup = true, memberIds = listOf(10L, 11L))
        val single = cluster(20L, "Grace", isMergedGroup = false)
        var ungroupedId: Long? = null

        composeRule.setContent {
            PeopleScreen(
                backStack = NavBackStack(arrayOf<Route>(Route.People)),
                state = PeopleUiState(people = listOf(merged, single)),
                faceThumbnail = { person, modifier ->
                    Box(modifier.background(Color.Gray).testTag("face-${person.id}"))
                },
                onUngroup = { ungroupedId = it },
            )
        }

        // Exactly ONE 3-dot menu button (only for the merged group, not for the single cluster).
        composeRule.onAllNodesWithContentDescription("More").assertCountEquals(1)

        // Open the 3-dot menu and tap "Ungroup".
        composeRule.onNodeWithContentDescription("More").performClick()
        val ungroupLabel = context.getString(R.string.people_ungroup)
        composeRule.onNodeWithText(ungroupLabel).assertIsDisplayed()
        composeRule.onNodeWithText(ungroupLabel).performClick()

        assertEquals(10L, ungroupedId)
    }

    @Test
    fun tappingNameStillRenamesAndTappingMergedFaceOpensGroupPhotos() {
        val merged = cluster(10L, "Ada", isMergedGroup = true, memberIds = listOf(10L, 11L))
        val unnamed = cluster(20L, null, isMergedGroup = false)
        val backStack = NavBackStack(arrayOf<Route>(Route.People))
        val namedCalls = mutableListOf<Long>()

        composeRule.setContent {
            PeopleScreen(
                backStack = backStack,
                state = PeopleUiState(people = listOf(merged, unnamed)),
                faceThumbnail = { person, modifier ->
                    Box(modifier.background(Color.Gray).testTag("face-${person.id}"))
                },
                onNameClick = { namedCalls += it.id },
            )
        }

        composeRule.onNodeWithText("Ada").performClick()
        composeRule.onNodeWithText(context.getString(R.string.people_unnamed)).performClick()
        assertEquals(listOf(10L, 20L), namedCalls)

        composeRule.onNodeWithTag("face-10", useUnmergedTree = true).performClick()
        val top = backStack.backStack.last()
        assertTrue(top is Route.PhotoPage)
        assertEquals(PhotoSource.Person(10L), (top as Route.PhotoPage).sourceKey)
    }
}
