package com.vayunmathur.fooddelivery.intents

import android.content.Context
import com.vayunmathur.fooddelivery.data.AddressStore
import com.vayunmathur.fooddelivery.data.CartItem
import com.vayunmathur.fooddelivery.data.CartStore
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStore
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.data.SelectedModifier
import com.vayunmathur.fooddelivery.data.toValidationRules
import com.vayunmathur.fooddelivery.domain.ModifierValidation
import com.vayunmathur.fooddelivery.network.FoodDish
import com.vayunmathur.fooddelivery.network.FoodEstablishmentMenuResponse
import com.vayunmathur.fooddelivery.network.FoodEstablishmentSummary
import com.vayunmathur.fooddelivery.network.FoodSearchRequest
import com.vayunmathur.fooddelivery.network.foodBackend
import com.vayunmathur.fooddelivery.platform.AppInit
import com.vayunmathur.library.intents.fooddelivery.CartData
import com.vayunmathur.library.intents.fooddelivery.CartItemData
import com.vayunmathur.library.intents.fooddelivery.FindRestaurants
import com.vayunmathur.library.intents.fooddelivery.GetMenu
import com.vayunmathur.library.intents.fooddelivery.MenuCategoryData
import com.vayunmathur.library.intents.fooddelivery.MenuData
import com.vayunmathur.library.intents.fooddelivery.MenuItemData
import com.vayunmathur.library.intents.fooddelivery.MenuModifierData
import com.vayunmathur.library.intents.fooddelivery.MenuModifierGroupData
import com.vayunmathur.library.intents.fooddelivery.OrderData
import com.vayunmathur.library.intents.fooddelivery.OrderSummaryData
import com.vayunmathur.library.intents.fooddelivery.PrepareOrder
import com.vayunmathur.library.intents.fooddelivery.RestaurantData
import com.vayunmathur.library.intents.fooddelivery.SetCart
import com.vayunmathur.library.intents.fooddelivery.SetCartItem
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val ASSISTANT_TAG = "FoodAssistantBackend"
private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0
private const val POSITIVE_INT_MASK = 0x7FFF_FFFF

private inline fun <T> safeBackendCall(
    op: String,
    block: () -> T,
): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (expected: Exception) {
        Log.error(ASSISTANT_TAG, "$op failed", expected)
        null
    }

/** Typed failure codes returned in `error` fields (never thrown across the wire). */
internal const val ERROR_INVALID_MERCHANT = "INVALID_MERCHANT"
internal const val ERROR_MERCHANT_NOT_FOUND = "MERCHANT_NOT_FOUND"
internal const val ERROR_MERCHANT_MISMATCH = "MERCHANT_MISMATCH"
internal const val ERROR_ITEM_NOT_FOUND = "ITEM_NOT_FOUND"
internal const val ERROR_ITEM_UNAVAILABLE = "ITEM_UNAVAILABLE"
internal const val ERROR_UNKNOWN_MODIFIER = "UNKNOWN_MODIFIER"
internal const val ERROR_MODIFIER_REQUIRED = "MODIFIER_REQUIRED"
internal const val ERROR_MODIFIER_SELECTIONS = "MODIFIER_SELECTIONS_OUT_OF_RANGE"
internal const val ERROR_INVALID_QUANTITY = "INVALID_QUANTITY"
internal const val ERROR_INVALID_TIP = "INVALID_TIP"
internal const val ERROR_UNKNOWN_ADDRESS = "UNKNOWN_ADDRESS"
internal const val ERROR_EMPTY_CART = "EMPTY_CART"

internal const val MIN_CART_QTY = 1
internal const val MAX_CART_QTY = 99
internal const val DEFAULT_RESTAURANT_LIMIT = 5
internal const val MAX_RESTAURANT_LIMIT = 50
internal const val CHECKOUT_DEEP_LINK = "fooddelivery://checkout"

/** Bidirectional cache mapping UCP string IDs onto legacy Int IPC IDs for cross-app callers. */
private val numericToWireId = ConcurrentHashMap<Int, String>()

internal fun stableNumericId(wireId: String): Int {
    if (wireId.isBlank()) return 0
    val direct = wireId.toIntOrNull()?.takeIf { it > 0 }
    val mapped =
        direct ?: ((wireId.hashCode() and POSITIVE_INT_MASK).takeIf { it > 0 } ?: 1)
    numericToWireId[mapped] = wireId
    return mapped
}

internal fun resolveWireId(numericId: Int): String = numericToWireId[numericId] ?: numericId.toString()

/**
 * Backend seam behind the fooddelivery assistant intents. Production delegates to
 * `FoodBackend`, [CartStore], [AddressStore], and [OrderStore]. Never calls
 * `createCheckoutSession`: hosted checkout handoff happens in-app via `fooddelivery://checkout`.
 */
internal interface FoodAssistantBackend {
    suspend fun warmUp(context: Context)

    suspend fun searchEstablishments(
        query: String?,
        lat: Double,
        lng: Double,
    ): List<FoodEstablishmentSummary>

    suspend fun getEstablishmentMenu(establishmentId: String): FoodEstablishmentMenuResponse?

    suspend fun getOrders(context: Context): List<FoodOrderRecord>

    suspend fun getCart(context: Context): List<CartItem>

    suspend fun saveCart(
        context: Context,
        items: List<CartItem>,
    )

    suspend fun getAddresses(context: Context): List<SavedAddress>
}

internal object RealFoodAssistantBackend : FoodAssistantBackend {
    override suspend fun warmUp(context: Context) {
        val appContext = runCatching { context.applicationContext }.getOrNull() ?: return
        AppInit.start(appContext)
        AppInit.awaitReady()
    }

    override suspend fun searchEstablishments(
        query: String?,
        lat: Double,
        lng: Double,
    ): List<FoodEstablishmentSummary> {
        val location = "%.5f,%.5f".format(Locale.US, lat, lng)
        return foodBackend()
            .search(FoodSearchRequest(query = query?.ifBlank { null }, location = location, lat = lat, lng = lng))
            .getOrNull()
            ?.establishments
            .orEmpty()
    }

    override suspend fun getEstablishmentMenu(establishmentId: String): FoodEstablishmentMenuResponse? {
        val menu = foodBackend().getEstablishment(establishmentId).getOrNull() ?: return null
        val hydratedCategories =
            menu.categories.map { category ->
                category.copy(
                    dishes =
                        category.dishes.map { dish ->
                            if (dish.hasModifiers && dish.modifierGroups.isEmpty()) {
                                val groups =
                                    foodBackend()
                                        .getDishModifiers(menu.establishment.id, dish.id)
                                        .getOrNull()
                                        ?.groups
                                        .orEmpty()
                                dish.copy(modifierGroups = groups)
                            } else {
                                dish
                            }
                        },
                )
            }
        return menu.copy(categories = hydratedCategories)
    }

    override suspend fun getOrders(context: Context): List<FoodOrderRecord> = OrderStore.getAll(context)

    override suspend fun getCart(context: Context): List<CartItem> = CartStore.getAll(context)

    override suspend fun saveCart(
        context: Context,
        items: List<CartItem>,
    ) {
        CartStore.saveNow(context, items)
    }

    override suspend fun getAddresses(context: Context): List<SavedAddress> = AddressStore.getAll(context)
}

internal var foodAssistantBackendForTest: FoodAssistantBackend? = null

internal fun foodAssistantBackend(): FoodAssistantBackend = foodAssistantBackendForTest ?: RealFoodAssistantBackend

// --- DTO mapping ---

internal fun FoodEstablishmentSummary.toRestaurantData(): RestaurantData =
    RestaurantData(
        id = stableNumericId(id),
        name = name,
        address = address,
        isOpen = isOpen,
        isDeliveryEnabled = supportsDelivery,
        isPickupEnabled = supportsPickup,
        rating = rating,
        totalRatings = reviewCount?.toInt(),
        distance = null,
        tags = cuisine.split(",").map { it.trim() }.filter { it.isNotEmpty() },
        imageUrl = imageUrl.orEmpty(),
    )

internal fun FoodEstablishmentMenuResponse.toMenuData(): MenuData {
    val allDishes = mutableListOf<MenuItemData>()
    val cats =
        categories.map { cat ->
            val dishIds =
                cat.dishes.map { dish ->
                    val dishId = stableNumericId(dish.id)
                    allDishes += dish.toMenuItemData(dishId, cat.title)
                    dishId
                }
            MenuCategoryData(id = stableNumericId(cat.id), name = cat.title, itemIds = dishIds)
        }
    return MenuData(
        merchantId = stableNumericId(establishment.id),
        merchantName = establishment.name,
        categories = cats,
        items = allDishes.distinctBy { it.id },
    )
}

private fun FoodDish.toMenuItemData(
    dishId: Int,
    categoryName: String,
): MenuItemData =
    MenuItemData(
        id = dishId,
        name = title,
        priceCents = priceCents.toInt(),
        available = available,
        category = categoryName,
        modifierGroups =
            modifierGroups.map { group ->
                MenuModifierGroupData(
                    id = stableNumericId(group.id),
                    name = group.title,
                    required = group.required,
                    minSelections = group.minSelect,
                    maxSelections = group.maxSelect,
                    modifiers =
                        group.options.map { opt ->
                            MenuModifierData(
                                id = stableNumericId(opt.id),
                                name = opt.title,
                                priceCents = opt.priceCents.toInt(),
                            )
                        },
                )
            },
    )

internal fun CartItem.toCartItemData(): CartItemData =
    CartItemData(
        itemId = stableNumericId(dish.id),
        name = dish.title,
        qty = quantity,
        modifierIds = selectedModifiers.map { stableNumericId(it.optionId) },
        lineTotalCents = lineTotalCents.toInt(),
    )

internal fun List<CartItem>.toCartData(error: String? = null): CartData =
    CartData(
        merchantId = firstOrNull()?.establishmentId?.let(::stableNumericId) ?: 0,
        merchantName = firstOrNull()?.establishmentName ?: "",
        items = map { it.toCartItemData() },
        totalCents = sumOf { it.lineTotalCents }.toInt(),
        error = error,
    )

internal fun FoodOrderRecord.toOrderData(): OrderData =
    OrderData(
        id = stableNumericId(orderId.ifBlank { sessionId }),
        uuid = sessionId,
        merchantId = stableNumericId(establishmentId),
        merchantName = establishmentName,
        status = stage.label,
        totalCents = totalCents.toInt(),
        itemCount = items.sumOf { it.quantity },
        createdAt = createdAtMs.takeIf { it > 0L }?.toString(),
        isDelivery = isDelivery,
        isDone = isTerminal,
    )

// --- Intent logic ---

private fun isValidCoordinate(
    lat: Double,
    lng: Double,
): Boolean =
    lat.isFinite() &&
        lng.isFinite() &&
        lat in -MAX_LATITUDE..MAX_LATITUDE &&
        lng in -MAX_LONGITUDE..MAX_LONGITUDE

internal suspend fun findRestaurants(
    context: Context,
    input: FindRestaurants,
    backend: FoodAssistantBackend,
): List<RestaurantData> {
    if (!isValidCoordinate(input.lat, input.lng)) return emptyList()
    backend.warmUp(context)
    val query = input.query?.trim().orEmpty()
    val results =
        safeBackendCall("searchEstablishments") {
            backend.searchEstablishments(query.ifBlank { null }, input.lat, input.lng)
        }.orEmpty()
    val filtered =
        if (query.isEmpty()) {
            results
        } else {
            results
                .filter { est ->
                    est.name.contains(query, ignoreCase = true) ||
                        est.cuisine.contains(query, ignoreCase = true)
                }.ifEmpty { results }
        }
    val limit =
        if (input.limit <= 0) {
            DEFAULT_RESTAURANT_LIMIT
        } else {
            input.limit.coerceAtMost(MAX_RESTAURANT_LIMIT)
        }
    return filtered.take(limit).map { it.toRestaurantData() }
}

internal suspend fun getMenu(
    context: Context,
    input: GetMenu,
    backend: FoodAssistantBackend,
): MenuData {
    if (input.merchantId <= 0) {
        return MenuData(merchantId = input.merchantId, error = ERROR_INVALID_MERCHANT)
    }
    backend.warmUp(context)
    val wireId = resolveWireId(input.merchantId)
    val menu =
        safeBackendCall("getEstablishmentMenu") { backend.getEstablishmentMenu(wireId) }
            ?: return MenuData(merchantId = input.merchantId, error = ERROR_MERCHANT_NOT_FOUND)
    return menu.toMenuData()
}

internal suspend fun getCart(
    context: Context,
    backend: FoodAssistantBackend,
): CartData {
    backend.warmUp(context)
    return safeBackendCall("getCart") { backend.getCart(context) }.orEmpty().toCartData()
}

/** Validates [input] against the live establishment menu without mutating storage. */
internal fun buildValidatedCart(
    menu: FoodEstablishmentMenuResponse,
    input: SetCart,
): Pair<List<CartItem>?, String?> {
    val dishesByNumericId = menu.categories.flatMap { it.dishes }.associateBy { stableNumericId(it.id) }
    val built = mutableListOf<CartItem>()
    for ((index, line) in input.items.withIndex()) {
        if (line.qty !in MIN_CART_QTY..MAX_CART_QTY) return null to ERROR_INVALID_QUANTITY
        val dish = dishesByNumericId[line.itemId] ?: return null to ERROR_ITEM_NOT_FOUND
        if (!dish.available) return null to ERROR_ITEM_UNAVAILABLE
        val (selected, modifierError) = selectModifiers(dish, line)
        if (modifierError != null) return null to modifierError
        built +=
            CartItem(
                dish = dish,
                quantity = line.qty,
                selectedModifiers = selected,
                establishmentId = menu.establishment.id,
                establishmentName = menu.establishment.name,
                lineId = "assistant-${menu.establishment.id}-${dish.id}-$index",
            )
    }
    return built to null
}

private fun selectModifiers(
    dish: FoodDish,
    line: SetCartItem,
): Pair<List<SelectedModifier>, String?> {
    val optionLookup = mutableMapOf<Int, Pair<String, com.vayunmathur.fooddelivery.network.FoodModifierOption>>()
    for (group in dish.modifierGroups) {
        for (opt in group.options) {
            optionLookup[stableNumericId(opt.id)] = group.id to opt
        }
    }
    if (line.modifierIds.any { it !in optionLookup }) {
        return emptyList<SelectedModifier>() to ERROR_UNKNOWN_MODIFIER
    }
    val chosenWireIds = line.modifierIds.map { optionLookup.getValue(it).second.id }
    val validation = ModifierValidation.validateFlatSelection(dish.modifierGroups.toValidationRules(), chosenWireIds)
    val error =
        when (validation) {
            ModifierValidation.SelectionError.NONE -> null
            ModifierValidation.SelectionError.UNKNOWN_OPTION -> ERROR_UNKNOWN_MODIFIER
            ModifierValidation.SelectionError.REQUIRED_MISSING -> ERROR_MODIFIER_REQUIRED
            ModifierValidation.SelectionError.OUT_OF_RANGE -> ERROR_MODIFIER_SELECTIONS
        }
    if (error != null) return emptyList<SelectedModifier>() to error
    val selected =
        line.modifierIds.map { id ->
            val (groupId, opt) = optionLookup.getValue(id)
            SelectedModifier(
                groupId = groupId,
                optionId = opt.id,
                title = opt.title,
                priceCents = opt.priceCents,
            )
        }
    return selected to null
}

internal suspend fun setCart(
    context: Context,
    input: SetCart,
    backend: FoodAssistantBackend,
): CartData {
    backend.warmUp(context)
    val current = safeBackendCall("getCart") { backend.getCart(context) }.orEmpty()
    if (input.merchantId <= 0) return current.toCartData(error = ERROR_INVALID_MERCHANT)
    if (input.items.isEmpty()) {
        backend.saveCart(context, emptyList())
        return CartData(merchantId = 0, error = null)
    }
    val wireId = resolveWireId(input.merchantId)
    val menu =
        safeBackendCall("getEstablishmentMenu") { backend.getEstablishmentMenu(wireId) }
            ?: return current.toCartData(error = ERROR_MERCHANT_NOT_FOUND)
    val (built, error) = buildValidatedCart(menu, input)
    if (error != null || built == null) {
        return current.toCartData(error = error ?: ERROR_ITEM_NOT_FOUND)
    }
    backend.saveCart(context, built)
    return built.toCartData()
}

internal suspend fun prepareOrder(
    context: Context,
    input: PrepareOrder,
    backend: FoodAssistantBackend,
): OrderSummaryData {
    backend.warmUp(context)
    val cart = safeBackendCall("getCart") { backend.getCart(context) }.orEmpty()
    val cartData = cart.toCartData()

    fun summary(error: String?) =
        OrderSummaryData(
            merchantId = cartData.merchantId,
            merchantName = cartData.merchantName,
            isPickup = input.isPickup,
            addressId = input.addressId,
            items = cartData.items,
            subtotalCents = cartData.totalCents,
            deliveryFeeCents = if (input.isPickup) 0 else null,
            taxesCents = null,
            tipCents = input.tipCents.coerceAtLeast(0),
            promo = input.promo?.trim()?.ifBlank { null },
            totalCents = cartData.totalCents + input.tipCents.coerceAtLeast(0),
            checkoutDeepLink = CHECKOUT_DEEP_LINK,
            error = error,
        )

    if (cart.isEmpty()) return summary(ERROR_EMPTY_CART)
    if (input.tipCents < 0) return summary(ERROR_INVALID_TIP)
    if (input.merchantId != 0 && input.merchantId != cartData.merchantId) {
        return summary(ERROR_MERCHANT_MISMATCH)
    }
    val addressId = input.addressId?.trim()?.ifBlank { null }
    if (addressId != null) {
        val addresses = safeBackendCall("getAddresses") { backend.getAddresses(context) }.orEmpty()
        if (addresses.none { it.id == addressId }) return summary(ERROR_UNKNOWN_ADDRESS)
    }
    return summary(error = null).copy(addressId = addressId)
}

internal suspend fun getOrders(
    context: Context,
    backend: FoodAssistantBackend,
): List<OrderData> {
    backend.warmUp(context)
    return safeBackendCall("getOrders") { backend.getOrders(context) }
        .orEmpty()
        .map { it.toOrderData() }
}
