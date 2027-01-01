package com.vayunmathur.appstore.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth

private const val DETAIL_LEFT_WEIGHT = 0.42f
private const val DETAIL_RIGHT_WEIGHT = 0.58f
private val DETAIL_EXPANDED_MAX_WIDTH = 1200.dp

/**
 * One app's page: what it is, what it looks like, and what installing it would mean.
 *
 * On compact/medium screens this is a single scrolling column in the order questions get
 * asked — header, install action, screenshots, facts, description, provenance, details.
 * On expanded (tablet/desktop) windows it splits into a balanced two-column layout:
 * identity, actions, facts, provenance and links on the left; screenshots, description,
 * release notes, chips and technical details on the right.
 *
 * Stateless so it can be rendered from a `@Preview` — see `src/screenshotTest`, which is
 * where the store listing images come from.
 */
@Composable
fun AppDetailScreen(
    state: AppDetailUiState,
    actions: AppDetailActions,
    onBack: () -> Unit = {},
    /** Opens the full-screen viewer at this index into `app.screenshots` (#918). */
    onOpenScreenshot: (Int) -> Unit = {},
    /** Pushes the uninstall confirmation dialog route for the shown app. */
    onOpenUninstallDialog: () -> Unit = {},
    initialDescriptionExpanded: Boolean = false,
) {
    val app = state.app ?: return
    val expanded = isExpandedWidth()

    AppScaffold(
        title = { Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        onNavigateBack = onBack,
        alignment = AppBarAlignment.Center,
        isRefreshing = state.isLoadingDetails,
        actions = {
            IconButton(onClick = { actions.shareApp(app) }) { IconShare() }
        },
    ) { padding ->
        if (expanded) {
            AppDetailExpandedBody(
                app = app,
                state = state,
                actions = actions,
                onOpenScreenshot = onOpenScreenshot,
                onOpenUninstallDialog = onOpenUninstallDialog,
                initialDescriptionExpanded = initialDescriptionExpanded,
                modifier = Modifier.padding(padding),
            )
        } else {
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AppDetailHeader(state)
                    AppInstallActions(state, actions, onUninstall = onOpenUninstallDialog)
                    AppWearSection(state, actions)
                    if (app.screenshots.isNotEmpty()) {
                        AppScreenshotStrip(app.screenshots, app.name, onOpen = onOpenScreenshot)
                    }
                    AppDetailFacts(app)
                    AppDetailDescription(app, initialExpanded = initialDescriptionExpanded)
                    AppDetailWhatsNew(app)
                    AppDetailChips(app)
                    AppTrustCard(app.source, state.verification, app.isExpandedProprietary)
                    AppDetailLinks(app, actions)
                    AppDetailDetails(app)
                }
            }
        }
    }
}

@Composable
private fun AppDetailExpandedBody(
    app: UnifiedApp,
    state: AppDetailUiState,
    actions: AppDetailActions,
    onOpenScreenshot: (Int) -> Unit,
    onOpenUninstallDialog: () -> Unit,
    initialDescriptionExpanded: Boolean,
    modifier: Modifier = Modifier,
) {
    DesktopMaxWidthContainer(modifier = modifier, maxWidth = DETAIL_EXPANDED_MAX_WIDTH) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                Modifier
                    .weight(DETAIL_LEFT_WEIGHT)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AppDetailHeader(state)
                AppInstallActions(state, actions, onUninstall = onOpenUninstallDialog)
                AppWearSection(state, actions)
                AppDetailFacts(app)
                AppTrustCard(app.source, state.verification, app.isExpandedProprietary)
                AppDetailLinks(app, actions)
            }
            Column(
                Modifier
                    .weight(DETAIL_RIGHT_WEIGHT)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (app.screenshots.isNotEmpty()) {
                    AppScreenshotStrip(app.screenshots, app.name, onOpen = onOpenScreenshot)
                }
                AppDetailDescription(app, initialExpanded = initialDescriptionExpanded)
                AppDetailWhatsNew(app)
                AppDetailChips(app)
                AppDetailDetails(app)
            }
        }
    }
}
