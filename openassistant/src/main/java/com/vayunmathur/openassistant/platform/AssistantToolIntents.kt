package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.vayunmathur.library.log.Log
import androidx.core.net.toUri
import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.email.EmailData
import com.vayunmathur.library.intents.email.EmailSearchQuery
import com.vayunmathur.library.intents.findfamily.FamilyMemberData
import com.vayunmathur.library.intents.music.MusicSearchResult
import com.vayunmathur.library.intents.music.PlayMusicData
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.intents.todo.CompleteTodoData
import com.vayunmathur.library.intents.todo.GetTodosQuery
import com.vayunmathur.library.intents.todo.InsertTodoData
import com.vayunmathur.library.intents.todo.TodoData
import com.vayunmathur.library.intents.communicate.ConversationData
import com.vayunmathur.library.intents.communicate.ConversationMessageData
import com.vayunmathur.library.intents.communicate.FindConversationsQuery
import com.vayunmathur.library.intents.communicate.GetMessagesQuery
import com.vayunmathur.library.intents.communicate.SendMessageRequest
import com.vayunmathur.library.intents.communicate.SendMessageResult
import com.vayunmathur.library.intents.fooddelivery.CartData as FoodCartData
import com.vayunmathur.library.intents.fooddelivery.FindRestaurants
import com.vayunmathur.library.intents.fooddelivery.GetCart as FoodGetCart
import com.vayunmathur.library.intents.fooddelivery.GetMenu
import com.vayunmathur.library.intents.fooddelivery.GetOrders as FoodGetOrders
import com.vayunmathur.library.intents.fooddelivery.MenuData
import com.vayunmathur.library.intents.fooddelivery.OrderData as FoodOrderData
import com.vayunmathur.library.intents.fooddelivery.OrderLookupRequest
import com.vayunmathur.library.intents.fooddelivery.OrderLookupResult
import com.vayunmathur.library.intents.fooddelivery.OrderSummaryData
import com.vayunmathur.library.intents.fooddelivery.PrepareOrder
import com.vayunmathur.library.intents.fooddelivery.RestaurantData
import com.vayunmathur.library.intents.fooddelivery.SetCart
import com.vayunmathur.library.intents.fooddelivery.SetCartItem
import com.vayunmathur.library.intents.maps.DirectionsRequest
import com.vayunmathur.library.intents.maps.MAX_PLACE_RESULTS
import com.vayunmathur.library.intents.maps.MAX_PLACE_TEXT_CHARS
import com.vayunmathur.library.intents.maps.PlaceData
import com.vayunmathur.library.intents.shop.AddToCartRequest
import com.vayunmathur.library.intents.shop.CartData as ShopCartData
import com.vayunmathur.library.intents.shop.GetProductQuery
import com.vayunmathur.library.intents.shop.OrderData as ShopOrderData
import com.vayunmathur.library.intents.shop.ProductData
import com.vayunmathur.library.intents.shop.ProductDetailData
import com.vayunmathur.library.intents.shop.RemoveFromCartRequest
import com.vayunmathur.library.intents.shop.SearchProductsQuery
import com.vayunmathur.library.intents.maps.DirectionsResult
import com.vayunmathur.library.intents.taxi.RideEstimateRequest
import com.vayunmathur.library.intents.taxi.RideEstimateResult
import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import com.vayunmathur.library.intents.weather.WeatherData
import com.vayunmathur.openassistant.data.Memory
import com.vayunmathur.openassistant.data.MemoryDao
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import com.vayunmathur.openassistant.MainActivity
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.serializer
import com.vayunmathur.library.intents.screentime.ScreentimeUsageData
import com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery
import com.vayunmathur.library.intents.education.EducationProgressData
import com.vayunmathur.library.intents.news.NewsArticleExcerptData
import com.vayunmathur.library.intents.news.NewsArticleQuery
import com.vayunmathur.library.intents.news.NewsHeadlineData
import com.vayunmathur.library.intents.news.NewsSearchQuery
import com.vayunmathur.library.intents.news.NewsStoryData
import com.vayunmathur.library.intents.news.NewsStoryQuery
import com.vayunmathur.library.intents.news.NewsTopQuery
import com.vayunmathur.library.intents.astronomy.AstronomyTonightData
import com.vayunmathur.library.intents.astronomy.MAX_TONIGHT_SUMMARY_CHARS
import com.vayunmathur.library.intents.weather.WeatherForecastData
import com.vayunmathur.library.intents.appstore.AppHitData
import com.vayunmathur.library.intents.appstore.AppStoreSearchQuery
import com.vayunmathur.library.intents.appstore.AppUpdatesData
import com.vayunmathur.library.intents.travel.TripSummaryData
import com.vayunmathur.library.intents.travel.TripsQuery
import com.vayunmathur.library.intents.translate.TRANSLATE_ERROR_MODEL_NOT_DOWNLOADED
import com.vayunmathur.library.intents.translate.TRANSLATE_MAX_OUTPUT_CHARS
import com.vayunmathur.library.intents.translate.TranslateResultData
import com.vayunmathur.library.intents.photos.PHOTOS_MAX_LIMIT
import com.vayunmathur.library.intents.photos.PhotoSearchResult
import com.vayunmathur.library.intents.youpipe.SubsLatestQuery
import com.vayunmathur.library.intents.youpipe.VideoHitData
import com.vayunmathur.library.intents.files.FileHitData
import com.vayunmathur.library.intents.files.FileSearchQuery
import com.vayunmathur.library.intents.music.NowPlayingData
import com.vayunmathur.library.intents.music.PlaylistSummaryData
import com.vayunmathur.library.intents.music.PlaylistTracksData
import com.vayunmathur.library.intents.games.AchievementSummaryData

private const val CONVERSATION_SNIPPET_CHARS = 80
private const val MESSAGE_BODY_CHARS = 200
private const val RESTAURANT_ADDRESS_CHARS = 60

// Context-flood caps for existing read tools (docs/openassistant-intents-audit.md §3.1).
// Every summarizer below states its max output size; dropped items are announced
// with a "…and N more" line, never silently dropped.
const val MAX_NOTES_SHOWN = 20 // 20 × (120 title + 300 excerpt) ≈ 8.6k chars max
const val NOTE_TITLE_CHARS = 120
const val NOTE_CONTENT_CHARS = 300
const val MAX_CONTACTS_SHOWN = 50 // 50 × ~130 chars ≈ 6.5k chars max
const val CONTACT_NAME_CHARS = 80
const val CONTACT_PHONE_CHARS = 40
const val MAX_EVENTS_SHOWN = 50 // 50 × ~230 chars ≈ 11.5k chars max
const val EVENT_TITLE_CHARS = 120
const val EVENT_LOCATION_CHARS = 80
const val MAX_TODOS_SHOWN = 50 // 50 × ~340 chars ≈ 17k chars worst, typical ≪
const val TODO_TITLE_CHARS = 120
const val TODO_NOTES_CHARS = 200
const val MAX_FAMILY_SHOWN = 50 // 50 × ~230 chars ≈ 11.5k chars max
const val FAMILY_NAME_CHARS = 80
const val FAMILY_LOCATION_CHARS = 120
const val MAX_MUSIC_SHOWN = 20 // 20 × ~140 chars ≈ 2.8k chars max
const val MUSIC_NAME_CHARS = 120
const val MAX_EMAILS_SHOWN = 10 // 10 × ~530 chars ≈ 5.3k chars max (was 30 × 2000 ≈ 66k)
const val EMAIL_SUBJECT_CHARS = 120
const val EMAIL_FROM_CHARS = 80
const val EMAIL_BODY_CHARS = 300
const val MAX_APPS_SHOWN = 100 // 100 × ~85 chars ≈ 8.5k chars max
const val APP_LABEL_CHARS = 80
const val MAX_MEMORIES_SHOWN = 100 // 100 × ~210 chars ≈ 21k chars worst, typical ≪
const val MEMORY_CONTENT_CHARS = 200
const val MAX_CONVERSATION_MESSAGES = 50

/**
 * Intent-launching back end for the assistant tool registry
 * ([com.vayunmathur.openassistant.platform.AssistantTools]); every tool
 * delegates here for the actual cross-app call.
 */
internal class AssistantToolIntents(context: Context) : AssistantCoreToolIntents(context) {

    companion object {
        private val APP_NAMES = mapOf(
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
        )

        fun getMissingAppMessage(packageName: String): String {
            val appName = APP_NAMES[packageName] ?: packageName
            return "The $appName app is required but not installed. " +
                "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps)."
        }
    }

    suspend fun foodOrderLookup(name: String, lat: Double, lng: Double, address: String): String {
        val result: OrderLookupResult = launchIntent(
            context,
            "com.vayunmathur.fooddelivery",
            "com.vayunmathur.fooddelivery.intents.OrderLookupIntent",
            OrderLookupRequest(name, lat, lng, address.takeIf { it.isNotBlank() }),
        )
        return summarizeOrderLookup(result)
    }

    suspend fun findConversations(query: String, limit: Int): List<ConversationData> = launchIntent(
        context,
        "com.vayunmathur.communicate",
        "com.vayunmathur.communicate.intents.FindConversationsIntent",
        FindConversationsQuery(query, limit),
    )

    suspend fun getConversationMessages(threadKey: String, limit: Int): List<ConversationMessageData> = launchIntent(
        context,
        "com.vayunmathur.communicate",
        "com.vayunmathur.communicate.intents.GetMessagesIntent",
        GetMessagesQuery(threadKey, limit),
    )

    suspend fun sendMessageV2(request: SendMessageRequest): SendMessageResult = launchIntent(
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
    ): List<RestaurantData> = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.FindRestaurantsIntent",
        FindRestaurants(query.takeIf { it.isNotBlank() }, lat, lng, limit),
    )

    suspend fun getRestaurantMenu(merchantId: Int): MenuData = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.GetMenuIntent",
        GetMenu(merchantId),
    )

    suspend fun getFoodCart(): FoodCartData = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.GetCartIntent",
        FoodGetCart(),
    )

    suspend fun setFoodCart(merchantId: Int, items: List<SetCartItem>): FoodCartData = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.SetCartIntent",
        SetCart(merchantId, items),
    )

    suspend fun prepareFoodOrder(request: PrepareOrder): OrderSummaryData = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.PrepareOrderIntent",
        request,
    )

    suspend fun getFoodOrders(): List<FoodOrderData> = launchIntent(
        context,
        "com.vayunmathur.fooddelivery",
        "com.vayunmathur.fooddelivery.intents.GetOrdersIntent",
        FoodGetOrders(),
    )

    suspend fun searchProducts(query: String, limit: Int): List<ProductData> = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.SearchProductsIntent",
        SearchProductsQuery(query, limit),
    )

    suspend fun getProductDetail(
        shopDomain: String,
        productId: String,
        variantId: String?,
    ): ProductDetailData = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.GetProductIntent",
        GetProductQuery(shopDomain, productId, variantId),
    )

    suspend fun getShopCart(): ShopCartData = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.GetCartIntent",
        Unit,
    )

    suspend fun addToShopCart(request: AddToCartRequest): ShopCartData = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.AddToCartIntent",
        request,
    )

    suspend fun removeFromShopCart(variantId: String): ShopCartData = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.RemoveFromCartIntent",
        RemoveFromCartRequest(variantId),
    )

    suspend fun getShopOrders(): List<ShopOrderData> = launchIntent(
        context,
        "com.vayunmathur.shop",
        "com.vayunmathur.shop.intents.GetOrdersIntent",
        Unit,
    )

    suspend fun getContactsList(): List<ContactData> = launchIntent<Unit, List<ContactData>>(
        context,
        "com.vayunmathur.contacts",
        "com.vayunmathur.contacts.intents.GetIntent",
        Unit,
    )

    suspend fun searchContacts(query: String): String =
        summarizeContacts(filterContacts(query, getContactsList()))

    suspend fun getMemories(memoryDao: MemoryDao?): String =
        memoryDao?.getAll()?.let { summarizeMemories(it) }
            ?: "Error: MemoryDao is null"

    suspend fun removeMemory(memoryDao: MemoryDao?, id: Double): String {
        if (memoryDao == null) return "Error: MemoryDao is null"
        memoryDao.deleteById(id.toLong())
        return "Success: Removed memory with id ${id.toLong()}"
    }

    suspend fun addToMemory(memoryDao: MemoryDao?, content: String): String {
        if (memoryDao == null) return "Error: MemoryDao is null"
        memoryDao.upsert(Memory(content))
        return "Success: Added memory"
    }
    suspend fun topNewsStories(category: String?, limit: Int): List<NewsHeadlineData> = launchIntent(
        context,
        "com.vayunmathur.news",
        "com.vayunmathur.news.intents.TopStoriesIntent",
        NewsTopQuery(category, limit),
    )

    suspend fun readNewsArticle(url: String, offset: Int): NewsArticleExcerptData = launchIntent(
        context,
        "com.vayunmathur.news",
        "com.vayunmathur.news.intents.ReadArticleIntent",
        NewsArticleQuery(url, offset),
    )

    suspend fun searchNewsHeadlines(query: String, category: String?, limit: Int): List<NewsHeadlineData> = launchIntent(
        context,
        "com.vayunmathur.news",
        "com.vayunmathur.news.intents.SearchHeadlinesIntent",
        NewsSearchQuery(query, category, limit),
    )

    suspend fun getNewsStory(storyId: String): NewsStoryData = launchIntent(
        context,
        "com.vayunmathur.news",
        "com.vayunmathur.news.intents.GetStoryIntent",
        NewsStoryQuery(storyId),
    )

    suspend fun searchAppStoreApps(query: String, limit: Int): List<AppHitData> = launchIntent(
        context,
        "com.vayunmathur.appstore",
        "com.vayunmathur.appstore.intents.SearchAppsIntent",
        AppStoreSearchQuery(query, limit),
    )

    suspend fun getAppStoreUpdates(): AppUpdatesData = launchIntent(
        context,
        "com.vayunmathur.appstore",
        "com.vayunmathur.appstore.intents.GetUpdatesIntent",
        Unit,
    )


    suspend fun getTravelTrips(whenArg: String, limit: Int): List<TripSummaryData> = launchIntent(
        context,
        "com.vayunmathur.travel",
        "com.vayunmathur.travel.intents.GetTripsIntent",
        TripsQuery(whenArg.ifBlank { "upcoming" }, limit),
    )
    suspend fun getYouPipeSubscriptionsLatest(
        query: String,
        category: String,
        limit: Int,
    ): List<VideoHitData> = launchIntent(
        context,
        "com.vayunmathur.youpipe",
        "com.vayunmathur.youpipe.intents.GetSubscriptionsLatestIntent",
        SubsLatestQuery(
            query.takeIf { it.isNotBlank() },
            category.takeIf { it.isNotBlank() },
            limit,
        ),
    )
    suspend fun searchFiles(query: String, limit: Int): List<FileHitData> = launchIntent(
        context,
        "com.vayunmathur.files",
        "com.vayunmathur.files.intents.SearchFilesIntent",
        FileSearchQuery(query, limit),
    )
}

/** Missing App Exception: a string implementation for missing app exception. */
class MissingAppException(val packageName: String) : Exception("App $packageName is not installed.")

/** Immutable value describing weather lat lon request; carries latitude, longitude. */
@kotlinx.serialization.Serializable
data class WeatherLatLonRequest(val latitude: Double, val longitude: Double)

/** Immutable value describing weather name request; carries name. */
@kotlinx.serialization.Serializable
data class WeatherNameRequest(val name: String)

/** Immutable value describing create link request; carries name, expiryMillis. */
@kotlinx.serialization.Serializable
data class CreateLinkRequest(val name: String, val expiryMillis: Long)

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified Input : Any, reified Output : Any> launchIntent(
    context: Context,
    packageName: String,
    className: String,
    input: Input,
): Output {
    val stringOutput = MainActivity.intentLauncher.launch(
        context,
        packageName,
        className,
        serializer<Input>(),
        input,
    )
    if (stringOutput == "package $packageName doesn't exist") throw MissingAppException(packageName)
    return Json.decodeFromString(serializer<Output>(), stringOutput)
}

/** Host-capped notes for the model: at most [MAX_NOTES_SHOWN], each field truncated. */
fun summarizeNotes(list: List<NoteData>): String {
    if (list.isEmpty()) return "No notes found"
    val shown = list.take(MAX_NOTES_SHOWN)
    val lines = shown.joinToString("\n") { n ->
        "- " + n.title.take(NOTE_TITLE_CHARS) + ": " + n.content.take(NOTE_CONTENT_CHARS)
    }
    val more = if (list.size > MAX_NOTES_SHOWN) "\n…and ${list.size - MAX_NOTES_SHOWN} more" else ""
    return lines + more
}

/** Host-capped contacts for the model: at most [MAX_CONTACTS_SHOWN]. */
fun summarizeContacts(list: List<ContactData>): String {
    if (list.isEmpty()) return "No contacts found"
    val shown = list.take(MAX_CONTACTS_SHOWN)
    val lines = shown.joinToString("\n") { c ->
        "- " + c.name.take(CONTACT_NAME_CHARS) + " " + c.phoneNumber.take(CONTACT_PHONE_CHARS)
    }
    val more = if (list.size > MAX_CONTACTS_SHOWN) "\n…and ${list.size - MAX_CONTACTS_SHOWN} more" else ""
    return lines + more
}

/** Host-capped calendar events for the model: at most [MAX_EVENTS_SHOWN]. */
fun summarizeCalendarEvents(list: List<EventData>): String {
    if (list.isEmpty()) return "No calendar events found"
    val shown = list.take(MAX_EVENTS_SHOWN)
    val lines = shown.joinToString("\n") { e ->
        "- " + e.title.take(EVENT_TITLE_CHARS) + " [" + e.start + ".." + e.end + "] " +
            e.location.take(EVENT_LOCATION_CHARS)
    }
    val more = if (list.size > MAX_EVENTS_SHOWN) "\n…and ${list.size - MAX_EVENTS_SHOWN} more" else ""
    return lines + more
}

/** Host-capped todos for the model: at most [MAX_TODOS_SHOWN] (provider binder cap stays 200). */
fun summarizeTodos(list: List<TodoData>): String {
    if (list.isEmpty()) return "No tasks found"
    val shown = list.take(MAX_TODOS_SHOWN)
    val lines = shown.joinToString("\n") { t ->
        "- [" + t.id + "] " + t.title.take(TODO_TITLE_CHARS) +
            (t.dueAt?.let { " due=$it" } ?: "") +
            (if (t.notes.isNotBlank()) " " + t.notes.take(TODO_NOTES_CHARS) else "")
    }
    val more = if (list.size > MAX_TODOS_SHOWN) "\n…and ${list.size - MAX_TODOS_SHOWN} more" else ""
    return lines + more
}

/** Host-capped family locations for the model: at most [MAX_FAMILY_SHOWN]. */
fun summarizeFamilyLocations(list: List<FamilyMemberData>): String {
    if (list.isEmpty()) return "No family members found"
    val shown = list.take(MAX_FAMILY_SHOWN)
    val lines = shown.joinToString("\n") { m ->
        "- " + m.name.take(FAMILY_NAME_CHARS) + " @ " +
            m.locationName.take(FAMILY_LOCATION_CHARS) + " (" + m.lat + "," + m.lon + ")"
    }
    val more = if (list.size > MAX_FAMILY_SHOWN) "\n…and ${list.size - MAX_FAMILY_SHOWN} more" else ""
    return lines + more
}

/** Host-capped music hits for the model: at most [MAX_MUSIC_SHOWN]. */
fun summarizeMusicResults(list: List<MusicSearchResult>): String {
    if (list.isEmpty()) return "No music found"
    val shown = list.take(MAX_MUSIC_SHOWN)
    val lines = shown.joinToString("\n") { r -> "- [" + r.type + " id=" + r.id + "] " + r.name.take(MUSIC_NAME_CHARS) }
    val more = if (list.size > MAX_MUSIC_SHOWN) "\n…and ${list.size - MAX_MUSIC_SHOWN} more" else ""
    return lines + more
}

/** Host-capped emails for the model: at most [MAX_EMAILS_SHOWN], body excerpt only. */
fun summarizeEmails(list: List<EmailData>): String {
    if (list.isEmpty()) return "No emails found"
    val shown = list.take(MAX_EMAILS_SHOWN)
    val lines = shown.joinToString("\n") { e ->
        "- " + (if (e.isRead) "" else "[unread] ") + e.subject.take(EMAIL_SUBJECT_CHARS) +
            " from " + e.from.take(EMAIL_FROM_CHARS) + " (" + e.date + ")" +
            (e.body?.takeIf { it.isNotBlank() }?.let { ": " + it.take(EMAIL_BODY_CHARS) } ?: "")
    }
    val more = if (list.size > MAX_EMAILS_SHOWN) "\n…and ${list.size - MAX_EMAILS_SHOWN} more" else ""
    return lines + more
}

/** Host-capped app list for the model: sorted, at most [MAX_APPS_SHOWN] labels. */
fun summarizeAppList(labels: List<String>): String {
    if (labels.isEmpty()) return "No apps found"
    val sorted = labels.sorted()
    val shown = sorted.take(MAX_APPS_SHOWN)
    val lines = shown.joinToString("\n") { "- " + it.take(APP_LABEL_CHARS) }
    val more = if (sorted.size > MAX_APPS_SHOWN) "\n…and ${sorted.size - MAX_APPS_SHOWN} more" else ""
    return lines + more
}

/** Host-capped memories for the model: last [MAX_MEMORIES_SHOWN] (ids ascending in, newest last). */
fun summarizeMemories(list: List<Memory>): String {
    if (list.isEmpty()) return "No memories"
    val shown = list.takeLast(MAX_MEMORIES_SHOWN)
    val lines = shown.joinToString("\n") { m -> "[" + m.id + "] " + m.content.take(MEMORY_CONTENT_CHARS) }
    val more = if (list.size > MAX_MEMORIES_SHOWN) "\n…and ${list.size - MAX_MEMORIES_SHOWN} more" else ""
    return lines + more
}

/** Pure contact filter for `search_contacts`: case-insensitive substring on name/phone, capped. */
fun filterContacts(query: String, contacts: List<ContactData>, cap: Int = 10): List<ContactData> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return contacts.take(cap)
    return contacts.filter {
        it.name.lowercase().contains(needle) || it.phoneNumber.lowercase().contains(needle)
    }.take(cap)

}

/**
 * Host-truncated directions summary: totals + segment count only. The full polyline/segments
 * never reach the model (token cap) — this string is all `get_directions` returns.
 */
fun summarizeDirections(result: DirectionsResult): String {
    if (result.polyline.isEmpty() && result.distanceMeters <= 0.0) return "No route found"
    val km = result.distanceMeters / 1000.0
    val dist = if (km >= 10) "%.1f km".format(km) else "%.2f km".format(km)
    val mins = kotlin.math.round(result.durationSeconds / 60.0).toInt()
    val dur = when {
        mins >= 60 -> "${mins / 60}h ${mins % 60}m"
        mins > 0 -> "$mins min"
        else -> "${result.durationSeconds.toInt()}s"
    }
    return "Route: $dist, $dur, ${result.segments.size} segment(s), ${result.polyline.size} point(s)"
}

/**
 * Host-truncated place list for the model: one line per place with the coordinates a
 * follow-up `get_directions`/`get_ride_estimate` call needs. Re-caps count and text on the
 * host even though the provider already clamps — the wire is not trusted to stay capped.
 */
fun summarizePlaces(list: List<PlaceData>, emptyMessage: String = "No places found"): String =
    if (list.isEmpty()) {
        emptyMessage
    } else {
        list.take(MAX_PLACE_RESULTS).joinToString("\n") { p ->
            val address = p.address?.take(MAX_PLACE_TEXT_CHARS)?.takeIf { it.isNotBlank() }
                ?.let { " — $it" } ?: ""
            val category = p.category?.takeIf { it.isNotBlank() }?.let { " [$it]" } ?: ""
            "id=${p.id} ${p.name.take(MAX_PLACE_TEXT_CHARS)}$address$category lat=${p.lat} lng=${p.lng}"
        }
    }

/** Short ride-estimate summary for the model. */
fun summarizeRideEstimate(result: RideEstimateResult): String =
    if (!result.available) {
        "No ride available for this trip"
    } else {
        "Ride estimate: ${result.fareEstimate}, pickup ETA ${result.etaMinutes} min"
    }

/** One-line calculator result for the model: the provider-formatted scalar, or its error. */
fun summarizeEvaluateResult(result: com.vayunmathur.library.intents.calculator.EvaluateResultData): String =
    result.error?.let { "Error: $it" } ?: result.result

/** One-line unit conversion for the model: `5 km = 3.10686 mi`, or the provider's error. */
fun summarizeConvertUnitResult(
    value: Double,
    fromUnit: String,
    result: com.vayunmathur.library.intents.calculator.ConvertUnitResultData,
): String {
    result.error?.let { return "Error: $it" }
    val converted = result.result ?: return "Error: no conversion result"
    return "${formatScalar(value)} $fromUnit = ${formatScalar(converted)} ${result.unit}"
}

/** Display form for a scalar: 12 significant digits, plain notation for normal magnitudes. */
private fun formatScalar(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (value == 0.0) return "0"
    val rounded = java.math.BigDecimal(value)
        .round(java.math.MathContext(12)).stripTrailingZeros()
    val magnitude = kotlin.math.abs(value)
    return if (magnitude >= 1e12 || magnitude < 1e-6) {
        rounded.toString().replace("E", "e")
    } else {
        rounded.toPlainString()
    }
}

/** Short order-lookup summary for the model. */
fun summarizeOrderLookup(result: OrderLookupResult): String =
    if (!result.available) {
        "Not orderable nearby"
    } else {
        "Orderable: merchantId=${result.merchantId}, link=${result.deepLink}"
    }

/** Host-truncated conversation list for the model (names/keys/lines only). */
fun summarizeConversations(list: List<ConversationData>): String =
    if (list.isEmpty()) {
        "No conversations found"
    } else {
        list.joinToString("\n") { c ->
            val who = c.displayName?.takeIf { it.isNotBlank() } ?: c.address
            "thread_key=${c.threadKey} $who [${c.line}] " +
                c.snippet.take(CONVERSATION_SNIPPET_CHARS)
        }
    }

/** Host-truncated message window for the model; bodies capped per message. */
fun summarizeConversationMessages(list: List<ConversationMessageData>): String =
    if (list.isEmpty()) {
        "No messages found"
    } else {
        list.joinToString("\n") { m ->
            val dir = if (m.outgoing) "me" else m.address
            "[$dir ${m.line}] " + m.body.take(MESSAGE_BODY_CHARS)
        }
    }

/** Host-truncated restaurant list for the model. */
fun summarizeRestaurants(list: List<RestaurantData>): String =
    if (list.isEmpty()) {
        "No restaurants found"
    } else {
        list.joinToString("\n") { r ->
            val rating = r.rating?.let { " ★$it" } ?: ""
            "merchant_id=${r.id} ${r.name}$rating " +
                "${if (r.isOpen) "open" else "closed"} " +
                r.address.take(RESTAURANT_ADDRESS_CHARS)
        }
    }

/** Host-truncated menu for the model: ids, names, cents, availability, modifier rules. */
fun summarizeMenu(menu: MenuData, cap: Int = 24): String {
    if (menu.error != null) return "Error: menu unavailable (${menu.error})"
    if (menu.items.isEmpty()) return "No menu items for ${menu.merchantName}"
    val shown = menu.items.take(cap)
    val lines = shown.joinToString("\n") { item ->
        val mods = item.modifierGroups.joinToString(";") { g ->
            "${g.name}[${g.modifiers.joinToString(",") { "${it.id}:${it.name}" }}] " +
                "req=${g.required} min=${g.minSelections} max=${g.maxSelections}"
        }
        "item_id=${item.id} ${item.name} ${item.priceCents}c " +
            "${if (item.available) "available" else "unavailable"} " +
            "${item.category}${if (mods.isBlank()) "" else " $mods"}"
    }
    val more = if (menu.items.size > cap) "\n(${menu.items.size - cap} more items not shown)" else ""
    return "Menu ${menu.merchantName} (merchant_id=${menu.merchantId}):\n$lines$more"
}

/** Cart summary for the model; also the success string of every cart write. */
fun summarizeFoodCart(cart: FoodCartData): String {
    if (cart.error != null) return "Error: cart not updated (${cart.error})"
    if (cart.items.isEmpty()) return "Cart is empty"
    val lines = cart.items.joinToString("\n") { "item_id=${it.itemId} ${it.name} x${it.qty} ${it.lineTotalCents}c" }
    return "Cart ${cart.merchantName} (merchant_id=${cart.merchantId}):\n$lines\nTotal ${cart.totalCents}c"
}

/** Priced-order summary for the model; taxes/fee unknown until in-app checkout. */
fun summarizeOrderSummary(summary: OrderSummaryData): String {
    if (summary.error != null) return "Error: order not priced (${summary.error})"
    val lines = summary.items.joinToString("\n") { "${it.name} x${it.qty} ${it.lineTotalCents}c" }
    return "Order summary ${summary.merchantName} (${if (summary.isPickup) "pickup" else "delivery"}):\n$lines\n" +
        "subtotal=${summary.subtotalCents}c tip=${summary.tipCents}c total=${summary.totalCents}c " +
        "(taxes/delivery fee confirmed in FoodDelivery) checkout=${summary.checkoutDeepLink}"
}

/** Host-truncated past orders for the model. */
fun summarizeFoodOrders(list: List<FoodOrderData>, cap: Int = 10): String =
    if (list.isEmpty()) {
        "No past orders"
    } else {
        list.take(cap).joinToString("\n") { o ->
            "order_id=${o.id} ${o.merchantName} ${o.status} ${o.totalCents}c items=${o.itemCount}"
        }
    }

/** Parses the food_set_cart items_json arg ([{itemId, qty, modifierIds}]). */
fun parseSetCartItems(itemsJson: String): List<SetCartItem>? {
    val root = runCatching { Json.parseToJsonElement(itemsJson) }.getOrNull()
    val array = root as? kotlinx.serialization.json.JsonArray ?: return null
    val parsed = array.map { element -> parseSetCartItem(element) }
    return if (parsed.any { it == null }) null else parsed.filterNotNull()
}

/** Parses one cart item object, or null when it does not match the documented shape. */
private fun parseSetCartItem(
    element: kotlinx.serialization.json.JsonElement,
): SetCartItem? {
    val obj = element as? kotlinx.serialization.json.JsonObject ?: return null
    val itemId = (obj["itemId"] as? JsonPrimitive)?.content?.toIntOrNull()
    val qty = (obj["qty"] as? JsonPrimitive)?.content?.toIntOrNull()
    if (itemId == null || qty == null) return null
    val modElements = obj["modifierIds"] as? kotlinx.serialization.json.JsonArray
    val mods = modElements?.map { element ->
        (element as? JsonPrimitive)?.content?.toIntOrNull()
    }
    return if (mods != null && mods.any { it == null }) {
        null
    } else {
        SetCartItem(itemId, qty, mods?.filterNotNull() ?: emptyList())
    }
}

/** Host-truncated product hits for the model: one line per purchasable variant. */
fun summarizeProducts(list: List<ProductData>): String =
    if (list.isEmpty()) {
        "No products found"
    } else {
        list.joinToString("\n") { p ->
            "variant_id=${p.variantId} product_id=${p.productId} ${p.title} " +
                "${p.price} ${p.currency} @ ${p.storeName} (${p.shopDomain}) " +
                "checkout=${p.checkoutEligible}"
        }
    }

/** Product detail for the model: every variant's exact price/availability. */
fun summarizeProductDetail(detail: ProductDetailData): String {
    if (detail.error != null) return "Error: product unavailable (${detail.error})"
    val variants = detail.variants.joinToString("\n") { v ->
        "variant_id=${v.variantId} ${v.title} ${v.price} ${v.currency} " +
            if (v.available) "available" else "unavailable"
    }
    return "Product ${detail.title} @ ${detail.storeName} (${detail.shopDomain}) " +
        "from ${detail.price} ${detail.currency}:\n$variants"
}

/** Shop cart for the model, grouped per store; a refused write leaves it unchanged. */
fun summarizeShopCart(cart: ShopCartData): String {
    if (cart.error != null) return "Error: cart not updated (${cart.error})"
    if (cart.stores.isEmpty() || cart.totalItems == 0) return "Shop cart is empty"
    return cart.stores.joinToString("\n") { store ->
        val lines = store.lines.joinToString("\n") { l ->
            "variant_id=${l.variantId} ${l.title} ${l.variantTitle} x${l.quantity} ${l.price} ${l.currency}"
        }
        "Store ${store.storeName} (${store.shopDomain}):\n$lines"
    }
}

/** Host-truncated shop order summaries; a pending handoff is never a paid order. */
fun summarizeShopOrders(list: List<ShopOrderData>, cap: Int = 10): String =
    if (list.isEmpty()) {
        "No shop orders"
    } else {
        list.take(cap).joinToString("\n") { o ->
            "order_id=${o.orderId} ${o.storeName} ${o.status} ${o.total} ${o.currency} items=${o.itemCount}"
        }
    }

/** Maps a provider send outcome to the model-facing string; GV is typed. */
fun summarizeSendResult(result: SendMessageResult): String = when {
    result.success -> "Success: Message sent"
    result.error == "GOOGLE_VOICE_REQUIRES_ACTIVITY" ->
        "Error: Google Voice messages cannot be sent from here; the conversation must be opened in Communicate instead"
    result.error != null -> "Error: message not sent (${result.error})"
    else -> "Error: message not sent"
}

@OptIn(ExperimentalSerializationApi::class)
suspend inline fun <reified Input : Any> launchIntentU(
    context: Context,
    packageName: String,
    className: String,
    input: Input,
) {
    val stringOutput = MainActivity.intentLauncher.launch(
        context,
        packageName,
        className,
        serializer<Input>(),
        input,
    )
    if (stringOutput == "package $packageName doesn't exist") throw MissingAppException(packageName)
}
