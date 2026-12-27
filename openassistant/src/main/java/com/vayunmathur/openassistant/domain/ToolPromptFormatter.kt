package com.vayunmathur.openassistant.domain

/** Wire format used to declare tools inside the system prompt header. */
enum class ToolPromptFormat {
    /** Full Gemma 4 `<|tool>declaration:...` format matching baked `gemma4_prefix.kv`. */
    LEGACY_GEMMA4,

    /** Compact single-line declarations for all tools with untruncated descriptions. */
    COMPACT,

    /** Compact declarations restricted to core + query-routed top-K tools via [ToolRouter]. */
    COMPACT_ROUTED,
}

/** Result of rendering a system prompt header with tool declarations. */
data class ToolPromptResult(
    val header: String,
    val declaredTools: String,
    val selectedSpecs: List<ToolSpec>,
    val routeResult: ToolRouteResult?,
)

/** Character-count comparison between legacy, compact-all, and compact-routed headers. */
data class ToolPromptCompactionMetrics(
    val legacyHeaderChars: Int,
    val compactHeaderChars: Int,
    val routedHeaderChars: Int,
    val legacyToolsChars: Int,
    val compactToolsChars: Int,
    val routedToolsChars: Int,
) {
    val compactHeaderReduction: Double
        get() = 1.0 - compactHeaderChars.toDouble() / legacyHeaderChars.toDouble()

    val routedHeaderReduction: Double
        get() = 1.0 - routedHeaderChars.toDouble() / legacyHeaderChars.toDouble()

    val compactToolsReduction: Double
        get() = 1.0 - compactToolsChars.toDouble() / legacyToolsChars.toDouble()
}

/**
 * Formats [ToolSpec] declarations in either legacy Gemma 4 syntax (byte-identical to
 * `declareGemma4Tools` and the baked `gemma4_prefix.kv` input) or compact syntax that strips
 * empty `{description:<|"|><|"|>,type:<|"|>}` parameter wrappers while restoring complete,
 * untruncated descriptions for every tool.
 */
object ToolPromptFormatter {
    private const val GEMMA_QUOTE = "<|\"|>"

    /** Untruncated, crisp description for every tool in [ASSISTANT_TOOL_SPECS]. */
    val UNTRUNCATED_DESCRIPTIONS: Map<String, String> = mapOf(
        "get_notes" to "List saved notes (max 20, excerpts).",
        "create_note" to "Create a new note in Notes.",
        "get_todos" to "List open tasks (max 50, optional scope).",
        "create_todo" to "Create a new task in Todo.",
        "complete_todo" to "Mark an open task done by id or title.",
        "get_contacts" to "List contacts (max 50; prefer search_contacts).",
        "create_contact" to "Create a new contact with name and phone number.",
        "get_calendar_events" to "List upcoming calendar events (max 50).",
        "create_calendar_event" to "Create a new calendar event.",
        "get_family_locations" to "Get shared family member locations.",
        "create_location_share_link" to "Create a temporary location-sharing link.",
        "search_music" to "Search local music library (max 20).",
        "play_music" to "Play a music item by id and type.",
        "search_emails" to "Search emails by query (max 10).",
        "get_recent_emails" to "Get recent inbox emails (max 10).",
        "get_local_current_date_time" to "Get the current local date and time.",
        "get_app_list" to "List installed Android apps (max 100).",
        "open_app" to "Open an installed app by package id.",
        "send_message" to "Send an SMS message to a recipient.",
        "make_phone_call" to "Call a phone number.",
        "set_alarm" to "Set a Clock alarm at hour and minute.",
        "set_timer" to "Start a Clock countdown timer in seconds.",
        "set_conversation_title" to "Set the current conversation title.",
        "get_weather" to "Get current weather at latitude and longitude.",
        "get_weather_by_name" to "Get current weather for a named city or place.",
        "screentime_get_usage" to "Get screen time total and top 5 apps.",
        "render_ui" to "Render an interactive A2UI card.",
        "get_directions" to "Get route directions between two coordinates.",
        "maps_search_places" to "Search Maps places and return coordinates.",
        "maps_get_saved_places" to "List saved Maps places and coordinates.",
        "get_ride_estimate" to "Get taxi fare and ETA estimate.",
        "food_order_lookup" to "Check if a restaurant supports delivery nearby.",
        "calculator_evaluate" to "Evaluate a mathematical expression.",
        "calculator_convert_unit" to "Convert a numeric value between units.",
        "search_contacts" to "Search contacts by name or phone query.",
        "web_search" to "Search the web or news for current facts.",
        "web_read" to "Fetch and read a web page by URL.",
        "web_read_result" to "Read a hit from the last web_search by index.",
        "find_conversations" to "Find Communicate chat threads by query.",
        "get_conversation_messages" to "Get recent messages in a chat thread.",
        "draft_message" to "Show a Communicate message composer card.",
        "send_message_v2" to "Send a message via Communicate.",
        "find_restaurants" to "Find nearby restaurants for food delivery.",
        "get_restaurant_menu" to "Get a restaurant menu with item ids and prices.",
        "food_get_cart" to "Get the current FoodDelivery cart.",
        "food_set_cart" to "Replace the FoodDelivery cart items.",
        "food_prepare_order" to "Price the FoodDelivery cart with tip or promo.",
        "place_food_order" to "Show food order summary for checkout in app.",
        "get_food_orders" to "List past FoodDelivery orders.",
        "search_products" to "Search the Shop product catalog.",
        "get_product_detail" to "Get product variants and prices in Shop.",
        "shop_get_cart" to "Get the current Shop cart.",
        "shop_add_to_cart" to "Add a product variant to the Shop cart.",
        "shop_remove_from_cart" to "Remove a variant from the Shop cart.",
        "start_shop_checkout" to "Show Shop cart summary for checkout in app.",
        "get_shop_orders" to "List past Shop orders.",
        "get_memories" to "Get stored user memories (last 100).",
        "education_get_progress" to "Get Education learning progress summary.",
        "news_search_headlines" to "Search News headlines by query or category.",
        "news_top_stories" to "Get top News stories by category.",
        "news_get_story" to "Get details for a News story by story_id.",
        "news_read_article" to "Read a News article by URL (paged 3000 chars).",
        "health_get_metric_summary" to "Get aggregate Health metric summary.",
        "remove_memory" to "Delete a stored user memory by id.",
        "add_to_memory" to "Save a new fact to user memory.",
        "astronomy_get_tonight" to "Get tonight's sky and astronomy highlights.",
        "get_weather_forecast" to "Get multi-day and hourly weather forecast.",
        "appstore_search_apps" to "Search apps in the AppStore catalog.",
        "appstore_get_updates" to "Get available AppStore app updates.",
        "travel_get_trips" to "List upcoming or past Travel trip summaries.",
        "translate_text" to "Translate text into a target language.",
        "photos_search_photos" to "Search photo metadata (never image bytes).",
        "youpipe_get_subscriptions_latest" to "Get latest videos from YouPipe subscriptions.",
        "files_search_files" to "Search device files by filename.",
        "music_get_now_playing" to "Get the currently playing Music track.",
        "music_get_playlists" to "List Music playlists with track counts.",
        "music_get_playlist_tracks" to "List tracks in one Music playlist.",
        "games_get_achievements_summary" to "Get Games Hub level, XP, and streak summary.",
    )

    /** Returns the untruncated description for [spec]. */
    fun descriptionFor(spec: ToolSpec): String = UNTRUNCATED_DESCRIPTIONS[spec.name] ?: spec.description

    /**
     * Compact single-tool declaration: `<|tool>name(a:s*,b:n) Description.<tool|>`.
     * Parameters are sorted alphabetically to match Gemma's `dictsort` convention.
     * Suffix `*` marks required parameters; types are `s` (STRING) or `n` (NUMBER).
     * Empty parameter descriptions are omitted completely.
     */
    fun formatCompactTool(spec: ToolSpec): String = buildString {
        append("<|tool>")
        append(spec.name)
        append('(')
        val sorted = spec.params.sortedBy { it.name }
        for ((index, param) in sorted.withIndex()) {
            if (index > 0) append(',')
            append(param.name)
            append(':')
            append(if (param.type == ToolParamType.NUMBER) 'n' else 's')
            if (param.required) append('*')
            if (param.description.isNotBlank()) {
                append('(').append(param.description).append(')')
            }
        }
        append(") ")
        append(descriptionFor(spec))
        append("<tool|>")
    }

    /** Formats [specs] in compact declaration form. */
    fun formatCompactTools(specs: List<ToolSpec>): String = buildString {
        for (spec in specs) {
            append(formatCompactTool(spec))
        }
    }

    /**
     * Legacy Gemma 4 declaration format, byte-identical to `declareGemma4Tools` so
     * existing E2B `gemma4_prefix.kv` digests remain untouched.
     */
    fun formatLegacyTools(specs: List<ToolSpec>): String = buildString {
        for (spec in specs) {
            append("<|tool>declaration:").append(spec.name).append('{')
            append("description:").append(quoted(spec.description))
            append(",parameters:{properties:{")
            val sorted = spec.params.sortedBy { it.name }
            for ((index, param) in sorted.withIndex()) {
                if (index > 0) append(',')
                append(param.name).append(":{description:")
                append(quoted(param.description))
                append(",type:").append(quoted(param.type.gemmaName))
                append('}')
            }
            append("}")
            val required = sorted.filter { it.required }
            if (required.isNotEmpty()) {
                append(",required:[")
                append(required.joinToString(",") { quoted(it.name) })
                append(']')
            }
            append(",type:").append(quoted("OBJECT"))
            append("}}<tool|>")
        }
    }

    /** Builds the system prompt header and tool block for [format]. */
    fun buildHeader(
        system: String,
        specs: List<ToolSpec> = ASSISTANT_TOOL_SPECS,
        format: ToolPromptFormat = ToolPromptFormat.LEGACY_GEMMA4,
        query: String = "",
        topK: Int = ToolRouter.DEFAULT_TOP_K,
    ): ToolPromptResult = when (format) {
        ToolPromptFormat.LEGACY_GEMMA4 -> {
            val declared = formatLegacyTools(specs)
            ToolPromptResult(
                header = prefixHeader(system, declared),
                declaredTools = declared,
                selectedSpecs = specs,
                routeResult = null,
            )
        }
        ToolPromptFormat.COMPACT -> {
            val declared = formatCompactTools(specs)
            ToolPromptResult(
                header = prefixHeader(system, declared),
                declaredTools = declared,
                selectedSpecs = specs,
                routeResult = null,
            )
        }
        ToolPromptFormat.COMPACT_ROUTED -> {
            val route = ToolRouter.route(query, specs, topK)
            val declared = formatCompactTools(route.allTools)
            ToolPromptResult(
                header = prefixHeader(system, declared),
                declaredTools = declared,
                selectedSpecs = route.allTools,
                routeResult = route,
            )
        }
    }

    /** Measures character savings of compact and routed formats vs legacy E2B. */
    fun measureCompaction(
        system: String,
        specs: List<ToolSpec> = ASSISTANT_TOOL_SPECS,
        sampleQuery: String = "check my calendar and text Sarah",
        topK: Int = ToolRouter.DEFAULT_TOP_K,
    ): ToolPromptCompactionMetrics {
        val legacy = buildHeader(system, specs, ToolPromptFormat.LEGACY_GEMMA4)
        val compact = buildHeader(system, specs, ToolPromptFormat.COMPACT)
        val routed = buildHeader(system, specs, ToolPromptFormat.COMPACT_ROUTED, sampleQuery, topK)
        return ToolPromptCompactionMetrics(
            legacyHeaderChars = legacy.header.length,
            compactHeaderChars = compact.header.length,
            routedHeaderChars = routed.header.length,
            legacyToolsChars = legacy.declaredTools.length,
            compactToolsChars = compact.declaredTools.length,
            routedToolsChars = routed.declaredTools.length,
        )
    }

    private fun quoted(value: String): String = GEMMA_QUOTE + value + GEMMA_QUOTE
}
