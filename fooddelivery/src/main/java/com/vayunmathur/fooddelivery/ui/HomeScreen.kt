package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodSearchRequest
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.sharedContainer
import com.vayunmathur.library.util.sharedText
import java.util.Locale

private const val HIGH_RATING_THRESHOLD = 4.5

@Composable
fun HomeScreen(
    onEstablishmentClick: (String) -> Unit,
    onOpenLocation: () -> Unit = {},
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    var selectedCuisine by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedDietary by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var highRatedOnly by rememberSaveable { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }

    var establishments by remember { mutableStateOf<List<FoodEstablishmentSummary>>(emptyList()) }
    var locationDisplay by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var noAddress by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(submittedQuery, selectedCuisine, selectedDietary, highRatedOnly, refreshNonce) {
        loading = true
        errorMessage = null
        AppInit.awaitReady()
        val defaultAddr = AddressStore.getDefault(context)
        val location = defaultAddr?.searchLocation.orEmpty()
        if (location.isBlank()) {
            establishments = emptyList()
            locationDisplay = ""
            noAddress = true
            loading = false
            return@LaunchedEffect
        }
        noAddress = false
        locationDisplay = defaultAddr?.shortSummary.orEmpty()
        foodBackend()
            .search(
                FoodSearchRequest(
                    query = submittedQuery.trim().ifBlank { null },
                    cuisine = selectedCuisine,
                    location = location,
                    dietaryOptions = selectedDietary.ifEmpty { null },
                    minRating = if (highRatedOnly) HIGH_RATING_THRESHOLD else null,
                    lat = defaultAddr?.takeIf { it.hasCoordinates }?.latitude,
                    lng = defaultAddr?.takeIf { it.hasCoordinates }?.longitude,
                ),
            ).onSuccess { response ->
                establishments = response.establishments
                if (response.locationDisplay.isNotBlank()) {
                    locationDisplay = response.locationDisplay
                }
            }.onFailure { err ->
                errorMessage = err.message
            }
        loading = false
    }

    HomeContent(
        establishments = establishments,
        query = query,
        onQueryChange = { query = it },
        onSearch = { submittedQuery = query.trim() },
        locationDisplay = locationDisplay,
        selectedCuisine = selectedCuisine,
        onCuisineSelect = { cuisine ->
            selectedCuisine = if (selectedCuisine == cuisine) null else cuisine
        },
        selectedDietary = selectedDietary,
        onDietaryToggle = { option ->
            selectedDietary =
                if (option in selectedDietary) selectedDietary - option else selectedDietary + option
        },
        highRatedOnly = highRatedOnly,
        onHighRatedToggle = { highRatedOnly = !highRatedOnly },
        loading = loading,
        noAddress = noAddress,
        errorMessage = errorMessage,
        onRefresh = { refreshNonce++ },
        onOpenLocation = onOpenLocation,
        onEstablishmentClick = onEstablishmentClick,
    )
}

@Composable
internal fun EstablishmentCard(
    establishment: FoodEstablishmentSummary,
    onClick: () -> Unit,
) {
    val image = establishment.imageUrl.orEmpty()
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column {
            if (image.isNotEmpty()) {
                AsyncImage(
                    model = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .sharedContainer("food-establishment-${establishment.id}"),
                )
            }
            Column(Modifier.padding(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            establishment.name,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.sharedText("food-establishment-name-${establishment.id}"),
                        )
                        val subtitle =
                            listOfNotNull(
                                establishment.cuisine.ifBlank { null },
                                establishment.priceLevel?.ifBlank { null },
                            ).joinToString(" · ")
                        if (subtitle.isNotEmpty()) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.sharedText("food-establishment-tags-${establishment.id}"),
                            )
                        }
                    }
                    val rating = establishment.rating
                    if (rating != null && rating > 0.0) {
                        val ratingText = "%.1f".format(Locale.US, rating)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier.semantics(mergeDescendants = true) {
                                    contentDescription = "Rated $ratingText stars"
                                },
                        ) {
                            IconStar(
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(2.dp))
                            Text(ratingText, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (!establishment.isOpen) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.closed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (establishment.deliveryEtaText.isNotBlank()) {
                        Text(
                            establishment.deliveryEtaText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    establishment.deliveryFeeCents?.let { fee ->
                        Text(
                            if (fee == 0L) {
                                stringResource(R.string.free_delivery)
                            } else {
                                stringResource(R.string.delivery_fee_label, MoneyFormat.formatCents(fee))
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
