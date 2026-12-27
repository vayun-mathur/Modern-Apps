package com.vayunmathur.games.hub.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.data.entities.YuuFaceConfig
import com.vayunmathur.games.hub.data.entities.encode
import com.vayunmathur.games.hub.ui.yuu.EDITOR_SURFACE_ID
import com.vayunmathur.library.avatar.components.YuuAvatar3D
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Interactive Yuu Studio preview header: 360-degree touch-drag 3D [YuuAvatar3D]
 * (with [YuuPortrait] fallback) and quick 8-pose chips.
 */
@Composable
fun YuuStudioPreviewCard(
    config: YuuFaceConfig,
    constrainedHeight: Boolean,
    onSelectPose: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var previewYaw by remember { mutableFloatStateOf(0f) }

    Card(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val viewportModifier =
                if (constrainedHeight) {
                    Modifier.fillMaxWidth().height(116.dp)
                } else {
                    Modifier.fillMaxWidth().weight(1f, fill = true)
                }
            Box(
                modifier = viewportModifier,
                contentAlignment = Alignment.Center,
            ) {
                YuuAvatar3D(
                    configJson = config.encode(),
                    poseId = config.poseId,
                    surfaceId = EDITOR_SURFACE_ID,
                    modifier =
                        Modifier
                            .aspectRatio(1.1f)
                            .clip(RoundedCornerShape(14.dp)),
                    fallback = {
                        YuuPortrait(
                            config = config,
                            yawRadians = previewYaw,
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                    enableDragRotate = true,
                    onDragYaw = { delta -> previewYaw += delta },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.yuu_pose),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.yuu_drag_to_spin),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            YuuPoseGallery(
                selectedPoseId = config.poseId,
                onSelect = onSelectPose,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
