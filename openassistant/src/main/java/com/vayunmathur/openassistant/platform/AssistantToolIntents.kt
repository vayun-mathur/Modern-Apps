package com.vayunmathur.openassistant.platform

import android.content.Context
import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import com.vayunmathur.library.intents.appstore.AppUpdatesData
import com.vayunmathur.library.intents.communicate.ConversationData
import com.vayunmathur.library.intents.communicate.ConversationMessageData
import com.vayunmathur.library.intents.communicate.FindConversationsQuery
import com.vayunmathur.library.intents.communicate.GetMessagesQuery
import com.vayunmathur.library.intents.communicate.SendMessageRequest
import com.vayunmathur.library.intents.communicate.SendMessageResult
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.files.FileSearchQuery
import com.vayunmathur.library.intents.fooddelivery.FindRestaurants
import com.vayunmathur.library.intents.fooddelivery.GetMenu
import com.vayunmathur.library.intents.fooddelivery.MenuData
import com.vayunmathur.library.intents.fooddelivery.OrderLookupRequest
import com.vayunmathur.library.intents.fooddelivery.OrderLookupResult
import com.vayunmathur.library.intents.fooddelivery.OrderSummaryData
import com.vayunmathur.library.intents.fooddelivery.PrepareOrder
import com.vayunmathur.library.intents.fooddelivery.RestaurantData
import com.vayunmathur.library.intents.fooddelivery.SetCart
import com.vayunmathur.library.intents.fooddelivery.SetCartItem
import com.vayunmathur.library.intents.news.NewsArticleExcerptData
import com.vayunmathur.library.intents.news.NewsArticleQuery
import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsSearchQuery
import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.news.NewsStoryQuery
import com.vayunmathur.library.intents.news.NewsTopQuery
import com.vayunmathur.library.intents.shop.AddToCartRequest
import com.vayunmathur.library.intents.shop.GetProductQuery
import com.vayunmathur.library.intents.shop.ProductData
import com.vayunmathur.library.intents.shop.ProductDetailData
import com.vayunmathur.library.intents.shop.RemoveFromCartRequest
import com.vayunmathur.library.intents.shop.SearchProductsQuery
import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.travel.TripsQuery
import com.vayunmathur.library.intents.youpipe.SubsLatestQuery
import com.vayunmathur.library.intents.youpipe.VideoHitData
import com.vayunmathur.library.util.IntentLauncher
import com.vayunmathur.openassistant.MainActivity
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.MemoryDao
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import com.vayunmathur.library.intents.fooddelivery.CartData as FoodCartData
import com.vayunmathur.library.intents.fooddelivery.GetCart as FoodGetCart
import com.vayunmathur.library.intents.fooddelivery.GetOrders as FoodGetOrders
import com.vayunmathur.library.intents.fooddelivery.OrderData as FoodOrderData
import com.vayunmathur.library.intents.shop.CartData as ShopCartData
import com.vayunmathur.library.intents.shop.OrderData as ShopOrderData

/**
 * Intent-launching back end for the assistant tool registry
 * ([com.vayunmathur.openassistant.platform.AssistantTools]); every tool
 * delegates here for the actual cross-app call.
 */
internal class AssistantToolIntents(
    context: Context,
) : AssistantCoreToolIntents(context) {
    companion object {
        internal val APP_NAMES =
            mapOf(
                "com.vayunmathur.notes" to "Notes",
                "com.vayunmathur.contacts" to "Contacts",
                "com.vayunmathur.calendar" to "Calendar",
                "com.vayunmathur.findfamily" to "FindFamily",
                "com.vayunmathur.music" to "Music",
                "com.vayunmathur.email" to "Email",
                "com.vayunmathur.weather" to "Weather",
                "com.vayunmathur.clock" to "Clock",
                "com.vayunmathur.calculator" to "Calculator",
                "com.vayunmathur.todo" to "Todo",
                "com.vayunmathur.maps" to "Maps",
                "com.vayunmathur.taxi" to "Taxi",
                "com.vayunmathur.fooddelivery" to "FoodDelivery",
                "com.vayunmathur.communicate" to "Communicate",
                "com.vayunmathur.shop" to "Shop",
                "com.vayunmathur.appstore" to "App Store",
                "com.vayunmathur.astronomy" to "Astronomy",
                "com.vayunmathur.education" to "Education",
                "com.vayunmathur.health" to "Health",
                "com.vayunmathur.news" to "News",
                "com.vayunmathur.screentime" to "Screentime",
                "com.vayunmathur.travel" to "Travel",
                "com.vayunmathur.translate" to "Translate",
                "com.vayunmathur.files" to "Files",
                "com.vayunmathur.photos" to "Photos",
                "com.vayunmathur.youpipe" to "YouPipe",
                "com.vayunmathur.games.hub" to "Games Hub",
            )

        internal val LIVE_INFO_PACKAGES =
            setOf(
                "com.vayunmathur.weather",
                "com.vayunmathur.news",
                "com.vayunmathur.astronomy",
                "com.vayunmathur.shop",
                "com.vayunmathur.translate",
            )

        internal val WRITE_CONFIRM_INTENT_TARGETS: Map<String, Pair<String, String>> =
            mapOf(
                "create_note" to ("com.vayunmathur.notes" to "com.vayunmathur.notes.intents.InsertIntent"),
                "create_todo" to ("com.vayunmathur.todo" to "com.vayunmathur.todo.intents.InsertTodoIntent"),
                "complete_todo" to ("com.vayunmathur.todo" to "com.vayunmathur.todo.intents.CompleteTodoIntent"),
                "create_contact" to ("com.vayunmathur.contacts" to "com.vayunmathur.contacts.intents.InsertIntent"),
                "create_calendar_event" to
                    ("com.vayunmathur.calendar" to "com.vayunmathur.calendar.intents.InsertIntent"),
                "create_location_share_link" to
                    ("com.vayunmathur.findfamily" to "com.vayunmathur.findfamily.intents.CreateLinkIntent"),
                "play_music" to ("com.vayunmathur.music" to "com.vayunmathur.music.intents.PlayIntent"),
                "set_alarm" to ("com.vayunmathur.clock" to "com.vayunmathur.clock.intents.SetAlarmIntent"),
                "set_timer" to ("com.vayunmathur.clock" to "com.vayunmathur.clock.intents.SetTimerIntent"),
                "send_message_v2" to
                    ("com.vayunmathur.communicate" to "com.vayunmathur.communicate.intents.SendMessageIntent"),
            )

        fun appNameFor(packageName: String): String = APP_NAMES[packageName] ?: packageName

        fun getMissingAppMessage(
            packageName: String,
            needsUpdate: Boolean = false,
        ): String {
            val appName = appNameFor(packageName)
            return if (needsUpdate) {
                "The $appName app is installed but needs an update to support this action. " +
                    "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps)."
            } else {
                "The $appName app is required but not installed. " +
                    "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps)."
            }
        }

        fun getLauncherUnavailableMessage(packageName: String): String =
            "Please open OpenAssistant on your phone to access ${appNameFor(packageName)}."
    }

    suspend fun foodOrderLookup(
        name: String,
        lat: Double,
        lng: Double,
        address: String,
    ): String {
        val result: OrderLookupResult =
            launchIntent(
                context,
                "com.vayunmathur.fooddelivery",
                "com.vayunmathur.fooddelivery.intents.OrderLookupIntent",
                OrderLookupRequest(name, lat, lng, address.takeIf { it.isNotBlank() }),
            )
        return summarizeOrderLookup(result)
    }

    suspend fun findConversations(
        query: String,
        limit: Int,
    ): List<ConversationData> =
        launchIntent(
            context,
            "com.vayunmathur.communicate",
            "com.vayunmathur.communicate.intents.FindConversationsIntent",
            FindConversationsQuery(query, limit),
        )

    suspend fun getConversationMessages(
        threadKey: String,
        limit: Int,
    ): List<ConversationMessageData> =
        launchIntent(
            context,
            "com.vayunmathur.communicate",
            "com.vayunmathur.communicate.intents.GetMessagesIntent",
            GetMessagesQuery(threadKey, limit),
        )

    suspend fun sendMessageV2(request: SendMessageRequest): SendMessageResult =
        launchIntent(
            context,
            "com.vayunmathur.communicate",
            "com.vayunmathur.communicate.intents.SendMessageIntent",
            request,
        )

    suspend fun findRestaurants(
        query: String,
        lat: Double,
        lng: Double,
        limit: Int,
    ): List<RestaurantData> =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.FindRestaurantsIntent",
            FindRestaurants(query.takeIf { it.isNotBlank() }, lat, lng, limit),
        )

    suspend fun getRestaurantMenu(merchantId: Int): MenuData =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.GetMenuIntent",
            GetMenu(merchantId),
        )

    suspend fun getFoodCart(): FoodCartData =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.GetCartIntent",
            FoodGetCart(),
        )

    suspend fun setFoodCart(
        merchantId: Int,
        items: List<SetCartItem>,
    ): FoodCartData =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.SetCartIntent",
            SetCart(merchantId, items),
        )

    suspend fun prepareFoodOrder(request: PrepareOrder): OrderSummaryData =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.PrepareOrderIntent",
            request,
        )

    suspend fun getFoodOrders(): List<FoodOrderData> =
        launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.GetOrdersIntent",
            FoodGetOrders(),
        )

    suspend fun searchProducts(
        query: String,
        limit: Int,
    ): List<ProductData> =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.SearchProductsIntent",
            SearchProductsQuery(query, limit),
        )

    suspend fun getProductDetail(
        shopDomain: String,
        productId: String,
        variantId: String?,
    ): ProductDetailData =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.GetProductIntent",
            GetProductQuery(shopDomain, productId, variantId),
        )

    suspend fun getShopCart(): ShopCartData =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.GetCartIntent",
            Unit,
        )

    suspend fun addToShopCart(request: AddToCartRequest): ShopCartData =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.AddToCartIntent",
            request,
        )

    suspend fun removeFromShopCart(variantId: String): ShopCartData =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.RemoveFromCartIntent",
            RemoveFromCartRequest(variantId),
        )

    suspend fun getShopOrders(): List<ShopOrderData> =
        launchIntent(
            context,
            "com.vayunmathur.shop",
            "com.vayunmathur.shop.intents.GetOrdersIntent",
            Unit,
        )

    suspend fun getContactsList(): List<ContactData> =
        launchIntent<Unit, List<ContactData>>(
            context,
            "com.vayunmathur.contacts",
            "com.vayunmathur.contacts.intents.GetIntent",
            Unit,
        )

    suspend fun searchContacts(query: String): String = summarizeContacts(filterContacts(query, getContactsList()))

    suspend fun getMemories(memoryDao: MemoryDao?): String =
        memoryDao?.getAll()?.let { summarizeMemories(it) }
            ?: "Error: MemoryDao is null"

    suspend fun removeMemory(
        memoryDao: MemoryDao?,
        id: Double,
    ): String {
        if (memoryDao == null) return "Error: MemoryDao is null"
        memoryDao.deleteById(id.toLong())
        return "Success: Removed memory with id ${id.toLong()}"
    }

    suspend fun addToMemory(
        memoryDao: MemoryDao?,
        content: String,
    ): String {
        if (memoryDao == null) return "Error: MemoryDao is null"
        memoryDao.upsert(Memory(content))
        return "Success: Added memory"
    }

    suspend fun topNewsStories(
        category: String?,
        limit: Int,
    ): List<NewsHeadlineData> =
        launchIntent(
            context,
            "com.vayunmathur.news",
            "com.vayunmathur.news.intents.TopStoriesIntent",
            NewsTopQuery(category, limit),
        )

    suspend fun readNewsArticle(
        url: String,
        offset: Int,
    ): NewsArticleExcerptData =
        launchIntent(
            context,
            "com.vayunmathur.news",
            "com.vayunmathur.news.intents.ReadArticleIntent",
            NewsArticleQuery(url, offset),
        )

    suspend fun searchNewsHeadlines(
        query: String,
        category: String?,
        limit: Int,
    ): List<NewsHeadlineData> =
        launchIntent(
            context,
            "com.vayunmathur.news",
            "com.vayunmathur.news.intents.SearchHeadlinesIntent",
            NewsSearchQuery(query, category, limit),
        )

    suspend fun getNewsStory(storyId: String): NewsStoryData =
        launchIntent(
            context,
            "com.vayunmathur.news",
            "com.vayunmathur.news.intents.GetStoryIntent",
            NewsStoryQuery(storyId),
        )

    suspend fun searchAppStoreApps(
        query: String,
        limit: Int,
    ): List<AppHitData> =
        launchIntent(
            context,
            "com.vayunmathur.appstore",
            "com.vayunmathur.appstore.intents.SearchAppsIntent",
            AppStoreSearchQuery(query, limit),
        )

    suspend fun getAppStoreUpdates(): AppUpdatesData =
        launchIntent(
            context,
            "com.vayunmathur.appstore",
            "com.vayunmathur.appstore.intents.GetUpdatesIntent",
            Unit,
        )

    suspend fun getTravelTrips(
        whenArg: String,
        limit: Int,
    ): List<TripSummaryData> =
        launchIntent(
            context,
            "com.vayunmathur.travel",
            "com.vayunmathur.travel.intents.GetTripsIntent",
            TripsQuery(whenArg.ifBlank { "upcoming" }, limit),
        )

    suspend fun getYouPipeSubscriptionsLatest(
        query: String,
        category: String,
        limit: Int,
    ): List<VideoHitData> =
        launchIntent(
            context,
            "com.vayunmathur.youpipe",
            "com.vayunmathur.youpipe.intents.GetSubscriptionsLatestIntent",
            SubsLatestQuery(
                query.takeIf { it.isNotBlank() },
                category.takeIf { it.isNotBlank() },
                limit,
            ),
        )

    suspend fun searchFiles(
        query: String,
        limit: Int,
    ): List<FileHitData> =
        launchIntent(
            context,
            "com.vayunmathur.files",
            "com.vayunmathur.files.intents.SearchFilesIntent",
            FileSearchQuery(query, limit),
        )
}

/** Thrown when a required companion app is not installed or needs an update. */
class MissingAppException(
    val packageName: String,
    val needsUpdate: Boolean = false,
) : Exception(
        if (needsUpdate) {
            "App $packageName needs an update to support this action."
        } else {
            "App $packageName is not installed."
        },
    )

/** Thrown when a cross-app intent runs before [MainActivity] has registered its [IntentLauncher]. */
class LauncherUnavailableException(
    val packageName: String,
) : Exception("OpenAssistant activity is not open to access $packageName.")

/** Immutable value describing weather lat lon request; carries latitude, longitude. */
@kotlinx.serialization.Serializable
data class WeatherLatLonRequest(
    val latitude: Double,
    val longitude: Double,
)

/** Immutable value describing weather name request; carries name. */
@kotlinx.serialization.Serializable
data class WeatherNameRequest(
    val name: String,
)

/** Immutable value describing create link request; carries name, expiryMillis. */
@kotlinx.serialization.Serializable
data class CreateLinkRequest(
    val name: String,
    val expiryMillis: Long,
)

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified Input : Any, reified Output : Any> launchIntent(
    context: Context,
    packageName: String,
    className: String,
    input: Input,
): Output {
    val launcher = MainActivity.intentLauncherOrNull ?: throw LauncherUnavailableException(packageName)
    val stringOutput =
        launcher.launch(
            context,
            packageName,
            className,
            serializer<Input>(),
            input,
        )
    if (stringOutput == IntentLauncher.missingPackageResult(packageName)) {
        throw MissingAppException(packageName, needsUpdate = false)
    }
    if (stringOutput == IntentLauncher.missingActivityResult(packageName, className)) {
        throw MissingAppException(packageName, needsUpdate = true)
    }
    return Json.decodeFromString(serializer<Output>(), stringOutput)
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified Input : Any> launchIntentU(
    context: Context,
    packageName: String,
    className: String,
    input: Input,
) {
    val launcher = MainActivity.intentLauncherOrNull ?: throw LauncherUnavailableException(packageName)
    val stringOutput =
        launcher.launch(
            context,
            packageName,
            className,
            serializer<Input>(),
            input,
        )
    if (stringOutput == IntentLauncher.missingPackageResult(packageName)) {
        throw MissingAppException(packageName, needsUpdate = false)
    }
    if (stringOutput == IntentLauncher.missingActivityResult(packageName, className)) {
        throw MissingAppException(packageName, needsUpdate = true)
    }
}
