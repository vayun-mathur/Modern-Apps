// Shared Android Auto 18.3 Material template chrome: header bar, flat list rows,
// section headers, outlined chip strips, pill action buttons, artwork resolution,
// and subtle right-edge scrollbar.
@file:Suppress("TooManyFunctions")

package com.vayunmathur.library.carhost

import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import com.vayunmathur.library.ui.CircularProgressIndicator
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconBack
import com.vayunmathur.library.ui.IconChevronRight
import com.vayunmathur.library.ui.IconMusicNote
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Stock Android Auto 18.3 Material header bar (`material_header_view.xml`):
 * `76dp` tall flat bar on `#242627` / `#FFFFFF`, leading back arrow or `44dp`
 * circular app icon, `26sp` title, and trailing `ActionStrip` pill buttons.
 */
@Composable
internal fun TemplateHeaderBar(
    header: HostUiHeader?,
    fallbackTitle: String?,
    palette: CarTemplatePalette,
    appIcon: Drawable? = null,
    trailingActions: List<HostUiAction> = emptyList(),
) {
    val resolvedTitle = header?.title ?: fallbackTitle
    val start = header?.startAction
    val ends = header?.endActions.orEmpty() + trailingActions
    if (resolvedTitle == null && start == null && ends.isEmpty()) return

    val startPadding =
        when {
            start == null -> CarTemplateDimens.HorizontalPadding
            start.isBack -> 12.dp
            else -> CarTemplateDimens.HorizontalPadding
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = CarTemplateDimens.HeaderHeight)
                .padding(start = startPadding, end = CarTemplateDimens.HorizontalPadding, top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (start != null) {
            HeaderLeadingAction(action = start, palette = palette, appIcon = appIcon)
        }
        if (resolvedTitle != null) {
            Text(
                text = resolvedTitle,
                fontSize = CarTemplateDimens.HeaderTitleSize,
                lineHeight = CarTemplateDimens.HeaderTitleLineHeight,
                fontWeight = FontWeight.Normal,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        for (end in ends) {
            TemplateHeaderActionPill(action = end, palette = palette)
        }
    }
}

@Composable
internal fun HeaderLeadingAction(
    action: HostUiAction,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
) {
    when {
        action.isBack -> {
            Surface(
                onClick = action.onClick,
                shape = CircleShape,
                color = Color.Transparent,
                modifier =
                    Modifier
                        .size(CarTemplateDimens.HeaderBackTouchTarget)
                        .semantics {
                            contentDescription = action.title.ifBlank { "Back" }
                            role = Role.Button
                        },
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                    IconBack(
                        modifier = Modifier.size(CarTemplateDimens.HeaderBackIconSize),
                        tint = palette.primaryText,
                    )
                }
            }
        }
        action.isAppIcon -> {
            HeaderAppIconBadge(
                icon = action.icon,
                appIcon = appIcon,
                palette = palette,
                size = CarTemplateDimens.HeaderAppIconSize,
            )
        }
        else -> {
            TemplateHeaderActionPill(action = action, palette = palette)
        }
    }
}

@Composable
internal fun HeaderAppIconBadge(
    icon: IconCompat?,
    appIcon: Drawable?,
    palette: CarTemplatePalette,
    size: Dp,
) {
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val drawableBitmap by produceState<ImageBitmap?>(initialValue = null, appIcon, sizePx) {
        val source = appIcon ?: return@produceState
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val copy = source.constantState?.newDrawable()?.mutate() ?: source
                    synchronized(copy) { copy.toBitmap(sizePx, sizePx).asImageBitmap() }
                }.onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
            }
    }
    when {
        icon != null -> ArtworkTile(icon, Modifier.size(size), CircleShape, palette = palette, crop = true)
        drawableBitmap != null ->
            Image(
                bitmap = drawableBitmap!!,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape),
            )
        else -> Spacer(Modifier.size(0.dp))
    }
}

/** Header / ActionStrip rounded pill button (`template_action_strip_button_corner_radius = 34dp`). */
@Composable
internal fun TemplateHeaderActionPill(
    action: HostUiAction,
    palette: CarTemplatePalette,
    elevated: Boolean = false,
) {
    val bg =
        when {
            action.isPrimary -> palette.accent
            elevated -> palette.surface.copy(alpha = 0.94f)
            else -> palette.surfaceElevated
        }
    val fg = if (action.isPrimary) palette.onAccent else palette.primaryText
    val hasTitle = action.title.isNotBlank()
    val iconOnly = !hasTitle && action.icon != null
    Surface(
        onClick = action.onClick,
        shape = if (iconOnly) CircleShape else CarTemplateDimens.PillShape,
        color = bg,
        shadowElevation = if (elevated) 4.dp else 0.dp,
        modifier =
            if (iconOnly) {
                Modifier.size(CarTemplateDimens.HeaderActionHeight)
            } else {
                Modifier.heightIn(min = CarTemplateDimens.HeaderActionHeight)
            },
    ) {
        Row(
            modifier =
                if (iconOnly) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                },
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            action.icon?.let { icon ->
                ArtworkTile(icon, Modifier.size(24.dp), CircleShape, palette = palette, crop = false)
            }
            if (hasTitle) {
                Text(
                    text = action.title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Stock AA 18.3 sentence-case section header (`05_ma_music.png` "Music", `06_ma_communicate.png` "SIM"). */
@Composable
internal fun TemplateSectionHeader(
    text: String,
    palette: CarTemplatePalette,
) {
    Text(
        text = text,
        fontSize = CarTemplateDimens.SectionHeaderSize,
        fontWeight = FontWeight.Medium,
        color = palette.primaryText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = CarTemplateDimens.HorizontalPadding,
                    end = CarTemplateDimens.ScrollbarLaneEndPadding,
                    top = 14.dp,
                    bottom = 8.dp,
                ).semantics { heading() },
    )
}

/** Outlined rounded-rectangle chip strip matching "Shuffle all" in `05_ma_music.png`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TemplateChipStrip(
    rows: List<HostUiRow>,
    palette: CarTemplatePalette,
) {
    FlowRow(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(
                    start = CarTemplateDimens.HorizontalPadding,
                    end = CarTemplateDimens.ScrollbarLaneEndPadding,
                    top = 4.dp,
                    bottom = 12.dp,
                ),
        horizontalArrangement = Arrangement.spacedBy(CarTemplateDimens.Gap),
        verticalArrangement = Arrangement.spacedBy(CarTemplateDimens.Gap),
    ) {
        for (row in rows) {
            val click = row.onClick
            Surface(
                onClick = { click?.invoke() },
                enabled = click != null,
                shape = CarTemplateDimens.ChipShape,
                color = palette.surface,
                border = BorderStroke(1.5.dp, palette.chipBorder),
                modifier = Modifier.heightIn(min = CarTemplateDimens.ChipMinHeight),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    row.image?.let { icon ->
                        ArtworkTile(icon, Modifier.size(24.dp), CircleShape, palette = palette, crop = false)
                    }
                    Text(
                        text = row.title,
                        fontSize = CarTemplateDimens.ChipTextSize,
                        fontWeight = FontWeight.Medium,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Flat Coolwalk Material list row matching `05_ma_music.png`, `06_ma_communicate.png`,
 * and `09_ma_weather.png`: direct `#242627` background, leading icon or avatar,
 * `24sp` title + separate `19sp` subtitle lines, optional secondary pill action,
 * crisp `#E8EAED` trailing chevron, and inset `1dp` hairline divider.
 */
@Composable
internal fun TemplateListRow(
    row: HostUiRow,
    palette: CarTemplatePalette,
    showDivider: Boolean = false,
    horizontalPadding: Dp = CarTemplateDimens.HorizontalPadding,
    endPadding: Dp = CarTemplateDimens.ScrollbarLaneEndPadding,
) {
    val click = row.onClick
    val isConversation = row.isConversation || row.unread
    val verticalPad = if (isConversation) 14.dp else CarTemplateDimens.RowVerticalPadding
    val conversationChips =
        if (isConversation) {
            row.extraActions + listOfNotNull(row.secondaryAction)
        } else {
            emptyList()
        }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (isConversation) 80.dp else CarTemplateDimens.RowMinHeight)
                    .let { base -> if (click != null) base.clickable(role = Role.Button, onClick = click) else base }
                    .padding(
                        start = horizontalPadding,
                        end = endPadding,
                        top = verticalPad,
                        bottom = if (conversationChips.isNotEmpty()) 8.dp else verticalPad,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isConversation) {
                ConversationLeadingAvatar(row = row, palette = palette)
            } else {
                row.image?.let { icon ->
                    RowLeadingArtwork(icon = icon, largeImage = row.largeImage, palette = palette)
                }
            }
            RowTextColumn(row = row, palette = palette, modifier = Modifier.weight(1f))
            if (!isConversation) {
                for (extra in row.extraActions) {
                    Spacer(Modifier.width(10.dp))
                    TemplateHeaderActionPill(action = extra, palette = palette)
                }
                row.secondaryAction?.let { secondary ->
                    Spacer(Modifier.width(10.dp))
                    TemplateHeaderActionPill(action = secondary, palette = palette)
                }
            }
            if (row.browse && click != null) {
                Spacer(Modifier.width(12.dp))
                IconChevronRight(
                    modifier = Modifier.size(28.dp).clearAndSetSemantics {},
                    tint = palette.primaryText,
                )
            }
        }
        if (conversationChips.isNotEmpty()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = horizontalPadding + CarTemplateDimens.RowLargeImageSize + 18.dp,
                            end = endPadding,
                            bottom = 14.dp,
                        ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (chip in conversationChips) {
                    TemplateHeaderActionPill(action = chip, palette = palette)
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = horizontalPadding, end = endPadding),
                thickness = 1.dp,
                color = palette.divider,
            )
        }
    }
}

@Composable
private fun ConversationLeadingAvatar(
    row: HostUiRow,
    palette: CarTemplatePalette,
) {
    val avatarSize = CarTemplateDimens.RowLargeImageSize
    Box(modifier = Modifier.size(avatarSize)) {
        val icon = row.image
        if (icon != null) {
            ArtworkTile(
                icon = icon,
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
                palette = palette,
                crop = true,
            )
        } else {
            val bg = conversationAvatarColor(row.title)
            val initials = conversationMonogram(row.title)
            Surface(shape = CircleShape, color = bg, modifier = Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) {
                    if (initials.isNotEmpty()) {
                        Text(
                            text = initials,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    } else {
                        IconPerson(modifier = Modifier.size(28.dp), tint = Color.White)
                    }
                }
            }
        }
        if (row.unread) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(11.dp).clip(CircleShape).background(palette.accent))
            }
        }
    }
    Spacer(Modifier.width(18.dp))
}

private fun conversationMonogram(name: String): String {
    val parts =
        name
            .trim()
            .split(' ', '\t', '-')
            .mapNotNull { part -> part.firstOrNull { it.isLetter() }?.uppercaseChar() }
    return when {
        parts.isEmpty() -> ""
        parts.size == 1 -> parts[0].toString()
        else -> "${parts.first()}${parts.last()}"
    }
}

private fun conversationAvatarColor(seed: String): Color {
    var hash = 0x811C9DC5.toInt()
    for (ch in seed.trim().lowercase()) {
        hash = hash xor ch.code
        hash *= 0x01000193
    }
    return CONVERSATION_AVATAR_COLORS[(hash and Int.MAX_VALUE) % CONVERSATION_AVATAR_COLORS.size]
}

private val CONVERSATION_AVATAR_COLORS =
    listOf(
        Color(0xFF0277BD),
        Color(0xFFD84315),
        Color(0xFF00695C),
        Color(0xFF7B1FA2),
        Color(0xFF2E7D32),
        Color(0xFF283593),
    )

@Composable
private fun RowLeadingArtwork(
    icon: IconCompat,
    largeImage: Boolean,
    palette: CarTemplatePalette,
) {
    val imgSize = if (largeImage) CarTemplateDimens.RowLargeImageSize else CarTemplateDimens.RowSmallImageSize
    val imgGap = if (largeImage) 20.dp else 28.dp
    ArtworkTile(
        icon = icon,
        modifier = Modifier.size(imgSize),
        shape = CarTemplateDimens.ImageShape,
        palette = palette,
        crop = false,
    )
    Spacer(Modifier.width(imgGap))
}

@Composable
private fun RowTextColumn(
    row: HostUiRow,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.unread) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(palette.accent))
            }
            Text(
                text = row.title,
                fontSize = CarTemplateDimens.RowTitleSize,
                lineHeight = CarTemplateDimens.RowTitleLineHeight,
                fontWeight = if (row.unread) FontWeight.SemiBold else FontWeight.Normal,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        for (line in row.texts) {
            Text(
                text = line,
                fontSize = CarTemplateDimens.RowSubtitleSize,
                lineHeight = CarTemplateDimens.RowSubtitleLineHeight,
                fontWeight = FontWeight.Normal,
                color = palette.secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Large rounded pill action button strip for Pane, Message, SignIn, and InCall templates. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TemplateActionPillRow(
    actions: List<HostUiAction>,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        actions.forEachIndexed { index, action ->
            val primary = action.isPrimary || index == 0
            val bg = if (primary) palette.accent else palette.surfaceElevated
            val fg = if (primary) palette.onAccent else palette.primaryText
            Surface(
                onClick = action.onClick,
                shape = CarTemplateDimens.PillShape,
                color = bg,
                modifier =
                    Modifier
                        .heightIn(min = CarTemplateDimens.ActionPillHeight)
                        .widthIn(min = CarTemplateDimens.ActionPillMinWidth),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    action.icon?.let { icon ->
                        ArtworkTile(icon, Modifier.size(24.dp), CircleShape, palette = palette, crop = false)
                    }
                    if (action.title.isNotBlank()) {
                        Text(
                            text = action.title,
                            fontSize = CarTemplateDimens.ActionTextSize,
                            fontWeight = FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Subtle right-edge vertical pill scrollbar thumb matching `05_ma_music.png` and `09_ma_weather.png`. */
@Composable
internal fun TemplateListScrollbar(
    listState: LazyListState,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    val info = listState.layoutInfo
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo.size
    val scrollable = listState.canScrollForward || listState.canScrollBackward
    if (total <= 0 || visible <= 0 || !scrollable) return

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxHeight()
                .width(12.dp)
                .padding(end = 6.dp, top = 8.dp, bottom = 8.dp),
    ) {
        val trackHeightPx = with(LocalDensity.current) { maxHeight.toPx().coerceAtLeast(1f) }
        val fraction = (visible.toFloat() / total.toFloat()).coerceIn(0.18f, 0.85f)
        val thumbHeightPx = (trackHeightPx * fraction).coerceAtLeast(with(LocalDensity.current) { 36.dp.toPx() })
        val maxOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
        val scrollProgress =
            if (total > visible) {
                (listState.firstVisibleItemIndex.toFloat() / (total - visible).coerceAtLeast(1)).coerceIn(0f, 1f)
            } else {
                0f
            }
        val offsetY = (maxOffsetPx * scrollProgress).roundToInt()
        val thumbHeightDp = with(LocalDensity.current) { thumbHeightPx.toDp() }
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(0, offsetY) }
                    .width(4.dp)
                    .height(thumbHeightDp)
                    .clip(CarTemplateDimens.PillShape)
                    .background(palette.scrollbarThumb),
        )
    }
}

@Composable
internal fun TemplateLoadingRow() {
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator()
    }
}

/** Resolves an [IconCompat] to a painter, or a themed placeholder box when absent. */
@Composable
internal fun ArtworkTile(
    icon: IconCompat?,
    modifier: Modifier,
    shape: Shape,
    palette: CarTemplatePalette,
    crop: Boolean = true,
) {
    val painter: Painter? =
        when {
            icon == null -> null
            icon.type == IconCompat.TYPE_RESOURCE ->
                runCatching { icon.resId }
                    .getOrNull()
                    ?.takeIf { it != 0 }
                    ?.let {
                        androidx.compose.ui.res
                            .painterResource(it)
                    }
            else -> rememberIconPainter(icon)
        }
    if (painter != null) {
        val scale = if (crop) ContentScale.Crop else ContentScale.Fit
        Image(painter, contentDescription = null, contentScale = scale, modifier = modifier.clip(shape))
    } else {
        Box(
            modifier.clip(shape).background(palette.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            IconMusicNote(modifier = Modifier.size(28.dp), tint = palette.secondaryText)
        }
    }
}

@Composable
private fun rememberIconPainter(icon: IconCompat?): Painter? {
    val context = LocalContext.current
    val resources = LocalResources.current
    return remember(icon, resources) {
        if (icon == null) return@remember null
        runCatching {
            val d =
                icon.loadDrawable(context)
                    ?: if (icon.type == IconCompat.TYPE_RESOURCE) {
                        ResourcesCompat.getDrawable(resources, icon.resId, context.theme)
                    } else {
                        null
                    }
                    ?: return@runCatching null
            val bmp = if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) d.toBitmap() else d.toBitmap(256, 256)
            BitmapPainter(bmp.asImageBitmap())
        }.getOrNull()
    }
}
