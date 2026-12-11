package com.vayunmathur.web.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconNavigation
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.web.R
import com.vayunmathur.web.data.InstalledSite
import com.vayunmathur.web.platform.BrowserUtils

/**
 * Stateless installed-sites (PWA) body. Split out of the installed-sites
 * page so screenshot captures render it from literal sites.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstalledSitesContent(
    installed: List<InstalledSite>,
    onNavigateBack: () -> Unit,
    hasLoaded: Boolean = true,
    onOpenSite: (InstalledSite) -> Unit = {},
    onRemoveSite: (InstalledSite) -> Unit = {},
) {
    val expanded = isExpandedWidth()
    AppScaffold(
        title = stringResource(R.string.installed_apps),
        isRefreshing = !hasLoaded,
        refreshEnabled = false,
        navigationIcon = { IconNavigation(onNavigateBack) },
    ) { paddingValues ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(paddingValues),
            maxWidth = if (expanded) 960.dp else 720.dp,
        ) {
            if (!hasLoaded && installed.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else if (installed.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.no_installed_apps),
                    message = stringResource(R.string.open_a_site_and_tap_menu_install_app_add),
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (expanded) {
                LazyVerticalGrid(
                    columns = adaptiveGridCells(320.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    gridItems(installed, key = { it.id }) { site ->
                        InstalledSiteCard(site = site, onOpenSite = onOpenSite, onRemoveSite = onRemoveSite)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(installed, key = { it.id }) { site ->
                        InstalledSiteCard(site = site, onOpenSite = onOpenSite, onRemoveSite = onRemoveSite)
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledSiteCard(
    site: InstalledSite,
    onOpenSite: (InstalledSite) -> Unit,
    onRemoveSite: (InstalledSite) -> Unit,
) {
    val removeDesc = stringResource(R.string.remove_installed_app, site.title)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpenSite(site) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(40.dp)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(site.title.take(1).uppercase().ifBlank { "W" }, style = MaterialTheme.typography.titleSmall)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(site.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(BrowserUtils.prettyUrl(site.url), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(
                onClick = { onRemoveSite(site) },
                modifier = Modifier.semantics { contentDescription = removeDesc },
            ) { IconClose() }
        }
    }
}
