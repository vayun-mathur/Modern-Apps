package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.InputChip
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.adaptiveGridCells
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.domain.MoneyFormat
import com.vayunmathur.shop.platform.LinkDefaults
import com.vayunmathur.shop.platform.ShopViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.vayunmathur.library.ui.R as UiR

/**
 * Full search: the query is matched to stores server-side, then searched across them.
 * Tapping a card opens the product detail for the first variant; the detail resolves the exact variant.
 */
@Composable
fun SearchScreen(
    viewModel: ShopViewModel,
    onProductClick: (variantId: String, platformId: String, shopDomain: String) -> Unit,
) {
    val context = LocalContext.current
    var showLinkPrompt by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(context, showLinkPrompt) {
        if (showLinkPrompt == null) {
            showLinkPrompt = withContext(Dispatchers.IO) { LinkDefaults.shouldPrompt(context) }
        }
    }
    SearchContent(
        query = viewModel.query,
        onQueryChange = viewModel::updateQuery,
        searching = viewModel.searching,
        results = viewModel.results,
        onSearch = viewModel::search,
        onProductClick = onProductClick,
        searchError = viewModel.searchError,
        searchedQuery = viewModel.searchedQuery,
        onRetry = viewModel::search,
        scopeName = viewModel.scopeName,
        onClearScope = viewModel::clearScope,
        focusRequest = viewModel.focusSearchRequest,
        linkPrompt =
            if (showLinkPrompt != true) {
                null
            } else {
                LinkPrompt(
                    onOpenSettings = {
                        LinkDefaults.openSettings(context)
                        showLinkPrompt = false
                    },
                    onDismiss = {
                        LinkDefaults.dismiss(context)
                        showLinkPrompt = false
                    },
                )
            },
    )
}

internal data class LinkPrompt(
    val onOpenSettings: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * The search page without ViewModel, so previews and screenshot tests can render it with
 * fixture data. Search stays explicit (IME action or search button, not per-keystroke): the
 * anonymous tier shares one IP pool and every keystroke would burn shared quota.
 */
@Composable
internal fun SearchContent(
    query: String,
    onQueryChange: (String) -> Unit,
    searching: Boolean,
    results: List<UcpProduct>,
    onSearch: () -> Unit,
    onProductClick: (variantId: String, platformId: String, shopDomain: String) -> Unit,
    modifier: Modifier = Modifier,
    scopeName: String? = null,
    onClearScope: () -> Unit = {},
    focusRequest: Int = 0,
    linkPrompt: LinkPrompt? = null,
    searchError: String? = null,
    searchedQuery: String? = null,
    onRetry: () -> Unit = onSearch,
) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val horizontalMargin = paneContentMargin()
    LaunchedEffect(focusRequest) { if (focusRequest > 0) focusRequester.requestFocus() }
    AppScaffold(
        modifier = modifier,
        title = "",
        isRefreshing = searching,
        refreshEnabled = false,
        search =
            ScaffoldSearch(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(UiR.string.search),
                modifier = Modifier.focusRequester(focusRequester),
                onSearch = {
                    if (!searching && query.isNotBlank()) {
                        focusManager.clearFocus()
                        onSearch()
                    }
                },
            ),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ExpandVisibility(visible = linkPrompt != null) {
                linkPrompt?.let { LinkPromptCard(it, horizontalMargin) }
            }
            ExpandVisibility(visible = scopeName != null) {
                scopeName?.let { name ->
                    val clearFilterDescription = stringResource(R.string.clear_store_filter, name)
                    InputChip(
                        selected = true,
                        onClick = onClearScope,
                        label = {
                            Text(
                                stringResource(R.string.results_from_store, name),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = { IconClose() },
                        modifier =
                            Modifier
                                .padding(horizontal = horizontalMargin)
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { contentDescription = clearFilterDescription },
                    )
                }
            }
            ProductResults(
                results = results,
                searching = searching,
                onProductClick = onProductClick,
                modifier = Modifier.weight(1f),
                searchError = searchError,
                searchedQuery = searchedQuery,
                onRetry = onRetry,
            )
        }
    }
}

@Composable
private fun LinkPromptCard(
    prompt: LinkPrompt,
    horizontalMargin: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalMargin, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.open_store_links_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.open_store_links_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = prompt.onDismiss) { Text(stringResource(R.string.not_now)) }
                    TextButton(onClick = prompt.onOpenSettings) { Text(stringResource(R.string.open_settings)) }
                }
            }
        }
    }
}

@Composable
private fun ProductResults(
    results: List<UcpProduct>,
    searching: Boolean,
    onProductClick: (variantId: String, platformId: String, shopDomain: String) -> Unit,
    modifier: Modifier = Modifier,
    searchError: String? = null,
    searchedQuery: String? = null,
    onRetry: () -> Unit = {},
) {
    // Guard empty branch while searching: scaffold refresh indicator renders over the empty area.
    if (searching) return
    // Stored error strings are already friendly (ShopViewModel.toBackendMessage):
    // render verbatim as the message, never re-mapped through friendlyError.
    if (searchError != null) {
        ErrorState(
            title = stringResource(R.string.search_failed),
            modifier = modifier,
            message = searchError,
            retryLabel = stringResource(UiR.string.retry),
            onRetry = onRetry,
        )
        return
    }
    if (results.isEmpty()) {
        if (searchedQuery != null) {
            EmptyState(
                title = stringResource(R.string.no_products_found),
                modifier = modifier,
                message = stringResource(R.string.no_products_for_query, searchedQuery),
            )
        } else {
            EmptyState(
                title = stringResource(R.string.search_initial_title),
                modifier = modifier,
                message = stringResource(R.string.check_connection_retry),
            )
        }
        return
    }
    val horizontalMargin = paneContentMargin()
    val minCellSize = if (isExpandedWidth()) 200.dp else 160.dp
    LazyVerticalGrid(
        columns = adaptiveGridCells(minCellSize = minCellSize),
        contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier,
    ) {
        items(results.distinctBy { it.gridKey }, key = { it.gridKey }) { product ->
            ProductCard(
                product = product,
                onClick = {
                    val variant = product.variants.firstOrNull() ?: return@ProductCard
                    onProductClick(variant.id, product.platformId, variant.shopDomain.ifBlank { product.shopDomain })
                },
            )
        }
    }
}

private val UcpProduct.gridKey: String get() = "$platformId|$shopDomain|$id"

@Composable
private fun ProductCard(
    product: UcpProduct,
    onClick: () -> Unit,
) {
    Card(onClick = onClick) {
        Column {
            val image = product.images.firstOrNull()?.url
            if (!image.isNullOrEmpty()) {
                // Decorative inside the clickable card so TalkBack doesn't announce the title twice.
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                    contentScale = ContentScale.Crop,
                )
            }
            Column(Modifier.padding(12.dp)) {
                Text(
                    text = product.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = MoneyFormat.formatRange(product.priceRange, product.priceRangeMax),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The card opens the first variant, so it is labelled with that
                // variant's seller (as on the product page), not the product-level
                // store, which for Global Catalog products is the catalog host's
                // name rather than the merchant that sells the tapped variant.
                val target = product.variants.firstOrNull()
                val storeDomain = target?.shopDomain?.takeIf { it.isNotBlank() } ?: product.shopDomain
                val storeName =
                    target?.storeName?.takeIf { it.isNotBlank() }
                        ?: product.storeName.takeIf { storeDomain == product.shopDomain }.orEmpty()
                storeName.ifBlank { storeDomain }.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
