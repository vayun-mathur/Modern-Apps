package com.vayunmathur.openassistant.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ToolRouterTest {
    @Test
    fun everyToolInCatalogHasARoutingPack() {
        assertEquals(78, ASSISTANT_TOOL_SPECS.size)
        for (spec in ASSISTANT_TOOL_SPECS) {
            assertNotNull(ToolRouter.packFor(spec.name), "missing routing pack for ${spec.name}")
        }
    }

    @Test
    fun alwaysIncludesCoreToolsAndCapsSelectedAtTopK() {
        val result = ToolRouter.route("set a timer for 10 minutes")
        val coreNames = result.coreTools.map { it.name }
        assertEquals(CORE_TOOL_NAMES, coreNames)
        assertTrue(result.selectedTools.size <= ToolRouter.DEFAULT_TOP_K)
        assertTrue(result.allTools.map { it.name }.containsAll(CORE_TOOL_NAMES))
        assertEquals(result.allTools.size, result.allTools.map { it.name }.toSet().size)
        assertFalse(result.isFallback)
    }

    @Test
    fun recallsEverySingleToolAcrossAll78SpecsInTop12() {
        val queries: Map<String, String> = mapOf(
            "get_notes" to "show my saved notes",
            "create_note" to "create a new note about groceries",
            "get_todos" to "list my open todo tasks",
            "create_todo" to "add a new task to my todo list",
            "complete_todo" to "mark the grocery task done",
            "get_contacts" to "list all my contacts",
            "create_contact" to "add a new contact for Alex",
            "get_calendar_events" to "what events are on my calendar tomorrow",
            "create_calendar_event" to "schedule a calendar meeting with Sam at 3pm",
            "get_family_locations" to "where is my family right now",
            "create_location_share_link" to "share my live location link for 1 hour",
            "search_music" to "search my music library for Daft Punk",
            "play_music" to "play the song Harder Better Faster",
            "search_emails" to "search my emails from Alice about invoices",
            "get_recent_emails" to "check my recent inbox emails",
            "get_local_current_date_time" to "what is the current date and time",
            "get_app_list" to "list my installed apps",
            "open_app" to "launch the calendar app",
            "send_message" to "send an sms text message to Bob",
            "make_phone_call" to "make a phone call to mom",
            "set_alarm" to "set an alarm for 6:30am",
            "set_timer" to "start a 5 minute countdown timer",
            "set_conversation_title" to "rename this conversation title",
            "get_weather" to "current weather at coordinates 37.77 -122.41",
            "get_weather_by_name" to "what is the weather in Seattle",
            "screentime_get_usage" to "show my screen time usage today",
            "render_ui" to "render an interactive ui card",
            "get_directions" to "get driving directions to the airport",
            "maps_search_places" to "find nearby coffee shops on maps",
            "maps_get_saved_places" to "show my saved places in maps",
            "get_ride_estimate" to "get a taxi ride estimate to downtown",
            "food_order_lookup" to "check if Joe's Pizza can deliver nearby",
            "calculator_evaluate" to "calculate 15% of 284 + 19",
            "calculator_convert_unit" to "convert 12 miles to kilometers",
            "search_contacts" to "find Sarah's phone number in contacts",
            "web_search" to "search the web for latest Vulkan specs",
            "web_read" to "read this url https://example.com/docs",
            "web_read_result" to "read the first search result",
            "find_conversations" to "find my recent communicate chat threads with Maya",
            "get_conversation_messages" to "read the last messages in that communicate thread",
            "draft_message" to "draft a text message reply to Noah",
            "send_message_v2" to "send text via communicate to Noah",
            "find_restaurants" to "find nearby sushi restaurants for food delivery",
            "get_restaurant_menu" to "show the restaurant menu for merchant 42",
            "food_get_cart" to "what is in my food cart",
            "food_set_cart" to "update my food cart with two tacos",
            "food_prepare_order" to "price my food order with tip and promo",
            "place_food_order" to "place my food order and checkout food",
            "get_food_orders" to "show my past food orders history",
            "search_products" to "search products in shop for wireless headphones",
            "get_product_detail" to "check product variants and size for that shop item",
            "shop_get_cart" to "view my shopping cart",
            "shop_add_to_cart" to "add that variant to my shop cart",
            "shop_remove_from_cart" to "remove that variant from my shop cart",
            "start_shop_checkout" to "checkout my shop cart",
            "get_shop_orders" to "show my past shop orders and shipment history",
            "get_memories" to "what do you remember about me",
            "education_get_progress" to "show my education learning progress",
            "news_search_headlines" to "search news headlines about robotics",
            "news_top_stories" to "show today's top news stories",
            "news_get_story" to "get details for that news story id",
            "news_read_article" to "read the full news article at https://news.example/1",
            "health_get_metric_summary" to "how many steps did I walk this week in health",
            "remove_memory" to "forget that memory about my old address",
            "add_to_memory" to "remember that I prefer oat milk",
            "astronomy_get_tonight" to "what planets and moon phase are in tonight's sky",
            "get_weather_forecast" to "give me the 5 day weather forecast for Tokyo",
            "appstore_search_apps" to "search the app store for a podcast app",
            "appstore_get_updates" to "check for available appstore updates",
            "travel_get_trips" to "show my upcoming travel trips and flights",
            "translate_text" to "translate good morning into Japanese",
            "photos_search_photos" to "find my photos from the beach album",
            "youpipe_get_subscriptions_latest" to "show latest videos from my youpipe subscriptions",
            "files_search_files" to "search my files for tax_2026.pdf",
            "music_get_now_playing" to "what song is currently playing in music",
            "music_get_playlists" to "list my music playlists",
            "music_get_playlist_tracks" to "show the tracks in my workout playlist",
            "games_get_achievements_summary" to "show my games hub achievements xp and streak",
        )
        assertEquals(78, queries.size)
        for ((expectedTool, query) in queries) {
            val result = ToolRouter.route(query)
            val names = result.allTools.map { it.name }
            assertTrue(
                expectedTool in names,
                "expected '$expectedTool' in top-12+core for '$query', got $names",
            )
        }
    }

    @Test
    fun balancesMultiDomainQueriesAcrossPacks() {
        val result = ToolRouter.route("check my calendar and text Sarah")
        val names = result.allTools.map { it.name }.toSet()
        assertFalse(result.isFallback)
        assertTrue(ToolDomainPack.CALENDAR_CLOCK in result.matchedPacks)
        assertTrue(ToolDomainPack.CONTACTS_MESSAGES_EMAIL in result.matchedPacks)
        assertTrue("get_calendar_events" in names, "missing calendar tool in $names")
        assertTrue(
            "draft_message" in names || "send_message" in names || "send_message_v2" in names,
            "missing messaging tool in $names",
        )

        val multi2 = ToolRouter.route("check the weather in Boston and order pizza for dinner")
        val names2 = multi2.allTools.map { it.name }.toSet()
        assertTrue("get_weather_by_name" in names2, "missing weather tool in $names2")
        assertTrue("find_restaurants" in names2, "missing food tool in $names2")
    }

    @Test
    fun generalKnowledgeQueriesUseCleanFallbackWithoutFalsePackHits() {
        val noToolQueries = listOf(
            "What is the capital of France?",
            "Explain how photosynthesis works in plants.",
            "Write a short haiku about autumn rain.",
            "Why is the sky blue during the day?",
            "Compare TCP and UDP networking protocols.",
        )
        for (query in noToolQueries) {
            val result = ToolRouter.route(query)
            assertTrue(result.isFallback, "expected fallback for general QA '$query', packs=${result.matchedPacks}")
            assertTrue(result.matchedPacks.isEmpty(), "expected empty packs for '$query', got ${result.matchedPacks}")
            assertTrue(result.allTools.map { it.name }.containsAll(CORE_TOOL_NAMES))
        }
    }

    @Test
    fun routingCompletesWellUnderOneMillisecondPerQuery() {
        val sampleQueries = listOf(
            "check my calendar and text Sarah",
            "find nearby sushi restaurants",
            "what is the weather in Tokyo",
            "Explain quantum entanglement",
        )
        // Warm up JIT briefly.
        repeat(100) { i -> ToolRouter.route(sampleQueries[i % sampleQueries.size]) }
        val iterations = 1_000
        val startNanos = System.nanoTime()
        repeat(iterations) { i -> ToolRouter.route(sampleQueries[i % sampleQueries.size]) }
        val avgMicros = (System.nanoTime() - startNanos) / 1_000.0 / iterations
        println("ToolRouter avg latency: ${String.format("%.2f", avgMicros)} us/query")
        assertTrue(avgMicros < 1_000.0, "routing took $avgMicros us/query (>= 1 ms)")
    }
}
