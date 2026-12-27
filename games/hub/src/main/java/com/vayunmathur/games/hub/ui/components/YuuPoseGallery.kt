package com.vayunmathur.games.hub.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.avatar.yuu.YUU_POSES
import com.vayunmathur.library.avatar.yuu.normalizeYuuPoseId
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.Text

/**
 * Preset pose gallery: one chip per 3D pose preset (Idle, Wave, Cheer, Peace,
 * Think, Shrug, Laugh, Hero). Stateless — selection writes back through the
 * caller's draft or profile update.
 */
@Composable
fun YuuPoseGallery(
    selectedPoseId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activePoseId = normalizeYuuPoseId(selectedPoseId)
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(YUU_POSES, key = { it.id }) { pose ->
            FilterChip(
                selected = activePoseId == pose.id,
                onClick = { onSelect(pose.id) },
                label = { Text(pose.name) },
            )
        }
    }
}
