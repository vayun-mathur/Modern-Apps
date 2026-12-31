package com.vayunmathur.openassistant.domain

/** Message role used for compact inline tool-activity rows rendered directly above an assistant reply. */
const val TOOL_ACTIVITY_ROLE = "tool_activity"

/**
 * Human-readable in-progress and completed activity labels for every registered assistant tool.
 *
 * Pure Kotlin (`domain/`) so both the runtime service and unit tests can format labels without
 * Android resources. Unknown tool names fall back to a humanized phrase and never emit raw
 * `snake_case`.
 */
object ToolActivityLabels {
    private val LABELS: Map<String, Pair<String, String>> =
        mapOf(
            "web_search" to ("Searching the internet…" to "Searched the internet"),
            "web_read" to ("Reading webpage…" to "Read webpage"),
            "web_read_result" to ("Reading webpage…" to "Read webpage"),
            "get_notes" to ("Reading notes…" to "Read notes"),
            "create_note" to ("Creating note…" to "Created note"),
            "get_todos" to ("Reading to-dos…" to "Read to-dos"),
            "create_todo" to ("Creating to-do…" to "Created to-do"),
            "complete_todo" to ("Completing to-do…" to "Completed to-do"),
            "toggle_todo" to ("Updating to-do…" to "Updated to-do"),
            "get_contacts" to ("Reading contacts…" to "Read contacts"),
            "search_contacts" to ("Reading contacts…" to "Read contacts"),
            "create_contact" to ("Creating contact…" to "Created contact"),
            "get_calendar_events" to ("Checking calendar…" to "Checked calendar"),
            "create_calendar_event" to ("Creating calendar event…" to "Created calendar event"),
            "get_family_locations" to ("Checking family locations…" to "Checked family locations"),
            "create_location_share_link" to ("Creating location link…" to "Created location link"),
            "search_music" to ("Searching music…" to "Searched music"),
            "play_music" to ("Playing music…" to "Played music"),
            "music_get_now_playing" to ("Checking now playing…" to "Checked now playing"),
            "music_get_playlists" to ("Reading playlists…" to "Read playlists"),
            "music_get_playlist_tracks" to ("Reading playlist tracks…" to "Read playlist tracks"),
            "search_emails" to ("Searching emails…" to "Searched emails"),
            "get_recent_emails" to ("Reading emails…" to "Read emails"),
            "get_local_current_date_time" to ("Checking date and time…" to "Checked date and time"),
            "get_app_list" to ("Checking installed apps…" to "Checked installed apps"),
            "open_app" to ("Opening app…" to "Opened app"),
            "send_message" to ("Sending message…" to "Sent message"),
            "send_message_v2" to ("Sending message…" to "Sent message"),
            "draft_message" to ("Drafting message…" to "Drafted message"),
            "find_conversations" to ("Searching messages…" to "Searched messages"),
            "get_conversation_messages" to ("Reading messages…" to "Read messages"),
            "make_phone_call" to ("Starting phone call…" to "Started phone call"),
            "set_alarm" to ("Setting alarm…" to "Set alarm"),
            "set_timer" to ("Setting timer…" to "Set timer"),
            "set_conversation_title" to ("Updating chat title…" to "Updated chat title"),
            "get_weather" to ("Checking weather…" to "Checked weather"),
            "get_weather_by_name" to ("Checking weather…" to "Checked weather"),
            "get_weather_by_latlon" to ("Checking weather…" to "Checked weather"),
            "get_current_weather" to ("Checking weather…" to "Checked weather"),
            "get_weather_forecast" to ("Checking weather forecast…" to "Checked weather forecast"),
            "screentime_get_usage" to ("Checking screen time…" to "Checked screen time"),
            "render_ui" to ("Rendering card…" to "Rendered card"),
            "get_directions" to ("Getting directions…" to "Got directions"),
            "maps_search_places" to ("Searching places…" to "Searched places"),
            "maps_get_saved_places" to ("Reading saved places…" to "Read saved places"),
            "get_ride_estimate" to ("Checking ride estimate…" to "Checked ride estimate"),
            "food_order_lookup" to ("Checking restaurant…" to "Checked restaurant"),
            "find_restaurants" to ("Searching restaurants…" to "Searched restaurants"),
            "get_restaurant_menu" to ("Reading restaurant menu…" to "Read restaurant menu"),
            "food_get_cart" to ("Checking food cart…" to "Checked food cart"),
            "food_set_cart" to ("Updating food cart…" to "Updated food cart"),
            "food_prepare_order" to ("Preparing food order…" to "Prepared food order"),
            "place_food_order" to ("Preparing food checkout…" to "Prepared food checkout"),
            "get_food_orders" to ("Reading food orders…" to "Read food orders"),
            "calculator_evaluate" to ("Calculating…" to "Calculated"),
            "calculator_convert_unit" to ("Converting units…" to "Converted units"),
            "search_products" to ("Searching products…" to "Searched products"),
            "get_product_detail" to ("Checking product details…" to "Checked product details"),
            "shop_get_cart" to ("Checking shopping cart…" to "Checked shopping cart"),
            "shop_add_to_cart" to ("Adding to cart…" to "Added to cart"),
            "shop_remove_from_cart" to ("Removing from cart…" to "Removed from cart"),
            "start_shop_checkout" to ("Starting checkout…" to "Started checkout"),
            "get_shop_orders" to ("Reading shop orders…" to "Read shop orders"),
            "get_memories" to ("Checking memories…" to "Checked memories"),
            "add_to_memory" to ("Saving memory…" to "Saved memory"),
            "remove_memory" to ("Removing memory…" to "Removed memory"),
            "education_get_progress" to ("Checking learning progress…" to "Checked learning progress"),
            "news_search_headlines" to ("Searching news…" to "Searched news"),
            "news_top_stories" to ("Checking top news…" to "Checked top news"),
            "news_get_story" to ("Reading news story…" to "Read news story"),
            "news_read_article" to ("Reading news article…" to "Read news article"),
            "get_news" to ("Searching news…" to "Searched news"),
            "search_news" to ("Searching news…" to "Searched news"),
            "health_get_metric_summary" to ("Checking health data…" to "Checked health data"),
            "astronomy_get_tonight" to ("Checking tonight's sky…" to "Checked tonight's sky"),
            "appstore_search_apps" to ("Searching apps…" to "Searched apps"),
            "appstore_get_updates" to ("Checking app updates…" to "Checked app updates"),
            "travel_get_trips" to ("Checking trips…" to "Checked trips"),
            "translate_text" to ("Translating text…" to "Translated text"),
            "photos_search_photos" to ("Searching photos…" to "Searched photos"),
            "youpipe_get_subscriptions_latest" to ("Checking subscriptions…" to "Checked subscriptions"),
            "files_search_files" to ("Searching files…" to "Searched files"),
            "games_get_achievements_summary" to ("Checking game achievements…" to "Checked game achievements"),
        )

    /** Label shown while [toolName] is actively running (e.g., `"Searching the internet…"`). */
    fun inProgressLabel(
        toolName: String,
        args: Map<String, String> = emptyMap(),
    ): String {
        val normalized = toolName.trim()
        if (normalized == "web_search" && isNewsSearch(args)) return "Searching the news…"
        return LABELS[normalized]?.first ?: "Using ${humanize(toolName)}…"
    }

    /** Label shown once [toolName] completes (e.g., `"Searched the internet"`). */
    fun completedLabel(
        toolName: String,
        args: Map<String, String> = emptyMap(),
    ): String {
        val normalized = toolName.trim()
        if (normalized == "web_search" && isNewsSearch(args)) return "Searched the news"
        return LABELS[normalized]?.second ?: "Used ${humanize(toolName)}"
    }

    /** True when [toolName] has a curated label rather than the generic humanized fallback. */
    internal fun hasCuratedLabel(toolName: String): Boolean = toolName.trim() in LABELS

    internal fun isNewsSearch(args: Map<String, String>): Boolean =
        args["kind"]?.trim().equals("news", ignoreCase = true)

    private fun humanize(toolName: String): String =
        toolName
            .trim()
            .replace('_', ' ')
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { it.lowercase() }
            .ifEmpty { "tool" }
}

/** Tracks live and completed tool-activity labels across a single assistant turn. */
class ToolActivityTracker {
    private data class Entry(
        val key: String,
        var label: String,
        var completed: Boolean,
    )

    private val entries = mutableListOf<Entry>()

    private fun entryKey(
        toolName: String,
        args: Map<String, String>,
    ): String {
        val normalized = toolName.trim()
        return if (normalized == "web_search" && ToolActivityLabels.isNewsSearch(args)) {
            "web_search:news"
        } else {
            normalized
        }
    }

    @Synchronized
    fun onStart(
        toolName: String,
        args: Map<String, String> = emptyMap(),
    ): String {
        entries +=
            Entry(
                key = entryKey(toolName, args),
                label = ToolActivityLabels.inProgressLabel(toolName, args),
                completed = false,
            )
        return format()
    }

    @Synchronized
    fun onEnd(
        toolName: String,
        args: Map<String, String> = emptyMap(),
    ): String {
        val key = entryKey(toolName, args)
        val completed = ToolActivityLabels.completedLabel(toolName, args)
        val idx = entries.indexOfLast { it.key == key && !it.completed }
        if (idx >= 0) {
            entries[idx].label = completed
            entries[idx].completed = true
        } else {
            entries += Entry(key, completed, completed = true)
        }
        return format()
    }

    @Synchronized
    fun format(): String {
        val deduped = LinkedHashSet<String>(entries.size)
        for (entry in entries) {
            deduped.add(entry.label)
        }
        return deduped.joinToString("\n")
    }
}
