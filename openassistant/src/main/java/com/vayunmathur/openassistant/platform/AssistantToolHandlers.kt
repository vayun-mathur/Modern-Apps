package com.vayunmathur.openassistant.platform

import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.music.PlayMusicData
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.intents.todo.CompleteTodoData
import com.vayunmathur.library.intents.todo.GetTodosQuery
import com.vayunmathur.library.intents.todo.InsertTodoData
import com.vayunmathur.openassistant.data.MemoryDao
import com.vayunmathur.openassistant.domain.ToolArgs
import com.vayunmathur.openassistant.network.AssistantWebTools
import com.vayunmathur.openassistant.platform.AssistantDeviceTools
import com.vayunmathur.openassistant.platform.AssistantToolIntents

/** Mutable holder for the render_ui envelope a tool handler stashes. */
internal class PendingRenderUi {
    var value: String? = null
}

/**
 * The tool-name to handler table for [AssistantTools]. Kept in its own
 * file so AssistantTools.kt stays reviewable; every entry is a thin
 * adapter over [AssistantToolIntents]/[AssistantDeviceTools] plus the
 * host summarizers, with outputs already capped for the model context.
 */
internal fun assistantToolHandlers(
    intents: AssistantToolIntents,
    device: AssistantDeviceTools,
    webTools: AssistantWebTools,
    memoryDao: MemoryDao?,
    renderUiStash: PendingRenderUi,
    renderUi: (String, String) -> String,
    renderShopCart: (com.vayunmathur.library.intents.shop.CartData) -> Unit,
    shopCartLineText: (String, String, Int, Long, String) -> String,
): Map<String, suspend (ToolArgs) -> String> =
    mapOf(
        "get_notes" to { _ -> intents.runTool { intents.getNotes() } },
        "create_note" to { a ->
            intents.runTool {
                intents.insertNote(NoteData(a.string("title"), a.string("content")))
                "Success: Created note '${a.string("title")}'"
            }
        },
        "get_todos" to { a -> intents.runTool { intents.getTodos(GetTodosQuery(a.string("scope", "today"))) } },
        "create_todo" to { a ->
            intents.runTool {
                val title = a.string("title")
                intents.insertTodo(
                    InsertTodoData(
                        title = title,
                        notes = a.string("notes"),
                        dueAt = a.number("due").toLong().takeIf { it > 0 },
                        priority = a.number("priority").toInt(),
                    ),
                )
                "Success: Created task '$title'"
            }
        },
        "complete_todo" to { a ->
            intents.runTool {
                if (intents.completeTodo(CompleteTodoData(a.string("id"), a.string("title")))) {
                    "Success: Marked the task done"
                } else {
                    "Error: No matching open task"
                }
            }
        },
        "get_contacts" to { _ -> intents.runTool { intents.getContacts() } },
        "create_contact" to { a ->
            intents.runTool {
                intents.insertContact(ContactData(a.string("name"), a.string("phone_number")))
                "Success: Created contact '${a.string("name")}'"
            }
        },
        "get_calendar_events" to { _ -> intents.runTool { intents.getCalendarEvents() } },
        "create_calendar_event" to { a ->
            intents.runTool {
                val title = a.string("title")
                intents.insertCalendarEvent(
                    EventData(title, a.number("start").toLong(), a.number("end").toLong(), a.string("location")),
                )
                "Success: Created event '$title'"
            }
        },
        "get_family_locations" to { _ -> intents.runTool { intents.getFamilyLocations() } },
        "create_location_share_link" to { a ->
            intents.runTool { intents.createLocationShareLink(a.string("name"), a.number("duration_millis")) }
        },
        "search_music" to { a -> intents.runTool { intents.searchMusic(a.string("query")) } },
        "play_music" to { a ->
            intents.runTool {
                intents.playMusic(PlayMusicData(a.number("id").toLong(), a.string("type")))
                "Success: Playing music"
            }
        },
        "music_get_now_playing" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform
                    .summarizeNowPlaying(intents.getMusicNowPlaying())
            }
        },
        "music_get_playlists" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 10
                com.vayunmathur.openassistant.platform.summarizePlaylists(
                    intents.getMusicPlaylists(a.string("query"), limit),
                )
            }
        },
        "music_get_playlist_tracks" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 10
                com.vayunmathur.openassistant.platform.summarizePlaylistTracks(
                    intents.getMusicPlaylistTracks(
                        a.number("playlist_id").toLong(),
                        a.string("query"),
                        limit,
                    ),
                )
            }
        },
        "search_emails" to { a -> intents.runTool { intents.searchEmails(a.string("query")) } },
        "get_recent_emails" to { _ -> intents.runTool { intents.getRecentEmails() } },
        "get_local_current_date_time" to { _ -> device.getLocalCurrentDateTime() },
        "get_app_list" to { _ -> device.getAppList() },
        "open_app" to { a -> device.openApp(a.string("package_id"), intents::handleMissingApp) },
        "send_message" to { a -> device.sendMessage(a.string("recipient"), a.string("message")) },
        "make_phone_call" to { a -> device.makePhoneCall(a.string("recipient")) },
        "set_alarm" to { a ->
            val hour = a.number("hour").toInt()
            val minute = a.number("minute").toInt()
            intents.runTool {
                intents.setAlarm(SetAlarmData(hour, minute, a.string("label")))
                "Success: Alarm set for %02d:%02d".format(hour, minute)
            }
        },
        "set_timer" to { a ->
            val seconds = a.number("seconds").toInt()
            intents.runTool {
                intents.setTimer(SetTimerData(seconds, a.string("label")))
                "Success: Timer started for ${seconds}s"
            }
        },
        "set_conversation_title" to { a -> device.setConversationTitle(a.string("new_title")) },
        "get_weather" to { a ->
            intents.runTool { intents.getWeather(a.number("latitude"), a.number("longitude")) }
        },
        "get_weather_by_name" to { a -> intents.runTool { intents.getWeatherByName(a.string("location")) } },
        "health_get_metric_summary" to { a ->
            intents.runTool {
                intents.getHealthMetricSummary(a.string("metric"), a.string("range", "7d"))
            }
        },
        "calculator_evaluate" to { a ->
            intents.runTool { intents.calculatorEvaluate(a.string("expression")) }
        },
        "calculator_convert_unit" to { a ->
            intents.runTool {
                intents.calculatorConvertUnit(
                    a.number("value"),
                    a.string("from_unit"),
                    a.string("to_unit"),
                )
            }
        },
        "screentime_get_usage" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeScreentimeUsage(
                    intents.getScreentimeUsage(
                        com.vayunmathur.library.intents.screentime.ScreentimeUsageQuery.MAX_TOP_APPS,
                    ),
                )
            }
        },
        "education_get_progress" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform
                    .summarizeEducationProgress(intents.getEducationProgress())
            }
        },
        "news_search_headlines" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeNewsHeadlines(
                    intents.searchNewsHeadlines(
                        a.string("query"),
                        a.string("category").takeIf { it.isNotBlank() },
                        limit,
                    ),
                )
            }
        },
        "news_top_stories" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeNewsHeadlines(
                    intents.topNewsStories(a.string("category").takeIf { it.isNotBlank() }, limit),
                )
            }
        },
        "news_get_story" to { a ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeNewsStory(
                    intents.getNewsStory(a.string("story_id")),
                )
            }
        },
        "news_read_article" to { a ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeNewsArticle(
                    intents.readNewsArticle(a.string("url"), a.number("offset").toInt()),
                )
            }
        },
        "astronomy_get_tonight" to { a ->
            intents.runTool {
                intents.getAstronomyTonight(a.numberOrNull("latitude"), a.numberOrNull("longitude"))
            }
        },
        "get_weather_forecast" to { a ->
            intents.runTool {
                val days = a.number("days").toInt().takeIf { it > 0 } ?: 3
                intents.getWeatherForecast(a.string("location"), days)
            }
        },
        "photos_search_photos" to { a ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizePhotoSearch(
                    intents.searchPhotos(
                        com.vayunmathur.library.intents.photos.PhotoSearchQuery(
                            query = a.string("query"),
                            album = a.string("album").takeIf { it.isNotBlank() },
                            fromMillis = a.number("from_millis").toLong().takeIf { it > 0 },
                            toMillis = a.number("to_millis").toLong().takeIf { it > 0 },
                            limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5,
                        ),
                    ),
                )
            }
        },
        "youpipe_get_subscriptions_latest" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeYouPipeLatest(
                    intents.getYouPipeSubscriptionsLatest(
                        a.string("query"),
                        a.string("category"),
                        limit,
                    ),
                )
            }
        },
        "files_search_files" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeFileHits(
                    intents.searchFiles(a.string("query"), limit),
                )
            }
        },
        "games_get_achievements_summary" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeAchievementSummary(
                    intents.getGamesAchievementsSummary(),
                )
            }
        },
        "get_directions" to { a ->
            intents.runTool {
                intents.getDirections(
                    a.number("from_lat"),
                    a.number("from_lng"),
                    a.number("to_lat"),
                    a.number("to_lng"),
                    a.string("mode", "drive"),
                )
            }
        },
        "maps_search_places" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                val nearLat = a.number("near_lat")
                val nearLng = a.number("near_lng")
                // Optional numbers coerce to 0 when absent; 0,0 is not a bias the user
                // asked for, so only forward a pair the model actually supplied non-zero.
                intents.searchPlaces(
                    com.vayunmathur.library.intents.maps.MapsPlaceSearchQuery(
                        query = a.string("query"),
                        nearLat = nearLat.takeIf { it != 0.0 },
                        nearLng = nearLng.takeIf { it != 0.0 },
                        category = a.string("category").takeIf { it.isNotBlank() },
                        limit = limit,
                    ),
                )
            }
        },
        "maps_get_saved_places" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 10
                intents.getSavedPlaces(
                    com.vayunmathur.library.intents.maps.SavedPlacesQuery(
                        query = a.string("query").takeIf { it.isNotBlank() },
                        limit = limit,
                    ),
                )
            }
        },
        "get_ride_estimate" to { a ->
            intents.runTool {
                intents.getRideEstimate(
                    a.number("pickup_lat"),
                    a.number("pickup_lng"),
                    a.number("dest_lat"),
                    a.number("dest_lng"),
                    a.string("pickup_label"),
                    a.string("dest_label"),
                )
            }
        },
        "food_order_lookup" to { a ->
            intents.runTool {
                intents.foodOrderLookup(
                    a.string("name"),
                    a.number("lat"),
                    a.number("lng"),
                    a.string("address"),
                )
            }
        },
        "search_contacts" to { a -> intents.runTool { intents.searchContacts(a.string("query")) } },
        "find_conversations" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                val list = intents.findConversations(a.string("query"), limit)
                if (list.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.listPicker(
                            "Conversations",
                            list.map {
                                PickerItem(
                                    it.threadKey,
                                    it.displayName?.takeIf { n -> n.isNotBlank() } ?: it.address,
                                    "${it.line} · ${it.snippet.take(60)}",
                                )
                            },
                            actionName = "pick.conversation",
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeConversations(list)
            }
        },
        "get_conversation_messages" to { a ->
            intents.runTool {
                val limit =
                    (a.number("limit").toInt().takeIf { it > 0 } ?: 10)
                        .coerceAtMost(MAX_CONVERSATION_MESSAGES)
                com.vayunmathur.openassistant.platform.summarizeConversationMessages(
                    intents.getConversationMessages(a.string("thread_key"), limit),
                )
            }
        },
        "draft_message" to { a ->
            renderUiStash.value =
                A2uiTemplates.messageComposer(
                    a.string("recipient_name"),
                    a.string("address"),
                    a.string("line"),
                    a.string("body"),
                    a.string("thread_remote_id").takeIf { it.isNotBlank() },
                )
            "Composer shown. Nothing has been sent; the user reviews, edits and taps Send."
        },
        "send_message_v2" to { a ->
            intents.runTool {
                val result =
                    intents.sendMessageV2(
                        com.vayunmathur.library.intents.communicate.SendMessageRequest(
                            a.string("address"),
                            a.string("line"),
                            a.string("body"),
                            a.string("thread_remote_id").takeIf { it.isNotBlank() },
                        ),
                    )
                if (!result.success && result.error == "GOOGLE_VOICE_REQUIRES_ACTIVITY") {
                    renderUiStash.value =
                        A2uiTemplates.resultCard(
                            "Open in Communicate",
                            listOf("Send Google Voice messages in Communicate."),
                            actionLabel = "Open conversation",
                            actionName = "open.conversation",
                            actionContext =
                                mapOf(
                                    "address" to a.string("address"),
                                    "line" to a.string("line"),
                                ),
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeSendResult(result)
            }
        },
        "find_restaurants" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                val list =
                    intents.findRestaurants(
                        a.string("query"),
                        a.number("lat"),
                        a.number("lng"),
                        limit,
                    )
                if (list.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.listPicker(
                            "Restaurants",
                            list.map {
                                PickerItem(
                                    it.id.toString(),
                                    it.name,
                                    "${if (it.isOpen) "Open" else "Closed"} · ${it.address.take(50)}",
                                    it.imageUrl.takeIf { u -> u.isNotBlank() },
                                )
                            },
                            actionName = "pick.restaurant",
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeRestaurants(list)
            }
        },
        "get_restaurant_menu" to { a ->
            intents.runTool {
                val menu = intents.getRestaurantMenu(a.number("merchant_id").toInt())
                if (menu.error == null && menu.items.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.foodMenu(
                            menu.merchantName,
                            menu.merchantId,
                            menu.items.take(24).map {
                                MenuItemRow(it.id, it.name, it.priceCents, it.available)
                            },
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeMenu(menu)
            }
        },
        "food_get_cart" to { _ ->
            intents.runTool {
                val cart = intents.getFoodCart()
                if (cart.error == null && cart.items.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.foodCart(
                            cart.merchantName,
                            cart.merchantId,
                            cart.items.map { CartLineRow(it.itemId, it.name, it.qty, it.lineTotalCents) },
                            cart.totalCents,
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeFoodCart(cart)
            }
        },
        "food_set_cart" to { a ->
            val items =
                com.vayunmathur.openassistant.platform
                    .parseSetCartItems(a.string("items_json"))
                    ?: return@to "Error: items_json must be a JSON array of {itemId, qty, modifierIds}"
            intents.runTool {
                val cart = intents.setFoodCart(a.number("merchant_id").toInt(), items)
                // Light write (design §2): executed immediately, always rendered back.
                if (cart.error == null) {
                    renderUiStash.value =
                        A2uiTemplates.foodCart(
                            cart.merchantName,
                            cart.merchantId,
                            cart.items.map { CartLineRow(it.itemId, it.name, it.qty, it.lineTotalCents) },
                            cart.totalCents,
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeFoodCart(cart)
            }
        },
        "food_prepare_order" to { a ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeOrderSummary(
                    intents.prepareFoodOrder(
                        com.vayunmathur.library.intents.fooddelivery.PrepareOrder(
                            merchantId = a.number("merchant_id").toInt(),
                            isPickup = a.number("is_pickup").toInt() == 1,
                            addressId = a.string("address_id").takeIf { it.isNotBlank() },
                            tipCents = a.number("tip_cents").toInt(),
                            promo = a.string("promo").takeIf { it.isNotBlank() },
                        ),
                    ),
                )
            }
        },
        "place_food_order" to { a ->
            intents.runTool {
                val summary =
                    intents.prepareFoodOrder(
                        com.vayunmathur.library.intents.fooddelivery.PrepareOrder(
                            merchantId = a.number("merchant_id").toInt(),
                        ),
                    )
                if (summary.error == null) {
                    renderUiStash.value =
                        A2uiTemplates.foodOrderSummary(
                            summary.merchantName,
                            summary.items.map { "${it.name} × ${it.qty} — ${formatCents(it.lineTotalCents)}" },
                            summary.subtotalCents,
                            summary.tipCents,
                            summary.totalCents,
                            summary.checkoutDeepLink,
                            summary.merchantId,
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeOrderSummary(summary) +
                    " Show the user this summary; they place the order in FoodDelivery."
            }
        },
        "get_food_orders" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform
                    .summarizeFoodOrders(intents.getFoodOrders())
            }
        },
        "search_products" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                val list = intents.searchProducts(a.string("query"), limit)
                // One product card per call would flood the chat; the first hit's card
                // demonstrates variants/stepper, the rest stay model-readable text.
                list.firstOrNull()?.let { first ->
                    intents
                        .getProductDetail(first.shopDomain, first.productId, first.variantId)
                        .takeIf { it.error == null && it.variants.isNotEmpty() }
                        ?.let { detail ->
                            renderUiStash.value =
                                A2uiTemplates.productCard(
                                    detail.title,
                                    detail.storeName,
                                    detail.shopDomain,
                                    detail.imageUrl,
                                    detail.variants.map {
                                        ProductVariantRow(it.variantId, it.title, it.price, it.currency, it.available)
                                    },
                                )
                        }
                }
                com.vayunmathur.openassistant.platform
                    .summarizeProducts(list)
            }
        },
        "get_product_detail" to { a ->
            intents.runTool {
                val detail =
                    intents.getProductDetail(
                        a.string("shop_domain"),
                        a.string("product_id"),
                        a.string("variant_id").takeIf { it.isNotBlank() },
                    )
                if (detail.error == null && detail.variants.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.productCard(
                            detail.title,
                            detail.storeName,
                            detail.shopDomain,
                            detail.imageUrl,
                            detail.variants.map {
                                ProductVariantRow(it.variantId, it.title, it.price, it.currency, it.available)
                            },
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeProductDetail(detail)
            }
        },
        "shop_get_cart" to { _ ->
            intents.runTool {
                val cart = intents.getShopCart()
                if (cart.error == null && cart.totalItems > 0) {
                    renderShopCart(cart)
                }
                com.vayunmathur.openassistant.platform
                    .summarizeShopCart(cart)
            }
        },
        "shop_add_to_cart" to { a ->
            val quantity = a.number("quantity").toInt().takeIf { it > 0 } ?: 1
            intents.runTool {
                val cart =
                    intents.addToShopCart(
                        com.vayunmathur.library.intents.shop.AddToCartRequest(
                            a.string("shop_domain"),
                            a.string("variant_id"),
                            quantity,
                        ),
                    )
                // Light write: executed once, cart rendered back, never auto-retried.
                if (cart.error == null) {
                    renderShopCart(cart)
                }
                com.vayunmathur.openassistant.platform
                    .summarizeShopCart(cart)
            }
        },
        "shop_remove_from_cart" to { a ->
            intents.runTool {
                val cart = intents.removeFromShopCart(a.string("variant_id"))
                if (cart.error == null) {
                    renderShopCart(cart)
                }
                com.vayunmathur.openassistant.platform
                    .summarizeShopCart(cart)
            }
        },
        "start_shop_checkout" to { a ->
            intents.runTool {
                val cart = intents.getShopCart()
                val store = cart.stores.firstOrNull { it.shopDomain == a.string("shop_domain") }
                if (cart.error == null && store != null && store.lines.isNotEmpty()) {
                    renderUiStash.value =
                        A2uiTemplates.shopCheckoutSummary(
                            store.storeName,
                            store.shopDomain,
                            store.lines.map { line ->
                                shopCartLineText(
                                    line.title,
                                    line.variantTitle,
                                    line.quantity,
                                    line.price,
                                    line.currency,
                                )
                            },
                        )
                }
                com.vayunmathur.openassistant.platform
                    .summarizeShopCart(cart) +
                    " Show the user this summary; they check out in Shop. This is not a paid order."
            }
        },
        "get_shop_orders" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform
                    .summarizeShopOrders(intents.getShopOrders())
            }
        },
        "appstore_search_apps" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeAppStoreApps(
                    intents.searchAppStoreApps(a.string("query"), limit),
                )
            }
        },
        "appstore_get_updates" to { _ ->
            intents.runTool {
                com.vayunmathur.openassistant.platform.summarizeAppStoreUpdates(
                    intents.getAppStoreUpdates(),
                )
            }
        },
        "web_search" to { a ->
            val count = a.number("count").toInt().takeIf { it > 0 } ?: 5
            webTools.webSearch(a.string("query"), count, a.string("kind", "text"))
        },
        "web_read" to { a -> webTools.webRead(a.string("url")) },
        "web_read_result" to { a ->
            webTools.webReadResult(a.number("index").toInt(), a.number("offset").toInt())
        },
        "render_ui" to { a -> renderUi(a.string("components_json"), a.string("data_json")) },
        "translate_text" to { a ->
            intents.runTool {
                intents.translateText(a.string("text"), a.string("target_lang"), a.string("source_lang"))
            }
        },
        "get_memories" to { _ -> intents.runTool { device.getMemories(memoryDao) } },
        "remove_memory" to { a -> intents.runTool { device.removeMemory(memoryDao, a.number("id")) } },
        "add_to_memory" to { a -> intents.runTool { device.addToMemory(memoryDao, a.string("content")) } },
        "travel_get_trips" to { a ->
            intents.runTool {
                val limit = a.number("limit").toInt().takeIf { it > 0 } ?: 5
                com.vayunmathur.openassistant.platform.summarizeTripSummaries(
                    intents.getTravelTrips(a.string("when", "upcoming"), limit),
                )
            }
        },
    )
