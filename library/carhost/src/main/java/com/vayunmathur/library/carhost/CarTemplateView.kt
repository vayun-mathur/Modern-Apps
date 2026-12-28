// detekt's TooManyFunctions counts per file; the renderers below are one per template kind
// dispatching into shared Android Auto 18.3 chrome in CarTemplateChrome.kt.
@file:Suppress("TooManyFunctions")

package com.vayunmathur.library.carhost

import android.graphics.drawable.Drawable
import androidx.car.app.model.Template
import androidx.car.app.model.TemplateWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.IconCompat
import com.vayunmathur.library.ui.CircularProgressIndicator
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.IconPlay
import com.vayunmathur.library.ui.IconSkipNext
import com.vayunmathur.library.ui.IconSkipPrevious
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/**
 * Renders a parsed [HostTemplate] the way MA Auto's head unit draws it, styled to
 * match stock Android Auto 18.3 Coolwalk Material list/grid/map/tab/sign-in/now-playing views.
 */
@Composable
fun CarTemplateView(
    template: HostTemplate?,
    modifier: Modifier = Modifier,
    mapContent: @Composable (Modifier) -> Unit = { CarMapPlaceholder(it) },
    appIcon: Drawable? = null,
) {
    val palette = rememberCarTemplatePalette()
    Surface(modifier.fillMaxSize(), color = palette.surface) {
        when (template) {
            is HostTemplate.Navigation -> NavigationRenderer(template, mapContent, palette)
            is HostTemplate.PlaceList -> PlaceListRenderer(template, mapContent, palette, appIcon)
            is HostTemplate.TemplateList -> ListRenderer(template, palette, appIcon)
            is HostTemplate.Grid -> GridRenderer(template, palette, appIcon)
            is HostTemplate.Pane -> PaneRenderer(template, palette, appIcon)
            is HostTemplate.Search -> SearchRenderer(template, palette, appIcon)
            is HostTemplate.Message -> MessageRenderer(template, palette, appIcon)
            else -> RenderSecondaryTemplate(template, mapContent, palette, appIcon)
        }
    }
}

/** Second half of the template dispatch, split so each `when` stays under the complexity cap. */
@Composable
private fun RenderSecondaryTemplate(
    template: HostTemplate?,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
) {
    when (template) {
        is HostTemplate.Tabs -> TabsRenderer(template, mapContent, palette, appIcon)
        is HostTemplate.MediaPlayback -> MediaPlaybackRenderer(template, palette, appIcon)
        is HostTemplate.SignIn -> SignInRenderer(template, palette, appIcon)
        is HostTemplate.InCall -> InCallRenderer(template, palette)
        is HostTemplate.Keypad -> KeypadRenderer(template, palette)
        is HostTemplate.MapWithContent -> MapWithContentRenderer(template, mapContent, palette, appIcon)
        is HostTemplate.LegacyNav -> LegacyNavRenderer(template, mapContent, palette)
        null -> LoadingRenderer()
        else -> Unit
    }
}

/**
 * Convenience entry: parse a real car-app [Template] and render it. Used by
 * screenshot tests that build representative Templates with the same builders the
 * screens use, so the shots track the real component choices.
 */
@Composable
fun CarTemplateView(
    carTemplate: Template,
    modifier: Modifier = Modifier,
    mapContent: @Composable (Modifier) -> Unit = { CarMapPlaceholder(it) },
    appIcon: Drawable? = null,
) {
    val parsed =
        remember(carTemplate) {
            HostTemplateParsers.parse(TemplateWrapper.wrap(carTemplate))
        }
    CarTemplateView(parsed, modifier, mapContent, appIcon)
}

/** Flat stand-in for the app's map surface (Layoutlib has no GL renderer). */
@Composable
fun CarMapPlaceholder(modifier: Modifier = Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant) {}
}

// ── Navigation & Map Renderers ─────────────────────────────────────────────

@Composable
private fun NavigationRenderer(
    template: HostTemplate.Navigation,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        mapContent(Modifier.fillMaxSize())
        FloatingTurnCard(
            template = template,
            palette = palette,
            modifier =
                Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .widthIn(min = 280.dp, max = 380.dp),
        )
        template.etaText?.let { eta ->
            FloatingEtaCard(
                eta = eta,
                palette = palette,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            )
        }
        if (template.actions.isNotEmpty()) {
            FloatingMapActionStrip(
                actions = template.actions,
                palette = palette,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            )
        }
    }
}

@Composable
private fun FloatingTurnCard(
    template: HostTemplate.Navigation,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CarTemplateDimens.CardShape,
        color = palette.navGuidanceSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconNavigationArrow(modifier = Modifier.size(34.dp), tint = palette.onNavGuidance)
            TurnCardTextColumn(template = template, palette = palette, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TurnCardTextColumn(
    template: HostTemplate.Navigation,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    val cue = template.cue ?: template.road ?: "Navigating"
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        template.distanceText?.let { dist ->
            Text(
                text = dist,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = palette.onNavGuidance,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = cue,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
            color = palette.onNavGuidance,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        template.road?.takeIf { it != cue }?.let { road ->
            Text(
                text = road,
                fontSize = 16.sp,
                color = palette.onNavGuidance.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        template.lanesText?.let { lanes ->
            Text(
                text = lanes,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.onNavGuidance,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (template.loading) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun FloatingEtaCard(
    eta: String,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CarTemplateDimens.CardShape,
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = 6.dp,
    ) {
        Text(
            text = eta,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun FloatingMapActionStrip(
    actions: List<HostUiAction>,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (action in actions) {
            TemplateHeaderActionPill(action = action, palette = palette, elevated = true)
        }
    }
}

@Composable
private fun PlaceListRenderer(
    template: HostTemplate.PlaceList,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    if (!template.showMap) {
        TemplateListBody(
            title = template.title,
            header = template.header,
            sections = listOf(HostUiSection(rows = template.rows)),
            loading = template.loading,
            headerTrailingActions = template.actions,
            bottomActions = emptyList(),
            palette = palette,
            appIcon = appIcon,
            modifier = modifier,
        )
        return
    }
    Box(modifier.fillMaxSize()) {
        mapContent(Modifier.fillMaxSize())
        PlaceListOverlayCard(
            template = template,
            palette = palette,
            appIcon = appIcon,
            modifier =
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .widthIn(min = 280.dp, max = 384.dp)
                    .padding(12.dp),
        )
        if (template.mapActions.isNotEmpty()) {
            FloatingMapActionStrip(
                actions = template.mapActions,
                palette = palette,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            )
        }
    }
}

@Composable
private fun PlaceListOverlayCard(
    template: HostTemplate.PlaceList,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = CarTemplateDimens.CardShape,
        color = palette.surface.copy(alpha = 0.96f),
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxSize()) {
            TemplateHeaderBar(
                header = template.header,
                fallbackTitle = template.title,
                palette = palette,
                appIcon = appIcon,
                trailingActions = template.actions,
            )
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                itemsIndexed(template.rows, key = { index, row -> "${row.title}#$index" }) { index, row ->
                    val isSelected = template.selectedIndex == index
                    val selectClick = template.onItemSelected?.let { cb -> { cb(index) } } ?: row.onClick
                    PlaceRouteRow(
                        row = row,
                        selected = isSelected,
                        onClick = selectClick,
                        palette = palette,
                        showDivider = !isSelected && index < template.rows.lastIndex,
                    )
                }
                if (template.loading) item { TemplateLoadingRow() }
            }
            template.navigateAction?.let { nav ->
                PlaceListNavigateCta(action = nav, palette = palette)
            }
        }
    }
}

@Composable
private fun PlaceListNavigateCta(
    action: HostUiAction,
    palette: CarTemplatePalette,
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Surface(
            onClick = action.onClick,
            shape = CarTemplateDimens.PillShape,
            color = palette.accent,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(12.dp)) {
                Text(
                    text = action.title,
                    fontSize = CarTemplateDimens.ActionTextSize,
                    fontWeight = FontWeight.Medium,
                    color = palette.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PlaceRouteRow(
    row: HostUiRow,
    selected: Boolean,
    onClick: (() -> Unit)?,
    palette: CarTemplatePalette,
    showDivider: Boolean,
) {
    if (selected) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(14.dp),
            color = palette.routeSelectedSurface,
            border = BorderStroke(2.dp, palette.accent),
        ) {
            TemplateListRow(
                row = row.copy(onClick = onClick),
                palette = palette,
                showDivider = false,
                horizontalPadding = 14.dp,
                endPadding = 14.dp,
            )
        }
    } else {
        TemplateListRow(
            row = row.copy(onClick = onClick),
            palette = palette,
            showDivider = showDivider,
            horizontalPadding = 18.dp,
            endPadding = 18.dp,
        )
    }
}

@Composable
private fun MapWithContentRenderer(
    template: HostTemplate.MapWithContent,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
) {
    Box(Modifier.fillMaxSize()) {
        mapContent(Modifier.fillMaxSize())
        if (template.content != null) {
            Surface(
                modifier =
                    Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .widthIn(min = 280.dp, max = 384.dp)
                        .padding(12.dp),
                shape = CarTemplateDimens.CardShape,
                color = palette.surface.copy(alpha = 0.96f),
                shadowElevation = 6.dp,
            ) {
                RenderInner(template.content, mapContent, loading = false, palette, appIcon, Modifier.fillMaxSize())
            }
        }
        if (template.actions.isNotEmpty()) {
            FloatingMapActionStrip(
                actions = template.actions,
                palette = palette,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            )
        }
    }
}

@Composable
private fun LegacyNavRenderer(
    template: HostTemplate.LegacyNav,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
) {
    val s = template.state
    NavigationRenderer(
        template =
            HostTemplate.Navigation(
                navigating = s.navigating,
                loading = s.loading,
                cue = s.cue,
                road = s.road,
                distanceText = s.distanceText,
                etaText = s.etaText,
                lanesText = s.lanesText,
                actions = s.actions.map { HostUiAction(title = it.title, onClick = it.onClick) },
            ),
        mapContent = mapContent,
        palette = palette,
    )
}

// ── List, Grid, Pane, Tab, Search, Message, SignIn, Media, Dialer Renderers ──

@Composable
private fun ListRenderer(
    template: HostTemplate.TemplateList,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    TemplateListBody(
        title = template.title,
        header = template.header,
        sections = template.sections,
        loading = template.loading,
        headerTrailingActions = template.actions,
        bottomActions = emptyList(),
        palette = palette,
        appIcon = appIcon,
        modifier = modifier,
    )
}

@Composable
private fun GridRenderer(
    template: HostTemplate.Grid,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    val tiles = template.items.map { Tile(it.image, it.title, it.text, it.loading, it.onClick) }
    val listState = rememberLazyListState()
    Column(modifier.fillMaxSize()) {
        TemplateHeaderBar(
            header = template.header,
            fallbackTitle = template.title,
            palette = palette,
            appIcon = appIcon,
            trailingActions = template.actions,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = if (maxWidth >= WIDE_GRID_BREAKPOINT) 4 else 3
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                    PaddingValues(
                        start = CarTemplateDimens.HorizontalPadding,
                        end = CarTemplateDimens.ScrollbarLaneEndPadding,
                        top = 8.dp,
                        bottom = 16.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                gridRows(tiles, columns, palette)
                if (template.loading) item { TemplateLoadingRow() }
            }
            TemplateListScrollbar(listState, palette, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun PaneRenderer(
    template: HostTemplate.Pane,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    TemplateListBody(
        title = template.title,
        header = template.header,
        sections = listOf(HostUiSection(rows = template.rows)),
        loading = template.loading,
        headerTrailingActions = emptyList(),
        bottomActions = template.actions,
        palette = palette,
        appIcon = appIcon,
        modifier = modifier,
    )
}

@Composable
private fun SearchRenderer(
    template: HostTemplate.Search,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    var text by remember(template.initialText) { mutableStateOf(template.initialText) }
    Column(modifier.fillMaxSize()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start =
                            if (template.header?.startAction !=
                                null
                            ) {
                                12.dp
                            } else {
                                CarTemplateDimens.HorizontalPadding
                            },
                        end = CarTemplateDimens.HorizontalPadding,
                        top = 12.dp,
                        bottom = 8.dp,
                    ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            template.header?.startAction?.let { start ->
                HeaderLeadingAction(action = start, palette = palette, appIcon = appIcon)
            }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    template.onSearchTextChanged?.invoke(it)
                },
                label = { Text(template.hint ?: "Search", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { template.onSearchSubmitted?.invoke(text) }),
                modifier = Modifier.weight(1f),
            )
            for (action in template.actions) {
                TemplateHeaderActionPill(action = action, palette = palette)
            }
        }
        HorizontalDivider(thickness = 1.dp, color = palette.divider)
        TemplateListBody(
            title = null,
            header = null,
            sections = listOf(HostUiSection(rows = template.rows)),
            loading = template.loading,
            headerTrailingActions = emptyList(),
            bottomActions = emptyList(),
            palette = palette,
            appIcon = appIcon,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun MessageRenderer(
    template: HostTemplate.Message,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        TemplateHeaderBar(
            header = template.header,
            fallbackTitle = template.title,
            palette = palette,
            appIcon = appIcon,
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = CarTemplateDimens.HorizontalPadding, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            template.message?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 22.sp,
                    lineHeight = 30.sp,
                    color = palette.primaryText,
                )
            }
            if (template.loading) TemplateLoadingRow()
        }
        if (template.actions.isNotEmpty()) {
            TemplateActionPillRow(
                actions = template.actions,
                palette = palette,
                modifier = Modifier.padding(horizontal = CarTemplateDimens.HorizontalPadding, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun TabsRenderer(
    template: HostTemplate.Tabs,
    mapContent: @Composable (Modifier) -> Unit,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
) {
    Column(Modifier.fillMaxSize()) {
        MaterialTabHeaderBar(template = template, palette = palette, appIcon = appIcon)
        RenderInner(template.content, mapContent, template.loading, palette, appIcon, Modifier.weight(1f))
    }
}

/**
 * Stock Android Auto 18.3 Material Tab header (`material_tab_header_view.xml` + `material_tab_item.xml`,
 * matching `07_phone.png`): `88dp` tall bar with leading icon/action, evenly-spaced icon-over-label tabs,
 * `72dp x 40dp` rounded pill indicator behind active tab icon, and 56% inactive alpha.
 */
@Composable
private fun MaterialTabHeaderBar(
    template: HostTemplate.Tabs,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(CarTemplateDimens.TabHeaderHeight)
                .padding(horizontal = CarTemplateDimens.HorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        template.header?.startAction?.let { start ->
            HeaderLeadingAction(action = start, palette = palette, appIcon = appIcon)
        }
        Row(
            modifier = Modifier.weight(1f).widthIn(max = 720.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (tab in template.tabs) {
                MaterialTabCell(
                    tab = tab,
                    selected = tab.contentId == template.activeContentId,
                    palette = palette,
                    onClick = { template.onTabSelected?.invoke(tab.contentId) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        template.header?.endActions?.forEach { end ->
            TemplateHeaderActionPill(action = end, palette = palette)
        }
    }
}

@Composable
private fun MaterialTabCell(
    tab: HostUiTab,
    selected: Boolean,
    palette: CarTemplatePalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val alpha = if (selected) 1f else TAB_INACTIVE_ALPHA
    val label = tab.title ?: tab.contentId
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(vertical = 6.dp)
                .semantics { this.selected = selected },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Box(
            modifier =
                Modifier
                    .size(width = CarTemplateDimens.TabIndicatorWidth, height = CarTemplateDimens.TabIndicatorHeight)
                    .clip(CarTemplateDimens.PillShape)
                    .background(if (selected) palette.tabIndicator else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            val icon = tab.icon
            if (icon != null) {
                ArtworkTile(
                    icon = icon,
                    modifier = Modifier.size(CarTemplateDimens.TabIconSize).alpha(alpha),
                    shape = CircleShape,
                    palette = palette,
                    crop = false,
                )
            } else {
                Box(Modifier.size(8.dp).clip(CircleShape).background(palette.primaryText.copy(alpha = alpha)))
            }
        }
        Text(
            text = label,
            fontSize = CarTemplateDimens.TabLabelSize,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = palette.primaryText.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MediaPlaybackRenderer(
    template: HostTemplate.MediaPlayback,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    val bgBrush =
        Brush.verticalGradient(
            listOf(
                palette.accent.copy(alpha = if (palette.dark) 0.14f else 0.08f),
                palette.surface,
            ),
        )
    Column(modifier.fillMaxSize().background(bgBrush)) {
        if (template.header != null) {
            TemplateHeaderBar(template.header, template.title, palette, appIcon)
        }
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 32.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    text = template.title ?: "Now playing",
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                // No transport callbacks exist on MediaPlayback (the host session
                // owns playback): display-only glyphs, not buttons (NoDeadClick).
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(shape = CircleShape, color = palette.surfaceElevated, modifier = Modifier.size(52.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            IconSkipPrevious(modifier = Modifier.size(28.dp), tint = palette.secondaryText)
                        }
                    }
                    Surface(shape = CarTemplateDimens.PillShape, color = palette.accent) {
                        Row(
                            modifier = Modifier.padding(horizontal = 26.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconPlay(modifier = Modifier.size(24.dp), tint = palette.onAccent)
                            Text(
                                text = "Play",
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.onAccent,
                            )
                        }
                    }
                    Surface(shape = CircleShape, color = palette.surfaceElevated, modifier = Modifier.size(52.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            IconSkipNext(modifier = Modifier.size(28.dp), tint = palette.secondaryText)
                        }
                    }
                }
                if (template.loading) TemplateLoadingRow()
            }
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = palette.surfaceElevated,
                border = BorderStroke(1.dp, palette.divider),
                shadowElevation = 8.dp,
                modifier = Modifier.size(MEDIA_ARTWORK_DP.dp),
            ) {
                ArtworkTile(
                    icon = template.image,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(18.dp),
                    palette = palette,
                )
            }
        }
    }
}

@Composable
private fun SignInRenderer(
    template: HostTemplate.SignIn,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        TemplateHeaderBar(
            header = template.header,
            fallbackTitle = template.title,
            palette = palette,
            appIcon = appIcon,
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = CarTemplateDimens.HorizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            template.message?.let { msg ->
                Text(text = msg, fontSize = 21.sp, lineHeight = 28.sp, color = palette.primaryText)
            }
            template.signInMethod?.let { SignInMethodBlock(it, palette) }
            template.additionalText?.let { extra ->
                Text(text = extra, fontSize = 17.sp, color = palette.secondaryText)
            }
            if (template.loading) TemplateLoadingRow()
        }
        if (template.actions.isNotEmpty()) {
            TemplateActionPillRow(
                actions = template.actions,
                palette = palette,
                modifier = Modifier.padding(horizontal = CarTemplateDimens.HorizontalPadding, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun SignInMethodBlock(
    method: HostSignInMethod,
    palette: CarTemplatePalette,
) {
    when (method) {
        is HostSignInMethod.Pin ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surfaceElevated,
            ) {
                Text(
                    text = method.pinCode,
                    fontSize = 36.sp,
                    letterSpacing = 6.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
                )
            }
        is HostSignInMethod.QrCode ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = palette.surfaceElevated,
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Sign in on phone",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.accent,
                    )
                    Text(
                        text = method.uri,
                        fontSize = 17.sp,
                        color = palette.primaryText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        is HostSignInMethod.Provider ->
            method.action?.let { action ->
                TemplateActionPillRow(actions = listOf(action.copy(isPrimary = true)), palette = palette)
            }
        is HostSignInMethod.Input -> SignInInputField(method)
    }
}

@Composable
private fun SignInInputField(method: HostSignInMethod.Input) {
    var value by remember(method.defaultValue) { mutableStateOf(method.defaultValue) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                value = it
                method.onInputChanged?.invoke(it)
            },
            label = { Text(method.hint ?: "Enter value", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            visualTransformation =
                if (method.isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { method.onInputSubmitted?.invoke(value) }),
            modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp),
        )
        method.errorMessage?.let { err ->
            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun InCallRenderer(
    template: HostTemplate.InCall,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().padding(CarTemplateDimens.HorizontalPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        ArtworkTile(null, Modifier.size(112.dp), CircleShape, palette = palette)
        template.title?.let { title ->
            Text(
                text = title,
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        for (line in template.texts) {
            Text(
                text = line,
                fontSize = 20.sp,
                color = palette.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (template.loading) TemplateLoadingRow()
        TemplateActionPillRow(actions = template.actions, palette = palette)
    }
}

@Composable
private fun KeypadRenderer(
    template: HostTemplate.Keypad,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    var text by remember(template.phoneNumber) { mutableStateOf(template.phoneNumber) }
    Column(
        modifier.fillMaxSize().padding(CarTemplateDimens.HorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        template.title?.let { title ->
            TemplateHeaderBar(header = null, fallbackTitle = title, palette = palette)
        }
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                template.onNumberChanged?.invoke(it)
            },
            label = { Text("Number", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Phone,
                    imeAction = ImeAction.Done,
                ),
            modifier = Modifier.fillMaxWidth(),
        )
        template.onPrimaryAction?.let { primary ->
            TemplateActionPillRow(
                actions =
                    listOf(
                        HostUiAction(title = template.primaryTitle ?: "Call", isPrimary = true, onClick = primary),
                    ),
                palette = palette,
            )
        }
    }
}

@Composable
private fun LoadingRenderer() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

// ── Shared Composition Helpers ──────────────────────────────────────────────

@Composable
private fun RenderInner(
    content: HostTemplate?,
    mapContent: @Composable (Modifier) -> Unit,
    loading: Boolean,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier,
) {
    when (content) {
        is HostTemplate.TemplateList -> ListRenderer(content, palette, appIcon, modifier)
        is HostTemplate.Grid -> GridRenderer(content, palette, appIcon, modifier)
        is HostTemplate.Pane -> PaneRenderer(content, palette, appIcon, modifier)
        is HostTemplate.Message -> MessageRenderer(content, palette, appIcon, modifier)
        is HostTemplate.Search -> SearchRenderer(content, palette, appIcon, modifier)
        is HostTemplate.Navigation -> NavigationRenderer(content, mapContent, palette, modifier)
        is HostTemplate.PlaceList -> PlaceListRenderer(content, mapContent, palette, appIcon, modifier)
        is HostTemplate.SignIn -> SignInRenderer(content, palette, appIcon, modifier)
        is HostTemplate.MediaPlayback -> MediaPlaybackRenderer(content, palette, appIcon, modifier)
        null ->
            if (loading) {
                Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        else -> Unit
    }
}

@Composable
private fun TemplateListBody(
    title: String?,
    header: HostUiHeader?,
    sections: List<HostUiSection>,
    loading: Boolean,
    headerTrailingActions: List<HostUiAction>,
    bottomActions: List<HostUiAction>,
    palette: CarTemplatePalette,
    appIcon: Drawable?,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    Column(modifier.fillMaxSize()) {
        if (header != null || title != null || headerTrailingActions.isNotEmpty()) {
            TemplateHeaderBar(
                header = header,
                fallbackTitle = title,
                palette = palette,
                appIcon = appIcon,
                trailingActions = headerTrailingActions,
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                templateSections(sections, palette)
                if (loading) item { TemplateLoadingRow() }
            }
            TemplateListScrollbar(listState, palette, Modifier.align(Alignment.CenterEnd))
        }
        if (bottomActions.isNotEmpty()) {
            HorizontalDivider(thickness = 1.dp, color = palette.divider)
            TemplateActionPillRow(
                actions = bottomActions,
                palette = palette,
                modifier = Modifier.padding(horizontal = CarTemplateDimens.HorizontalPadding, vertical = 14.dp),
            )
        }
    }
}

private fun LazyListScope.templateSections(
    sections: List<HostUiSection>,
    palette: CarTemplatePalette,
) {
    for (section in sections) {
        section.header?.takeIf { it.isNotBlank() }?.let { h ->
            item { TemplateSectionHeader(h, palette) }
        }
        when {
            section.chips -> item { TemplateChipStrip(section.rows, palette) }
            section.grid ->
                gridRows(
                    tiles = section.rows.map { Tile(it.image, it.title, it.texts.firstOrNull(), false, it.onClick) },
                    columns = DEFAULT_SECTION_GRID_COLUMNS,
                    palette = palette,
                    horizontalInset = true,
                )
            else ->
                itemsIndexed(items = section.rows, key = { index, row -> "${row.title}#$index" }) { index, row ->
                    TemplateListRow(row = row, palette = palette, showDivider = index < section.rows.lastIndex)
                }
        }
    }
}

/** Emits chunked rows of grid tiles as plain [LazyColumn] items (no nested scroll). */
private fun LazyListScope.gridRows(
    tiles: List<Tile>,
    columns: Int,
    palette: CarTemplatePalette,
    horizontalInset: Boolean = false,
) {
    tiles.chunked(columns).forEach { chunk ->
        item {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .let { base ->
                            if (horizontalInset) {
                                base.padding(
                                    start = CarTemplateDimens.HorizontalPadding,
                                    end = CarTemplateDimens.ScrollbarLaneEndPadding,
                                    top = 8.dp,
                                    bottom = 8.dp,
                                )
                            } else {
                                base
                            }
                        },
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                for (tile in chunk) TileCell(tile, palette, Modifier.weight(1f))
                repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A Coolwalk Material grid tile (`material_grid_item_view.xml`): `84dp` artwork over centered title + subtitle. */
@Composable
private fun TileCell(
    tile: Tile,
    palette: CarTemplatePalette,
    modifier: Modifier = Modifier,
) {
    val click = tile.onClick
    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .let { if (click != null) it.clickable(role = Role.Button, onClick = click) else it }
                .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.size(CarTemplateDimens.GridTileImageSize),
            contentAlignment = Alignment.Center,
        ) {
            ArtworkTile(
                icon = tile.image,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(16.dp),
                palette = palette,
            )
            if (tile.loading) CircularProgressIndicator(Modifier.size(32.dp))
        }
        Text(
            text = tile.title,
            fontSize = CarTemplateDimens.GridTitleSize,
            fontWeight = FontWeight.Medium,
            color = palette.primaryText,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        tile.subtitle?.let { sub ->
            Text(
                text = sub,
                fontSize = CarTemplateDimens.GridSubtitleSize,
                color = palette.secondaryText,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Flattened tile descriptor shared by the Grid template and grid sections. */
private data class Tile(
    val image: IconCompat?,
    val title: String,
    val subtitle: String?,
    val loading: Boolean,
    val onClick: (() -> Unit)?,
)

private const val DEFAULT_SECTION_GRID_COLUMNS = 4
private const val MEDIA_ARTWORK_DP = 188
private const val TAB_INACTIVE_ALPHA = 0.56f
private val WIDE_GRID_BREAKPOINT = 600.dp
