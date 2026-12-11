package com.vayunmathur.shop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.paneContentMargin
import com.vayunmathur.shop.R
import com.vayunmathur.shop.data.ProductImage
import com.vayunmathur.shop.data.ProductVariant
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.domain.MerchantUrls
import com.vayunmathur.shop.domain.MoneyFormat
import com.vayunmathur.library.ui.R as UiR

/** Stateless content shared with metadata fixtures; all effects belong to [ProductScreen]. */
@Composable
internal fun ProductDetailContent(
    product: UcpProduct,
    selectedVariantId: String,
    quantity: Int,
    loading: Boolean,
    verified: Boolean,
    failure: String?,
    onSelectVariant: (String) -> Unit,
    onQuantityChange: (Int) -> Unit,
    onRetry: () -> Unit,
    onAddToCart: () -> Unit,
    onBuyNow: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    startingCheckout: Boolean = false,
) {
    val variant = product.variants.firstOrNull { it.id == selectedVariantId }
    val storeDomain = variant?.shopDomain?.takeIf { it.isNotBlank() } ?: product.shopDomain
    val storeName =
        variant?.storeName?.takeIf { it.isNotBlank() }
            ?: product.storeName.takeIf { storeDomain == product.shopDomain }.orEmpty()
    val canAdd = verified && !loading && product.checkoutEligible && variant?.available == true
    val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val description =
        remember(product.descriptionHtml, product.description) {
            // Native conversion also handles merchants that put HTML fragments in the plain field.
            AnnotatedString.fromHtml(
                product.descriptionHtml.ifBlank { product.description },
                linkInteractionListener =
                    LinkInteractionListener { link ->
                        (link as? LinkAnnotation.Url)?.url?.let { url ->
                            MerchantUrls.httpsUrl(url)?.let { latestOnOpenUrl(it) }
                        }
                    },
            )
        }
    val uniqueImages = remember(product.images) { product.images.distinctBy { it.url } }
    val horizontalMargin = paneContentMargin()
    val expanded = isExpandedWidth()
    BoxWithConstraints(modifier = modifier) {
        val sideBySide = expanded && maxWidth >= 600.dp && (uniqueImages.isNotEmpty() || description.isNotBlank())
        if (sideBySide) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = horizontalMargin),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (uniqueImages.isNotEmpty()) {
                        item { ProductGallery(uniqueImages, product.title, imageHeight = 360.dp) }
                    }
                    if (description.isNotBlank()) {
                        item {
                            DetailSection(stringResource(R.string.details_label)) {
                                Text(description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    item {
                        Card {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ProductStoreAndPrice(storeName, storeDomain, variant)
                                if (product.variants.size > 1) {
                                    DetailSection(stringResource(R.string.options_label)) {
                                        VariantPicker(product.variants, selectedVariantId, onSelectVariant)
                                    }
                                }
                                ProductQuantityRow(quantity, onQuantityChange)
                                ProductPurchaseActions(
                                    product = product,
                                    variant = variant,
                                    loading = loading,
                                    verified = verified,
                                    failure = failure,
                                    canAdd = canAdd,
                                    startingCheckout = startingCheckout,
                                    onRetry = onRetry,
                                    onAddToCart = onAddToCart,
                                    onBuyNow = onBuyNow,
                                    onOpenUrl = onOpenUrl,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            DesktopMaxWidthContainer {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = horizontalMargin, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (uniqueImages.isNotEmpty()) {
                        item { ProductGallery(uniqueImages, product.title, imageHeight = 280.dp) }
                    }
                    item {
                        DetailSection(stringResource(R.string.store_label)) {
                            Text(
                                storeName.ifBlank { storeDomain.ifBlank { stringResource(R.string.store_label) } },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    item {
                        DetailSection(stringResource(R.string.price_label)) {
                            Text(
                                variant?.price?.let { MoneyFormat.format(it) }
                                    ?: stringResource(R.string.select_option_price),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (product.variants.size > 1) {
                        item {
                            DetailSection(stringResource(R.string.options_label)) {
                                VariantPicker(product.variants, selectedVariantId, onSelectVariant)
                            }
                        }
                    }
                    item { ProductQuantityRow(quantity, onQuantityChange) }
                    item {
                        ProductPurchaseActions(
                            product = product,
                            variant = variant,
                            loading = loading,
                            verified = verified,
                            failure = failure,
                            canAdd = canAdd,
                            startingCheckout = startingCheckout,
                            onRetry = onRetry,
                            onAddToCart = onAddToCart,
                            onBuyNow = onBuyNow,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                    if (description.isNotBlank()) {
                        item {
                            DetailSection(stringResource(R.string.details_label)) {
                                Text(description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductGallery(
    images: List<ProductImage>,
    productTitle: String,
    imageHeight: Dp,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(images, key = { _, img -> img.url }) { index, image ->
            val alt =
                image.alt?.takeIf { it.isNotBlank() }
                    ?: if (images.size > 1) {
                        stringResource(R.string.product_image_description, productTitle, index + 1, images.size)
                    } else {
                        productTitle
                    }
            AsyncImage(
                model = image.url,
                contentDescription = null,
                modifier =
                    Modifier
                        .fillParentMaxWidth(if (images.size > 1) 0.85f else 1f)
                        .height(imageHeight)
                        .semantics {
                            contentDescription = alt
                            role = Role.Image
                        },
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun ProductStoreAndPrice(
    storeName: String,
    storeDomain: String,
    variant: ProductVariant?,
) {
    DetailSection(stringResource(R.string.store_label)) {
        Text(
            storeName.ifBlank { storeDomain.ifBlank { stringResource(R.string.store_label) } },
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    DetailSection(stringResource(R.string.price_label)) {
        Text(
            variant?.price?.let { MoneyFormat.format(it) } ?: stringResource(R.string.select_option_price),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun ProductPurchaseActions(
    product: UcpProduct,
    variant: ProductVariant?,
    loading: Boolean,
    verified: Boolean,
    failure: String?,
    canAdd: Boolean,
    startingCheckout: Boolean,
    onRetry: () -> Unit,
    onAddToCart: () -> Unit,
    onBuyNow: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val statusModifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        when {
            loading -> Text(stringResource(R.string.product_checking), modifier = statusModifier)
            !verified -> {
                Text(failure ?: stringResource(R.string.product_not_verified), modifier = statusModifier)
                Button(onClick = onRetry) { Text(stringResource(UiR.string.retry)) }
            }
            variant?.available != true ->
                Text(
                    stringResource(R.string.product_variant_out_of_stock),
                    modifier = statusModifier,
                )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAddToCart, enabled = canAdd, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.add_to_cart), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Button(onClick = onBuyNow, enabled = canAdd && !startingCheckout, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.buy_now), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val showMerchantLink =
            (!product.checkoutEligible || (!verified && !loading)) &&
                MerchantUrls.httpsUrl(product.url) != null
        if (showMerchantLink) {
            Button(onClick = { onOpenUrl(product.url) }) {
                Text(
                    stringResource(R.string.view_on_merchant_site),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
