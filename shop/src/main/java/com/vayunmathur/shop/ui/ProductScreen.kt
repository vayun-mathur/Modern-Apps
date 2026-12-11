package com.vayunmathur.shop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.ErrorState
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.rememberMessenger
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.message
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.network.ShopBackend
import com.vayunmathur.shop.network.ShopBackendException
import com.vayunmathur.shop.network.ShopHttpBackend
import com.vayunmathur.shop.platform.AppInit
import com.vayunmathur.shop.platform.ShopViewModel
import kotlinx.coroutines.CancellationException
import com.vayunmathur.library.ui.R as UiR

private const val PRODUCT_TAG = "ProductScreen"

/** Search snapshots paint immediately, but only a live, exact-variant refresh permits purchase. */
@Composable
@Suppress("TooGenericExceptionCaught") // Refresh failures all show the same retry message.
fun ProductScreen(
    viewModel: ShopViewModel,
    variantId: String,
    platformId: String,
    shopDomain: String,
    onBack: () -> Unit,
    onPayInApp: (platformId: String, shopDomain: String) -> Unit,
) {
    val backend: ShopBackend = ShopHttpBackend
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val messenger = rememberMessenger()
    // Captured at composition: refresh failures are set inside LaunchedEffect.
    val domainMissingMessage = stringResource(R.string.product_domain_missing)
    val variantMissingMessage = stringResource(R.string.product_variant_missing)
    val refreshFailedMessage = stringResource(R.string.product_refresh_failed)
    val addedToCartMessage = stringResource(R.string.added_to_cart)
    var product by remember(variantId, platformId, shopDomain) {
        mutableStateOf(
            (viewModel.results + viewModel.linkedProducts).firstOrNull { candidate ->
                candidate.platformId == platformId &&
                    candidate.variants.any {
                        it.id == variantId && (candidate.shopDomain == shopDomain || it.shopDomain == shopDomain)
                    }
            },
        )
    }
    var selectedVariant by rememberSaveable(variantId, platformId, shopDomain) { mutableStateOf(variantId) }
    var quantity by rememberSaveable(variantId, platformId, shopDomain) { mutableIntStateOf(1) }
    var retry by remember(variantId, platformId, shopDomain) { mutableIntStateOf(0) }
    var refreshing by remember(variantId, platformId, shopDomain) { mutableStateOf(true) }
    var activeKey by remember(variantId, platformId, shopDomain) { mutableStateOf<Pair<String, String>?>(null) }
    var verifiedKey by remember(variantId, platformId, shopDomain) { mutableStateOf<Pair<String, String>?>(null) }
    var failure by remember(variantId, platformId, shopDomain) { mutableStateOf<String?>(null) }
    val selected = product?.variants?.firstOrNull { it.id == selectedVariant }
    val publisherDomain =
        selected?.shopDomain?.takeIf { it.isNotBlank() }
            ?: product?.shopDomain?.takeIf { it.isNotBlank() }
            ?: shopDomain
    val refreshKey = selectedVariant to publisherDomain
    val loading = refreshing || activeKey != refreshKey

    LaunchedEffect(variantId, platformId, refreshKey, retry) {
        activeKey = refreshKey
        refreshing = true
        verifiedKey = null
        failure = null
        val snapshot = product
        val publisherName =
            selected?.storeName?.takeIf { it.isNotBlank() }
                ?: snapshot?.takeIf { it.shopDomain == publisherDomain }?.storeName.orEmpty()
        try {
            if (publisherDomain.isBlank()) {
                failure = domainMissingMessage
            } else {
                AppInit.awaitReady()
                backend
                    .getProduct(
                        publisherDomain,
                        snapshot?.id?.takeIf { it.isNotBlank() } ?: selectedVariant,
                        selectedVariant,
                        snapshot?.title,
                        selected?.selectedOptions.orEmpty(),
                    ).fold(
                        onSuccess = { live ->
                            if (live.variants.none { it.id == selectedVariant }) {
                                failure = variantMissingMessage
                            } else {
                                // Detail responses can narrow to one option. Other choices stay unverified until selected.
                                val choices =
                                    snapshot
                                        ?.variants
                                        ?.map { previous ->
                                            live.variants.firstOrNull { it.id == previous.id }?.let { refreshed ->
                                                refreshed.copy(
                                                    storeName = refreshed.storeName.ifBlank { previous.storeName },
                                                    shopDomain = refreshed.shopDomain.ifBlank { previous.shopDomain },
                                                    selectedOptions =
                                                        refreshed.selectedOptions.ifEmpty {
                                                            previous.selectedOptions
                                                        },
                                                )
                                            } ?: previous
                                        }.orEmpty()
                                val extraVariants =
                                    live.variants.filter { fresh ->
                                        choices.none { it.id == fresh.id }
                                    }
                                product =
                                    live.copy(
                                        storeName = live.storeName.ifBlank { publisherName },
                                        variants = choices + extraVariants,
                                    )
                                verifiedKey = refreshKey
                            }
                        },
                        onFailure = { error ->
                            if (error is CancellationException) throw error
                            Log.status(PRODUCT_TAG, "product refresh failed: ${error::class.simpleName}")
                            failure = (error as? ShopBackendException)?.error?.message()
                                ?: refreshFailedMessage
                        },
                    )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.status(PRODUCT_TAG, "product refresh failed: ${error::class.simpleName}")
            failure = (error as? ShopBackendException)?.error?.message()
                ?: refreshFailedMessage
        } finally {
            refreshing = false
        }
    }

    val verified = !loading && verifiedKey == refreshKey
    val canAdd = verified && product?.checkoutEligible == true && selected?.available == true

    /** Returns the (platformId, shopDomain) the line was added under, or null. */
    val addToCart: () -> Pair<String, String>? = add@{
        val current = product
        val liveVariant = current?.variants?.firstOrNull { it.id == selectedVariant }
        if (!canAdd || current == null || liveVariant == null) return@add null
        val targetDomain = liveVariant.shopDomain.takeIf { it.isNotBlank() } ?: current.shopDomain
        val cartProduct = current.copy(shopDomain = targetDomain)
        viewModel.addToCart(cartProduct, selectedVariant, quantity, context)
        cartProduct.platformId to cartProduct.shopDomain
    }
    AppScaffold(
        title = product?.title ?: stringResource(R.string.app_name),
        onNavigateBack = onBack,
        isRefreshing = loading,
        refreshEnabled = false,
    ) { padding ->
        val current = product
        if (current == null) {
            if (loading) {
                Box(Modifier.fillMaxSize().padding(padding).padding(16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.product_checking),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            } else {
                ErrorState(
                    title = failure ?: stringResource(R.string.product_unavailable),
                    modifier = Modifier.fillMaxSize().padding(padding),
                    retryLabel = stringResource(UiR.string.retry),
                    onRetry = { retry += 1 },
                )
            }
        } else {
            ProductDetailContent(
                product = current,
                selectedVariantId = selectedVariant,
                quantity = quantity,
                loading = loading,
                verified = verified,
                failure = failure,
                onSelectVariant = { selectedVariant = it },
                onQuantityChange = { quantity = it },
                onRetry = { retry += 1 },
                onAddToCart = {
                    if (canAdd) {
                        addToCart()
                        messenger.show(addedToCartMessage)
                    }
                },
                onBuyNow = {
                    addToCart()?.let { (store, shop) ->
                        viewModel.checkoutStore(
                            store,
                            shop,
                            context,
                            dark,
                            onReady = { onPayInApp(store, shop) },
                            onError = messenger::show,
                        )
                    }
                },
                onOpenUrl = { url -> MerchantUrls.httpsUrl(url)?.let { openContinueUrl(context, it) } },
                modifier = Modifier.fillMaxSize().padding(padding),
                startingCheckout = viewModel.startingCheckout != null,
            )
        }
    }
}
