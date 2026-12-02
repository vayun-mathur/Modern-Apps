package com.vayunmathur.openassistant.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.vayunmathur.library.log.Log
import androidx.core.net.toUri
import com.vayunmathur.library.intents.calculator.ConvertUnitQuery
import com.vayunmathur.library.intents.calculator.ConvertUnitResultData
import com.vayunmathur.library.intents.calculator.EvaluateQuery
import com.vayunmathur.library.intents.calculator.EvaluateResultData
import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.email.EmailData
import com.vayunmathur.library.intents.email.EmailSearchQuery
import com.vayunmathur.library.intents.findfamily.FamilyMemberData
import com.vayunmathur.library.intents.games.AchievementSummaryData
import com.vayunmathur.library.intents.music.MusicPlaylistsQuery
import com.vayunmathur.library.intents.music.MusicSearchResult
import com.vayunmathur.library.intents.music.NowPlayingData
import com.vayunmathur.library.intents.music.PlaylistSummaryData
import com.vayunmathur.library.intents.music.PlaylistTracksData
import com.vayunmathur.library.intents.music.PlaylistTracksQuery
import com.vayunmathur.library.intents.music.PlayMusicData
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.intents.photos.PhotoSearchQuery
import com.vayunmathur.library.intents.photos.PhotoSearchResult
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
import com.vayunmathur.library.intents.maps.MapsPlaceSearchQuery
import com.vayunmathur.library.intents.maps.PlaceData
import com.vayunmathur.library.intents.maps.SavedPlacesQuery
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
import com.vayunmathur.library.intents.weather.WeatherData
import com.vayunmathur.library.intents.health.HealthMetricSummaryData
import com.vayunmathur.library.intents.health.HealthMetricQuery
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
import com.vayunmathur.library.intents.astronomy.AstronomyTonightData
import com.vayunmathur.library.intents.astronomy.TonightQuery
import com.vayunmathur.library.intents.weather.WeatherForecastData
import com.vayunmathur.library.intents.weather.WeatherForecastQuery
import com.vayunmathur.library.intents.translate.TranslateQuery
import com.vayunmathur.library.intents.translate.TranslateResultData


/**
 * Core cross-app intents (notes, todos, contacts, calendar, family, music,
 * email, clock, weather, maps, taxi) backing [AssistantToolIntents]; the
 * commerce/communicate intents live in the subclass so neither class
 * exceeds the TooManyFunctions limit.
 */
internal abstract class AssistantCoreToolIntents(
    protected val context: Context,
) {
    fun handleMissingApp(packageName: String): String {
        Log.dev("AssistantToolSet", "Handling missing app: $packageName")
        return AssistantToolIntents.getMissingAppMessage(packageName) +
            " Try to help the user with your own knowledge instead."
    }

    fun runTool(block: suspend () -> String): String = runBlocking {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: MissingAppException) {
            handleMissingApp(e.packageName)
        } catch (expected: Exception) {
            "Error: ${expected.message}"
        }
    }

    suspend fun getNotes(): String = summarizeNotes(
        launchIntent<Unit, List<NoteData>>(
            context,
            "com.vayunmathur.notes",
            "com.vayunmathur.notes.intents.GetIntent",
            Unit,
        ),
    )

    suspend fun insertNote(data: NoteData) = launchIntentU(
        context,
        "com.vayunmathur.notes",
        "com.vayunmathur.notes.intents.InsertIntent",
        data,
    )

    suspend fun getTodos(query: GetTodosQuery): String = summarizeTodos(
        launchIntent<GetTodosQuery, List<TodoData>>(
            context,
            "com.vayunmathur.todo",
            "com.vayunmathur.todo.intents.GetTodosIntent",
            query,
        ),
    )

    suspend fun insertTodo(data: InsertTodoData): String = launchIntent<InsertTodoData, String>(
        context,
        "com.vayunmathur.todo",
        "com.vayunmathur.todo.intents.InsertTodoIntent",
        data,
    )

    suspend fun completeTodo(data: CompleteTodoData): Boolean = launchIntent<CompleteTodoData, Boolean>(
        context,
        "com.vayunmathur.todo",
        "com.vayunmathur.todo.intents.CompleteTodoIntent",
        data,
    )

    suspend fun getContacts(): String = summarizeContacts(
        launchIntent<Unit, List<ContactData>>(
            context,
            "com.vayunmathur.contacts",
            "com.vayunmathur.contacts.intents.GetIntent",
            Unit,
        ),
    )

    suspend fun insertContact(data: ContactData) = launchIntentU(
        context,
        "com.vayunmathur.contacts",
        "com.vayunmathur.contacts.intents.InsertIntent",
        data,
    )

    suspend fun getCalendarEvents(): String = summarizeCalendarEvents(
        launchIntent<Unit, List<EventData>>(
            context,
            "com.vayunmathur.calendar",
            "com.vayunmathur.calendar.intents.GetIntent",
            Unit,
        ),
    )

    suspend fun insertCalendarEvent(data: EventData) = launchIntentU(
        context,
        "com.vayunmathur.calendar",
        "com.vayunmathur.calendar.intents.InsertIntent",
        data,
    )

    suspend fun getFamilyLocations(): String = summarizeFamilyLocations(
        launchIntent<Unit, List<FamilyMemberData>>(
            context,
            "com.vayunmathur.findfamily",
            "com.vayunmathur.findfamily.intents.GetIntent",
            Unit,
        ),
    )

    suspend fun createLocationShareLink(name: String, durationMillis: Double): String =
        launchIntent<CreateLinkRequest, String>(
            context,
            "com.vayunmathur.findfamily",
            "com.vayunmathur.findfamily.intents.CreateLinkIntent",
            CreateLinkRequest(name, durationMillis.toLong()),
        )

    suspend fun searchPhotos(query: PhotoSearchQuery): PhotoSearchResult = launchIntent(
        context,
        "com.vayunmathur.photos",
        "com.vayunmathur.photos.intents.SearchPhotosIntent",
        query,
    )

    suspend fun searchMusic(query: String): String = summarizeMusicResults(
        launchIntent<String, List<MusicSearchResult>>(
            context,
            "com.vayunmathur.music",
            "com.vayunmathur.music.intents.SearchIntent",
            query,
        ),
    )

    suspend fun getMusicNowPlaying(): NowPlayingData = launchIntent(
        context,
        "com.vayunmathur.music",
        "com.vayunmathur.music.intents.NowPlayingIntent",
        Unit,
    )

    suspend fun getMusicPlaylists(query: String, limit: Int): List<PlaylistSummaryData> = launchIntent(
        context,
        "com.vayunmathur.music",
        "com.vayunmathur.music.intents.GetPlaylistsIntent",
        MusicPlaylistsQuery(query, limit),
    )

    suspend fun getMusicPlaylistTracks(
        playlistId: Long,
        query: String,
        limit: Int,
    ): PlaylistTracksData = launchIntent(
        context,
        "com.vayunmathur.music",
        "com.vayunmathur.music.intents.GetPlaylistTracksIntent",
        PlaylistTracksQuery(playlistId, query, limit),
    )

    suspend fun playMusic(data: PlayMusicData) = launchIntentU(
        context,
        "com.vayunmathur.music",
        "com.vayunmathur.music.intents.PlayIntent",
        data,
    )

    suspend fun getGamesAchievementsSummary(): AchievementSummaryData = launchIntent(
        context,
        "com.vayunmathur.games.hub",
        "com.vayunmathur.games.hub.intents.AchievementsSummaryIntent",
        Unit,
    )

    suspend fun searchEmails(query: String): String = summarizeEmails(
        launchIntent<EmailSearchQuery, List<EmailData>>(
            context,
            "com.vayunmathur.email",
            "com.vayunmathur.email.intents.SearchIntent",
            EmailSearchQuery(query),
        ),
    )

    suspend fun getRecentEmails(): String = summarizeEmails(
        launchIntent<Unit, List<EmailData>>(
            context,
            "com.vayunmathur.email",
            "com.vayunmathur.email.intents.GetRecentIntent",
            Unit,
        ),
    )

    suspend fun setAlarm(data: SetAlarmData) = launchIntentU(
        context,
        "com.vayunmathur.clock",
        "com.vayunmathur.clock.intents.SetAlarmIntent",
        data,
    )

    suspend fun setTimer(data: SetTimerData) = launchIntentU(
        context,
        "com.vayunmathur.clock",
        "com.vayunmathur.clock.intents.SetTimerIntent",
        data,
    )

    suspend fun getWeather(latitude: Double, longitude: Double): String {
        val result: WeatherData = launchIntent(
            context,
            "com.vayunmathur.weather",
            "com.vayunmathur.weather.intents.GetWeatherIntent",
            WeatherLatLonRequest(latitude, longitude),
        )
        return result.error ?: result.toString()
    }

    suspend fun getWeatherByName(location: String): String {
        val result: WeatherData = launchIntent(
            context,
            "com.vayunmathur.weather",
            "com.vayunmathur.weather.intents.GetWeatherByNameIntent",
            WeatherNameRequest(location),
        )
        return result.error ?: result.toString()
    }

    suspend fun calculatorEvaluate(expression: String): String {
        val result: EvaluateResultData = launchIntent(
            context,
            "com.vayunmathur.calculator",
            "com.vayunmathur.calculator.intents.EvaluateIntent",
            EvaluateQuery(expression),
        )
        return summarizeEvaluateResult(result)
    }

    suspend fun calculatorConvertUnit(value: Double, fromUnit: String, toUnit: String): String {
        val result: ConvertUnitResultData = launchIntent(
            context,
            "com.vayunmathur.calculator",
            "com.vayunmathur.calculator.intents.ConvertUnitIntent",
            ConvertUnitQuery(value, fromUnit, toUnit),
        )
        return summarizeConvertUnitResult(value, fromUnit, result)
    }

    suspend fun getDirections(
        fromLat: Double,
        fromLng: Double,
        toLat: Double,
        toLng: Double,
        mode: String,
    ): String {
        val result: DirectionsResult = launchIntent(
            context,
            "com.vayunmathur.maps",
            "com.vayunmathur.maps.intents.DirectionsIntent",
            DirectionsRequest(fromLat, fromLng, toLat, toLng, mode.ifBlank { "drive" }),
        )
        return summarizeDirections(result)
    }

    suspend fun searchPlaces(query: MapsPlaceSearchQuery): String {
        val result: List<PlaceData> = launchIntent(
            context,
            "com.vayunmathur.maps",
            "com.vayunmathur.maps.intents.SearchPlacesIntent",
            query,
        )
        return summarizePlaces(result, emptyMessage = "No places found")
    }

    suspend fun getSavedPlaces(query: SavedPlacesQuery): String {
        val result: List<PlaceData> = launchIntent(
            context,
            "com.vayunmathur.maps",
            "com.vayunmathur.maps.intents.SavedPlacesIntent",
            query,
        )
        return summarizePlaces(result, emptyMessage = "No saved places found")
    }

    suspend fun getRideEstimate(
        pickupLat: Double,
        pickupLng: Double,
        destLat: Double,
        destLng: Double,
        pickupLabel: String,
        destLabel: String,
    ): String {
        val result: RideEstimateResult = launchIntent(
            context,
            "com.vayunmathur.taxi",
            "com.vayunmathur.taxi.intents.RideEstimateIntent",
            RideEstimateRequest(
                pickupLat, pickupLng, destLat, destLng,
                pickupLabel.takeIf { it.isNotBlank() },
                destLabel.takeIf { it.isNotBlank() },
            ),
        )
        return summarizeRideEstimate(result)
    }


    suspend fun getHealthMetricSummary(metric: String, range: String): String {
        val result: HealthMetricSummaryData = launchIntent(
            context,
            "com.vayunmathur.health",
            "com.vayunmathur.health.intents.GetMetricSummaryIntent",
            HealthMetricQuery(metric, range.ifBlank { "7d" }),
        )
        return summarizeHealthMetric(result)
    }
    suspend fun getScreentimeUsage(limit: Int): ScreentimeUsageData = launchIntent(
        context,
        "com.vayunmathur.screentime",
        "com.vayunmathur.screentime.intents.GetUsageIntent",
        ScreentimeUsageQuery(limit),
    )

    suspend fun getEducationProgress(): EducationProgressData =
        launchIntent<Unit, EducationProgressData>(
            context,
            "com.vayunmathur.education",
            "com.vayunmathur.education.intents.GetProgressIntent",
            Unit,
        )

    suspend fun getAstronomyTonight(latitude: Double?, longitude: Double?): String {
        val result: AstronomyTonightData = launchIntent(
            context,
            "com.vayunmathur.astronomy",
            "com.vayunmathur.astronomy.intents.TonightIntent",
            TonightQuery(latitude, longitude),
        )
        return summarizeAstronomyTonight(result)
    }
    suspend fun getWeatherForecast(location: String, days: Int): String {
        val result: WeatherForecastData = launchIntent(
            context,
            "com.vayunmathur.weather",
            "com.vayunmathur.weather.intents.GetForecastIntent",
            WeatherForecastQuery(location = location, days = days),
        )
        return summarizeWeatherForecast(result)
    }

    suspend fun translateText(text: String, targetLang: String, sourceLang: String): String {
        val result: TranslateResultData = launchIntent(
            context,
            "com.vayunmathur.translate",
            "com.vayunmathur.translate.intents.TranslateIntent",
            TranslateQuery(text, targetLang, sourceLang.takeIf { it.isNotBlank() }),
        )
        return summarizeTranslateResult(result)
    }

}
