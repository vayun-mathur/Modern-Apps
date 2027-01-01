package com.vayunmathur.fooddelivery.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.FulfillmentMode
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.network.FoodCheckoutLineItemRequest
import com.vayunmathur.fooddelivery.network.FoodCheckoutSession
import com.vayunmathur.fooddelivery.network.FoodCheckoutSessionRequest
import com.vayunmathur.fooddelivery.network.FoodModificationInput
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.notifications.OrderTrackingService
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.fooddelivery.platform.BrowserHandoff
import com.vayunmathur.library.ui.AppScaffold
import kotlinx.coroutines.launch

@Composable
fun CheckoutScreen(
    items: List<CartItem>,
    onBack: () -> Unit,
    onViewOrders: () -> Unit,
    onSessionCreated: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var fulfillmentMode by rememberSaveable { mutableStateOf(FulfillmentMode.DELIVERY) }
    var scheduledAt by rememberSaveable { mutableStateOf("") }
    var addresses by remember { mutableStateOf<List<SavedAddress>>(emptyList()) }
    var addressesLoaded by remember { mutableStateOf(false) }
    var selectedAddress by remember { mutableStateOf<SavedAddress?>(null) }

    // Keep the snapshot of items visible even after the cart clears upon session creation.
    var checkoutItems by remember { mutableStateOf(items.toList()) }
    LaunchedEffect(items) {
        if (items.isNotEmpty()) checkoutItems = items.toList()
    }

    var session by remember { mutableStateOf<FoodCheckoutSession?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    CheckoutNotificationPermissionEffect(session != null)

    LaunchedEffect(Unit) {
        val all = AddressStore.getAll(context)
        addresses = all
        selectedAddress = all.firstOrNull { it.isDefault } ?: all.firstOrNull()
        addressesLoaded = true
    }

    val launchContinueUrl: (String) -> Unit = { url ->
        BrowserHandoff.openExternalHttps(context = context, url = url)
    }

    val startHostedCheckout: () -> Unit = {
        val activeItems = checkoutItems
        val establishmentId = activeItems.firstOrNull()?.establishmentId.orEmpty()
        if (activeItems.isNotEmpty() && establishmentId.isNotBlank() && !submitting) {
            scope.launch {
                submitting = true
                errorMessage = null
                AppInit.awaitReady()
                val req =
                    FoodCheckoutSessionRequest(
                        establishmentId = establishmentId,
                        fulfillmentMode = fulfillmentMode.wireValue,
                        scheduledAt = scheduledAt.trim().ifBlank { null },
                        existingSessionId = session?.sessionId?.ifBlank { null },
                        lineItems =
                            activeItems.map { line ->
                                FoodCheckoutLineItemRequest(
                                    dishId = line.dish.id,
                                    quantity = line.quantity,
                                    modifications =
                                        line.selectedModifiers.map { mod ->
                                            FoodModificationInput(
                                                id = mod.optionId,
                                                quantity = mod.quantity,
                                                groupId = mod.groupId.ifBlank { null },
                                            )
                                        },
                                    note = line.note.trim().ifBlank { null },
                                )
                            },
                    )
                foodBackend()
                    .createCheckoutSession(req)
                    .onSuccess { created ->
                        session = created
                        OrderStore.recordSession(context, created)
                        OrderTrackingService.start(context, created.sessionId)
                        onSessionCreated()
                        if (created.continueUrl.isNotBlank()) {
                            launchContinueUrl(created.continueUrl)
                        }
                    }.onFailure { err ->
                        errorMessage = err.message
                    }
                submitting = false
            }
        }
    }

    AppScaffold(
        title = stringResource(R.string.checkout),
        onNavigateBack = onBack,
        isRefreshing = submitting,
        refreshEnabled = false,
    ) { padding ->
        CheckoutBody(
            items = checkoutItems,
            fulfillmentMode = fulfillmentMode,
            onFulfillmentChange = { fulfillmentMode = it },
            scheduledAt = scheduledAt,
            onScheduledAtChange = { scheduledAt = it },
            addresses = addresses,
            addressesLoaded = addressesLoaded,
            selectedAddress = selectedAddress,
            onAddressSelect = { selectedAddress = it },
            session = session,
            submitting = submitting,
            errorMessage = errorMessage,
            onCreateCheckout = startHostedCheckout,
            onContinueCheckout = { session?.continueUrl?.let(launchContinueUrl) },
            onViewOrders = onViewOrders,
            contentPadding = padding,
        )
    }
}
