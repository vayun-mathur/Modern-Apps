package com.vayunmathur.auto.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.ActiveCallInfo
import com.vayunmathur.auto.platform.NowPlayingInfo
import com.vayunmathur.library.ui.IconCall
import com.vayunmathur.library.ui.IconCallEnd
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPause
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Ongoing media or call pill displayed in the Coolwalk rail (`sys_ui_coolwalk_rail_widget.xml`). */
@Immutable
sealed interface CarRailWidgetModel {
    /** Ongoing active or incoming call chip. */
    @Immutable
    data class Call(
        val info: ActiveCallInfo,
    ) : CarRailWidgetModel

    /** Ongoing media playback pill. */
    @Immutable
    data class Media(
        val info: NowPlayingInfo,
        val drivingRestricted: Boolean = false,
    ) : CarRailWidgetModel
}

/** Callbacks invoked from [CarRailWidget]. */
@Immutable
data class CarRailWidgetCallbacks(
    val onOpenCall: () -> Unit = {},
    val onEndCall: () -> Unit = {},
    val onOpenMedia: () -> Unit = {},
    val onPlayPause: () -> Unit = {},
    val onNext: () -> Unit = {},
)

/**
 * Compact Coolwalk ongoing rail widget pill (`sys_ui_coolwalk_rail_widget.xml`):
 * shown in the horizontal navigation rail when viewing a full-screen app while
 * an active call or media playback is ongoing in the background.
 */
@Composable
fun CarRailWidget(
    model: CarRailWidgetModel,
    callbacks: CarRailWidgetCallbacks,
    modifier: Modifier = Modifier,
) {
    when (model) {
        is CarRailWidgetModel.Call -> CallRailPill(model.info, callbacks, modifier)
        is CarRailWidgetModel.Media -> MediaRailPill(model, callbacks, modifier)
    }
}

@Composable
private fun CallRailPill(
    call: ActiveCallInfo,
    callbacks: CarRailWidgetCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val caller = call.number?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_call_unknown)
    val endDescription = stringResource(R.string.car_call_end)
    Surface(
        modifier = modifier.height(RAIL_WIDGET_HEIGHT).widthIn(max = RAIL_WIDGET_MAX_WIDTH),
        shape = RoundedCornerShape(CarStatusBarCornerRadius),
        color = palette.cardSurfaceElevated,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxHeight()
                        .clickable(role = Role.Button, onClick = callbacks.onOpenCall)
                        .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.callAnswer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        IconCall(modifier = Modifier.size(20.dp), tint = palette.onCallAction)
                    }
                }
                Text(
                    text = caller,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = callbacks.onEndCall,
                shape = CircleShape,
                color = palette.callEnd,
                modifier =
                    Modifier
                        .size(40.dp)
                        .semantics {
                            contentDescription = endDescription
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconCallEnd(modifier = Modifier.size(20.dp), tint = palette.onCallAction)
                }
            }
        }
    }
}

@Composable
private fun MediaRailPill(
    model: CarRailWidgetModel.Media,
    callbacks: CarRailWidgetCallbacks,
    modifier: Modifier = Modifier,
) {
    val palette = CoolwalkDarkPalette
    val info = model.info
    val title = info.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.car_media_nothing_playing)
    val artwork by produceState<ImageBitmap?>(initialValue = null, info.artworkData) {
        val bytes = info.artworkData
        if (bytes == null || bytes.isEmpty()) {
            value = null
            return@produceState
        }
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }.getOrNull()
            }
    }
    val playPauseLabel = stringResource(if (info.playing) R.string.car_media_pause else R.string.car_media_play)
    val nextLabel = stringResource(R.string.car_media_next)

    Surface(
        modifier = modifier.height(RAIL_WIDGET_HEIGHT).widthIn(max = RAIL_WIDGET_MAX_WIDTH),
        shape = RoundedCornerShape(CarStatusBarCornerRadius),
        color = palette.cardSurfaceElevated,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxHeight()
                        .clickable(role = Role.Button, onClick = callbacks.onOpenMedia)
                        .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val bmp = artwork
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.cardSurface,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            IconMusicNote(modifier = Modifier.size(20.dp), tint = palette.accent)
                        }
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!model.drivingRestricted) {
                RailMiniButton(
                    description = playPauseLabel,
                    enabled = true,
                    onClick = callbacks.onPlayPause,
                ) {
                    if (info.playing) {
                        IconPause(modifier = Modifier.size(22.dp), tint = palette.primaryText)
                    } else {
                        IconPlay(modifier = Modifier.size(22.dp), tint = palette.primaryText)
                    }
                }
                if (info.hasNext) {
                    RailMiniButton(
                        description = nextLabel,
                        enabled = true,
                        onClick = callbacks.onNext,
                    ) {
                        IconSkipNext(modifier = Modifier.size(22.dp), tint = palette.primaryText)
                    }
                }
            }
        }
    }
}

@Composable
private fun RailMiniButton(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = CoolwalkDarkPalette.cardSurface,
        modifier =
            Modifier
                .size(40.dp)
                .semantics {
                    contentDescription = description
                    role = Role.Button
                },
    ) {
        Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            icon()
        }
    }
}

private val RAIL_WIDGET_HEIGHT = 56.dp
private val RAIL_WIDGET_MAX_WIDTH = 260.dp
