package com.vayunmathur.shop.platform

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.shop.R
import com.vayunmathur.shop.Route
import com.vayunmathur.shop.data.CartLine
import com.vayunmathur.shop.data.CheckoutInputs
import com.vayunmathur.shop.data.CheckoutIntentStore
import com.vayunmathur.shop.data.EmbeddedCheckoutRequest
import com.vayunmathur.shop.data.ManualShipment
import com.vayunmathur.shop.data.Money
import com.vayunmathur.shop.data.NativeCheckoutState
import com.vayunmathur.shop.data.OrderStore
import com.vayunmathur.shop.data.PlacedOrder
import com.vayunmathur.shop.data.ProfileRepository
import com.vayunmathur.shop.data.ShopCartStore
import com.vayunmathur.shop.data.ShopProfile
import com.vayunmathur.shop.data.UcpProduct
import com.vayunmathur.shop.data.message
import com.vayunmathur.shop.domain.EmbeddedCheckout
import com.vayunmathur.shop.domain.ManualShipmentStatus
import com.vayunmathur.shop.domain.MerchantLink
import com.vayunmathur.shop.domain.MerchantLinks
import com.vayunmathur.shop.domain.NativeCheckoutCoordinator
import com.vayunmathur.shop.domain.OrderTrackingUpdates
import com.vayunmathur.shop.domain.ProfileCheckout
import com.vayunmathur.shop.domain.ShipmentCarrier
import com.vayunmathur.shop.network.ShopBackend
import com.vayunmathur.shop.network.ShopBackendException
import com.vayunmathur.shop.network.ShopHttpBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

private const val TAG = "ShopViewModel"
private const val MAX_QUANTITY = 99
private const val KEY_QUERY = "shop_search_query"
private const val KEY_SCOPE_DOMAIN = "shop_scope_domain"
private const val KEY_SCOPE_NAME = "shop_scope_name"

private fun Throwable.toBackendMessage(): String =
    (this as? ShopBackendException)?.error?.message() ?: "Couldn't reach the store. Try again."

/** Session catalog state plus persisted cart and pending checkout history. */
class ShopViewModel internal constructor(
    private val backend: ShopBackend,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    constructor(savedStateHandle: SavedStateHandle) : this(ShopHttpBackend, savedStateHandle)

    constructor(backend: ShopBackend = ShopHttpBackend) : this(backend, SavedStateHandle(emptyMap()))

    var query by mutableStateOf(savedStateHandle.get<String>(KEY_QUERY).orEmpty())
        private set
    var scopeDomain by mutableStateOf(savedStateHandle.get<String>(KEY_SCOPE_DOMAIN))
        private set
    var scopeName by mutableStateOf(savedStateHandle.get<String>(KEY_SCOPE_NAME))
        private set
    var focusSearchRequest by mutableIntStateOf(0)
        private set
    var refreshingTracking by mutableStateOf(false)
        private set

    /** Set after an order is placed so the UI can ask for the delivery-notification permission. */
    var notificationPermissionRequest by mutableIntStateOf(0)
        private set
    var linkedProducts by mutableStateOf<List<UcpProduct>>(emptyList())
        private set
    var launchLinkHandled = false

    /** Held in memory only: the URL carries a merchant session key. Never persisted to SavedState. */
    var embeddedCheckout by mutableStateOf<EmbeddedCheckoutRequest?>(null)
        private set
    var results by mutableStateOf<List<UcpProduct>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set

    /** Query the current [results]/[searchError] belong to; null until a search has run. */
    var searchedQuery by mutableStateOf<String?>(null)
        private set
    var cart by mutableStateOf<List<CartLine>>(emptyList())
        private set

    /** Store whose one-tap checkout is being prepared, as (platformId, shopDomain). */
    var startingCheckout by mutableStateOf<Pair<String, String>?>(null)
        private set
    var orders by mutableStateOf<List<PlacedOrder>>(emptyList())
        private set
    var profile by mutableStateOf<ShopProfile?>(null)
        private set
    var profileLoaded by mutableStateOf(false)
        private set
    val profileComplete: Boolean get() = profile?.validationError() == null && profile != null
    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial local profile, cart, and order state hydrate. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()
    private var cartLoaded = false
    private var ordersLoaded = false
    private var profileRepository: ProfileRepository? = null

    /** App context for the coordinator's intent persistence; set by every entry point that has one. */
    private var intentContext: Context? = null
    private val nativeCheckout =
        NativeCheckoutCoordinator(
            intentSink = { record -> intentContext?.let { CheckoutIntentStore.save(it, record) } },
            intentDone = { p, s -> intentContext?.let { CheckoutIntentStore.clear(it, p, s) } },
        )
    private var openLinkJob: Job? = null

    /**
     * Monotonic search generation. Scope changes (dismissing the store chip, opening
     * another store's link) invalidate any in-flight search so late completions never
     * repopulate results for a store/query the user has already left.
     */
    private var searchGeneration = 0

    private val allStoresLoaded: Boolean get() = profileLoaded && cartLoaded && ordersLoaded

    private fun updateHasLoaded() {
        if (allStoresLoaded && !_hasLoaded.value) _hasLoaded.value = true
    }

    internal fun markProfileLoadedForTest(value: ShopProfile? = profile) {
        profile = value
        profileLoaded = true
        updateHasLoaded()
    }

    private fun launchHydration(
        onDone: () -> Unit,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SQLiteException) {
                Log.error(TAG, "local store hydration failed: ${error::class.simpleName}")
            } catch (error: IOException) {
                Log.error(TAG, "local store hydration failed: ${error::class.simpleName}")
            } catch (error: IllegalStateException) {
                Log.error(TAG, "local store hydration failed: ${error::class.simpleName}")
            } catch (error: SecurityException) {
                Log.error(TAG, "local store hydration failed: ${error::class.simpleName}")
            } finally {
                onDone()
                updateHasLoaded()
            }
        }
    }

    fun observeProfile(context: Context) {
        if (profileRepository != null) return
        intentContext = context.applicationContext
        val repository = ProfileRepository.get(context).also { profileRepository = it }
        launchHydration({ profileLoaded = true }) {
            repository.profile.collect { value ->
                profile = value
                profileLoaded = true
                updateHasLoaded()
            }
        }
    }

    fun saveProfile(value: ShopProfile) {
        val repository = profileRepository ?: return
        if (value.validationError() != null) return
        viewModelScope.launch {
            try {
                repository.save(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SQLiteException) {
                reportProfileSaveError(error)
            } catch (error: IOException) {
                reportProfileSaveError(error)
            } catch (error: IllegalStateException) {
                reportProfileSaveError(error)
            } catch (error: SecurityException) {
                reportProfileSaveError(error)
            }
        }
    }

    private fun reportProfileSaveError(error: Throwable) {
        Log.error(TAG, "profile save failed: ${error::class.simpleName}")
        intentContext?.let { AppMessages.show(it.getString(R.string.profile_save_failed)) }
    }

    fun checkoutInputs(state: NativeCheckoutState): CheckoutInputs? =
        profile?.takeIf { it.validationError() == null }?.let { ProfileCheckout.inputs(it, state) }

    /**
     * One tap: a fresh merchant session from the saved profile, then the merchant's checkout
     * embedded in the app. A rejected create still carries the merchant's handoff URL.
     */
    fun checkoutStore(
        platformId: String,
        shop: String,
        context: Context,
        dark: Boolean,
        onReady: () -> Unit,
        onError: (String) -> Unit,
    ) {
        if (startingCheckout != null) return
        val lines = cart.filter { it.platformId == platformId && it.shopDomain == shop }.toList()
        if (lines.isEmpty()) return
        startingCheckout = platformId to shop
        intentContext = context.applicationContext
        viewModelScope.launch {
            try {
                val outcome =
                    ShopCheckoutSession.prepare(
                        coordinator = nativeCheckout,
                        context = context,
                        platformId = platformId,
                        shop = shop,
                        lines = lines,
                        currentCart = { cart },
                        inputsFor = ::checkoutInputs,
                    )
                when (outcome) {
                    is CheckoutLaunchOutcome.Ready -> {
                        if (openEmbeddedCheckout(platformId, shop, outcome.continueUrl, dark)) {
                            onReady()
                        } else {
                            onError("Store didn't return a checkout. Try again.")
                        }
                    }
                    is CheckoutLaunchOutcome.Failed -> onError(outcome.message)
                }
                orders = OrderStore.getAll(context)
            } finally {
                startingCheckout = null
            }
        }
    }

    fun updateQuery(value: String) {
        query = value
        savedStateHandle[KEY_QUERY] = value
    }

    fun clearScope() {
        searchGeneration++
        searching = false
        scopeDomain = null
        scopeName = null
        savedStateHandle[KEY_SCOPE_DOMAIN] = null
        savedStateHandle[KEY_SCOPE_NAME] = null
        results = emptyList()
        searchedQuery = null
        searchError = null
        search()
    }

    /**
     * Opens a merchant web link: product pages in-app, anything else as a search scoped to that store.
     */
    fun openLink(
        url: String,
        navigate: (Route) -> Unit = {},
    ) {
        val link = MerchantLinks.parse(url) ?: return
        openLinkJob?.cancel()
        openLinkJob =
            viewModelScope.launch {
                AppInit.awaitReady()
                val merchant = backend.merchantFor(link.host).getOrNull()
                val domain = merchant?.domain?.takeIf { it.isNotBlank() } ?: link.host
                val name = merchant?.name?.takeIf { it.isNotBlank() } ?: domain
                when (link) {
                    is MerchantLink.Product ->
                        backend.getProductByHandle(domain, link.handle).fold(
                            onSuccess = { product ->
                                val variant = product.variants.firstOrNull()
                                if (variant == null) {
                                    scopedSearch(domain, name, link.handle.replace('-', ' '), navigate)
                                } else {
                                    linkedProducts = (linkedProducts + product).takeLast(LINKED_PRODUCT_LIMIT)
                                    val publisher = variant.shopDomain.ifBlank { product.shopDomain }
                                    navigate(Route.ProductDetail(variant.id, product.platformId, publisher))
                                }
                            },
                            onFailure = { scopedSearch(domain, name, link.handle.replace('-', ' '), navigate) },
                        )
                    is MerchantLink.Search -> scopedSearch(domain, name, link.query, navigate)
                    is MerchantLink.Merchant -> scopedSearch(domain, name, "", navigate)
                }
            }
    }

    private fun scopedSearch(
        domain: String,
        name: String,
        scopedQuery: String,
        navigate: (Route) -> Unit,
    ) {
        searchGeneration++
        searching = false
        scopeDomain = domain
        scopeName = name
        savedStateHandle[KEY_SCOPE_DOMAIN] = domain
        savedStateHandle[KEY_SCOPE_NAME] = name
        updateQuery(scopedQuery)
        results = emptyList()
        searchedQuery = null
        searchError = null
        navigate(Route.Search)
        focusSearchRequest++
        if (scopedQuery.isNotBlank()) search()
    }

    fun loadCart(context: Context) = launchHydration({ cartLoaded = true }) { cart = ShopCartStore.getAll(context) }

    fun loadOrders(context: Context) {
        intentContext = context.applicationContext
        viewModelScope.launch {
            try {
                orders = OrderStore.getAll(context)
            } finally {
                ordersLoaded = true
                updateHasLoaded()
            }
            OrderTrackingSync.schedule(context, orders)
            ShopCheckoutSession.reconcileInFlight(nativeCheckout, context)
        }
    }

    /** Deletes an in-progress Shop order or a manual tracked shipment. Completed Shop orders are kept. */
    fun deleteOrder(
        order: PlacedOrder,
        context: Context,
    ) {
        if (!order.isDeletable) return
        viewModelScope.launch {
            orders = OrderStore.remove(context, order)
            if (!order.isManualShipment) {
                ShopCheckoutSession.clearIfMatching(nativeCheckout, context, order)
            }
            OrderTrackingSync.schedule(context, orders)
        }
    }

    /** Creates or updates a user-tracked manual shipment in [OrderStore]. */
    fun saveManualShipment(
        context: Context,
        existingCheckoutId: String?,
        shipment: ManualShipment,
    ): Boolean {
        val cleanTitle = shipment.title.trim()
        val cleanTracking = shipment.trackingNumber.trim()
        val carrier = ShipmentCarrier.fromId(shipment.carrierId)
        val cleanCustomUrl =
            if (carrier == ShipmentCarrier.OTHER) shipment.customTrackingUrl.trim() else ""
        if (cleanTitle.isEmpty() || cleanTracking.isEmpty()) return false
        if (!ShipmentCarrier.isValidOptionalCustomUrl(cleanCustomUrl)) return false
        val status = ManualShipmentStatus.fromWire(shipment.status)
        val cleanSender = shipment.sender.trim()
        val cleanNotes = shipment.notes.trim()
        val normalized =
            ManualShipment(
                title = cleanTitle,
                sender = cleanSender,
                trackingNumber = cleanTracking,
                carrierId = carrier.id,
                status = status.wireValue,
                customTrackingUrl = cleanCustomUrl,
                notes = cleanNotes,
            )
        val id = existingCheckoutId?.takeIf { it.isNotBlank() } ?: "manual-${UUID.randomUUID()}"
        val order =
            PlacedOrder(
                checkoutId = id,
                placedAtMs = System.currentTimeMillis(),
                status = status.wireValue,
                platformId = MANUAL_PLATFORM_ID,
                shopDomain = "",
                storeName = cleanSender,
                manualShipment = normalized,
            )
        viewModelScope.launch {
            orders = OrderStore.upsertManual(context, order)
        }
        return true
    }

    /** Marks an existing manual tracked shipment as delivered in [OrderStore]. */
    fun markManualShipmentDelivered(
        order: PlacedOrder,
        context: Context,
    ) {
        if (!order.isManualShipment) return
        viewModelScope.launch {
            orders = OrderStore.markManualDelivered(context, order.checkoutId)
        }
    }

    fun refreshTracking(context: Context) {
        if (refreshingTracking) return
        refreshingTracking = true
        viewModelScope.launch {
            try {
                AppInit.awaitReady()
                orders = OrderTrackingSync.refresh(context, backend).orders
                OrderTrackingSync.schedule(context, orders)
            } finally {
                refreshingTracking = false
            }
        }
    }

    fun search() {
        val q = query.trim()
        if (q.isEmpty() || searching) return
        val shop = scopeDomain
        val generation = ++searchGeneration
        searching = true
        searchError = null
        searchedQuery = q
        results = emptyList()
        viewModelScope.launch {
            try {
                AppInit.awaitReady()
                if (generation != searchGeneration) return@launch
                backend.search(q, shop, limit = SEARCH_LIMIT).fold(
                    onSuccess = { if (generation == searchGeneration) results = it },
                    onFailure = { if (generation == searchGeneration) searchError = it.toBackendMessage() },
                )
            } finally {
                if (generation == searchGeneration) searching = false
            }
        }
    }

    fun addToCart(
        product: UcpProduct,
        variantId: String,
        quantity: Int,
        context: Context,
    ) {
        val variant = product.variants.firstOrNull { it.id == variantId } ?: return
        if (!variant.available || !product.checkoutEligible || quantity !in 1..MAX_QUANTITY) return
        val existing =
            cart.indexOfFirst {
                it.variantId == variantId &&
                    it.platformId == product.platformId &&
                    it.shopDomain == product.shopDomain
            }
        cart =
            if (existing >= 0) {
                cart.toMutableList().also {
                    val freshStoreName = variant.storeName.ifBlank { product.storeName }
                    it[existing] =
                        it[existing].copy(
                            unitPrice = variant.price,
                            quantity = (it[existing].quantity + quantity).coerceAtMost(MAX_QUANTITY),
                            storeName = freshStoreName.ifBlank { it[existing].storeName },
                        )
                }
            } else {
                cart +
                    CartLine(
                        variantId = variant.id,
                        productTitle = product.title,
                        variantTitle = variant.title,
                        unitPrice = variant.price,
                        platformId = product.platformId,
                        shopDomain = product.shopDomain,
                        quantity = quantity,
                        storeName = variant.storeName.ifBlank { product.storeName },
                    )
            }
        nativeCheckout.cartChanged(cart)
        ShopCartStore.save(context, cart)
    }

    fun removeLine(
        line: CartLine,
        context: Context,
    ) {
        cart =
            cart.filterNot {
                it.variantId == line.variantId &&
                    it.platformId == line.platformId &&
                    it.shopDomain == line.shopDomain
            }
        nativeCheckout.cartChanged(cart)
        ShopCartStore.save(context, cart)
    }

    fun dismissSearchError() {
        searchError = null
    }

    fun openEmbeddedCheckout(
        platformId: String,
        shop: String,
        continueUrl: String,
        dark: Boolean,
    ): Boolean {
        val url = EmbeddedCheckout.embeddedUrl(continueUrl, dark) ?: return false
        val storeName = cart.firstOrNull { it.platformId == platformId && it.shopDomain == shop }?.displayName ?: shop
        embeddedCheckout = EmbeddedCheckoutRequest(platformId, shop, storeName, url, continueUrl)
        return true
    }

    fun closeEmbeddedCheckout() {
        embeddedCheckout = null
    }

    /** The merchant's `ec.complete` is the only signal that an order was placed and paid. */
    fun embeddedCheckoutCompleted(
        orderId: String,
        permalinkUrl: String?,
        totalMinor: Long?,
        context: Context,
    ) {
        val request = embeddedCheckout ?: return
        val lines = cart.filter { it.platformId == request.platformId && it.shopDomain == request.shopDomain }
        val session =
            nativeCheckout.snapshot
                .firstOrNull { it.platformId == request.platformId && it.shopDomain == request.shopDomain }
                ?.checkout
        val sessionTotal = session?.totals?.total
        val currency =
            sessionTotal?.currency?.ifBlank { null }
                ?: lines.firstOrNull()?.unitPrice?.currency
                ?: "USD"
        val total =
            totalMinor
                ?: sessionTotal?.amount?.takeIf { it > 0L }
                ?: lines.sumOf { it.unitPrice.amount * it.quantity }
        val sessionId = session?.checkoutId
        val order =
            PlacedOrder(
                checkoutId = sessionId ?: orderId,
                placedAtMs = System.currentTimeMillis(),
                total = Money(total, currency),
                itemCount = lines.sumOf { it.quantity },
                continueUrl = permalinkUrl.orEmpty(),
                status = "completed",
                platformId = request.platformId,
                shopDomain = request.shopDomain,
                storeName = request.storeName,
                lines = lines.map { it.copy(imageUrl = "") },
                orderId = orderId,
                trackingToken = session?.trackingToken.orEmpty(),
            )
        cart = cart - lines.toSet()
        ShopCartStore.save(context, cart)
        intentContext = context.applicationContext
        viewModelScope.launch { CheckoutIntentStore.clear(context, request.platformId, request.shopDomain) }
        nativeCheckout.forget(request.platformId, request.shopDomain)
        nativeCheckout.cartChanged(cart)
        embeddedCheckout = null
        notificationPermissionRequest++
        viewModelScope.launch {
            orders = OrderStore.update(context) { OrderTrackingUpdates.complete(it, sessionId, order) }
            OrderTrackingSync.schedule(context, orders)
        }
    }

    private companion object {
        const val SEARCH_LIMIT = 40
        const val LINKED_PRODUCT_LIMIT = 20
        const val MANUAL_PLATFORM_ID = "manual"
    }
}
