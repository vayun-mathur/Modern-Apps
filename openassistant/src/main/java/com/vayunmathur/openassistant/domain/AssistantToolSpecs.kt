package com.vayunmathur.openassistant.domain

/**
 * Every tool the assistant may call, in snake_case as LiteRT-LM's reflection exposed them,
 * with the descriptions the old `@Tool`/`@ToolParam` annotations carried.
 *
 * The catalogue is data: one tool per row of [TOOL_DATA], in the order below.
 * Row format: `name|risk|description|params`, where risk is `-` for
 * [ToolRisk.READ], `C` for [ToolRisk.WRITE_CONFIRM], `L` for
 * [ToolRisk.WRITE_LIGHT] and `H` for [ToolRisk.HANDOFF_PREP]. The params
 * field is empty for a tool with no parameters, otherwise it is `~`-joined
 * parameter entries of the form `name^type^required^description`, where
 * type is `S` for [ToolParamType.STRING] or `N` for [ToolParamType.NUMBER],
 * required is `1` or `0`, and the description is the remainder of the entry
 * (it may contain `:` but never `|`, `~` or `^`, exactly as the descriptions
 * in this catalogue do). No field contains a newline.
 */
val ASSISTANT_TOOL_SPECS: List<ToolSpec> = parseToolSpecs()

private fun parseToolSpecs(): List<ToolSpec> {
    val specs = mutableListOf<ToolSpec>()
    for (row in TOOL_DATA.split("\n")) {
        if (row.isBlank()) continue
        val fields = row.split("|")
        specs +=
            ToolSpec(
                name = fields[0],
                description = fields[2],
                params = parseToolParams(fields[3]),
                risk = parseToolRisk(fields[1]),
            )
    }
    return specs
}

private fun parseToolParams(field: String): List<ToolParamSpec> {
    if (field.isEmpty()) return emptyList()
    val params = mutableListOf<ToolParamSpec>()
    for (entry in field.split("~")) {
        val param = entry.split("^", limit = 4)
        val type = if (param[1] == "N") ToolParamType.NUMBER else ToolParamType.STRING
        params += ToolParamSpec(param[0], param[3], type, param[2] == "1")
    }
    return params
}

private fun parseToolRisk(field: String): ToolRisk =
    when (field) {
        "C" -> ToolRisk.WRITE_CONFIRM
        "L" -> ToolRisk.WRITE_LIGHT
        "H" -> ToolRisk.HANDOFF_PREP
        else -> ToolRisk.READ
    }

private const val TOOL_DATA = """
get_notes|-|Get notes (max 20, excerpts)|
create_note|C|Create a new note in the notes app (requires confirmation). Should only be used with EXPLICIT request by user|title^S^1^~content^S^1^
get_todos|-|Get open tasks (max 50). Due times are epoch ms; id usable with complete_todo.|scope^S^0^today (default), upcoming, or all
create_todo|C|Create a task in Todo (requires confirmation, EXPLICIT request only). The title may include 'tomorrow 6pm' or '#tag', understood when no due time is given.|title^S^1^~due^N^0^optional due time as epoch milliseconds~notes^S^0^~priority^N^0^optional priority, 1 (highest) to 4
complete_todo|C|Mark a task done (requires confirmation). Should only be used with EXPLICIT request by user.|id^S^0^task id from get_todos~title^S^0^exact task title, used when no id is given
get_contacts|-|Get contacts (max 50; prefer search_contacts)|


create_contact|C|Create a new contact (requires confirmation)|name^S^1^~phone_number^S^1^
get_calendar_events|-|Get calendar events (max 50; times are epoch ms)|
create_calendar_event|C|Create a new calendar event (requires confirmation). Start and end times must be epoch milliseconds.|title^S^1^~start^N^1^start time as epoch milliseconds~end^N^1^end time as epoch milliseconds~location^S^0^
get_family_locations|-|Get family locations (max 50)|
create_location_share_link|C|Create a temporary FindFamily link that shares the user's live location (requires confirmation).|name^S^1^name or label for who the link is for~duration_millis^N^1^how long the link stays active, in milliseconds
search_music|-|Search music (max 20)|query^S^1^
play_music|C|Play music given its id and type (song, album, artist, or playlist) (requires confirmation)|id^N^1^~type^S^1^
search_emails|-|Search emails (max 10, excerpts)|query^S^1^
get_recent_emails|-|Get recent emails (max 10, excerpts)|
get_local_current_date_time|-|Get the current date and time in the local timezone.|
get_app_list|-|Get installed apps (max 100)|
open_app|-|Open an app given its package id|package_id^S^1^package id





send_message|-|Send a message|recipient^S^1^~message^S^1^
make_phone_call|-|Call a phone number|recipient^S^1^
set_alarm|C|Set Clock alarm at.|hour^N^1^hour 0-23~minute^N^1^minute 0-59~label^S^0^label
set_timer|C|Start Clock countdown timer.|seconds^N^1^timer~label^S^0^label for
set_conversation_title|-|Set conversation title (first.|new_title^S^1^
get_weather|-|Current weather at lat/lng.|latitude^N^1^~longitude^N^1^
get_weather_by_name|-|Current weather for a named.|location^S^1^place
screentime_get_usage|-|Screen time: total + top 5.|
render_ui|-|Render UI card (A2UI).|components_json^S^1^components~data_json^S^0^data JSON
get_directions|-|Directions.|from_lat^N^1^origin lat~from_lng^N^1^origin lng~to_lat^N^1^dest lat~to_lng^N^1^dest lng~mode^S^0^drive/transi
maps_search_places|-|Maps places; returns lat/lng.|query^S^1^name/categor~near_lat^N^0^near lat~near_lng^N^0^near lng~category^S^0^e.g. Cafe~limit^N^0^1-10 (def 5)
maps_get_saved_places|-|Saved Maps places (name +.|query^S^0^filter~limit^N^0^max 1-10
get_ride_estimate|-|Taxi fare/ETA.|pickup_lat^N^1^pickup lat~pickup_lng^N^1^pickup lng~dest_lat^N^1^dest lat~dest_lng^N^1^dest lng~pickup_label^S^0^pickup lbl~dest_label^S^0^dest lbl
food_order_lookup|-|Restaurant orderable nearby? (FoodDelivery).|name^S^1^name~lat^N^1^lat~lng^N^1^lng~address^S^0^address
calculator_evaluate|-|Evaluate math via Calculator.|expression^S^1^expression (200
calculator_convert_unit|-|Convert units.|value^N^1^value~from_unit^S^1^from e.g. km/USD~to_unit^S^1^to e.g. mi/EUR
search_contacts|-|Search contacts by name/phone substring (max 10).|query^S^1^name/phone substring
web_search|-|Web search for current facts. Numbered results; web_read_result reads them.|query^S^1^search query~count^N^0^count 1-10 (def 5)~kind^S^0^text (def) or news
web_read|-|Read a web page by URL and return its extracted text.|url^S^1^page URL to read
web_read_result|-|Read a result from the last web_search by its 1-based index.|index^N^1^1-based index into the last web_search results~offset^N^0^optional character offset for long pages
find_conversations|-|Find Communicate conversations by name, number or snippet. Returns thread_key values for get_conversation_messages.|query^S^0^name, number or text to search (blank lists recent)~limit^N^0^optional max conversations 1-50 (default 5)
get_conversation_messages|-|Get recent messages from a messaging conversation by its thread_key from find_conversations.|thread_key^S^1^thread key like Sim:42 or WhatsApp:123@s.whatsapp.net~limit^N^0^optional max messages 1-50 (default 10)
draft_message|-|Show a message composer card (recipient, line, draft body). Sends nothing; the user edits and taps Send, which asks for confirmation first.|recipient_name^S^0^recipient display name~address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^draft message text~thread_remote_id^S^0^optional existing thread id to reply into
send_message_v2|C|Send via Communicate (requires confirmation, EXPLICIT request only). GoogleVoice cannot send here; use draft_message instead.|address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^message text~thread_remote_id^S^0^optional existing thread id to reply into
find_restaurants|-|Find restaurants near a location via the FoodDelivery app, optionally filtered by name or tag.|query^S^0^optional name or tag filter~lat^N^1^latitude~lng^N^1^longitude~limit^N^0^optional max results (default 5)
get_restaurant_menu|-|Get the menu of a restaurant (merchant_id from find_restaurants). Items carry ids, prices in cents, availability and modifier groups.|merchant_id^N^1^merchant id from find_restaurants


food_get_cart|-|Get the current FoodDelivery cart (items and total)|
food_set_cart|L|Replace cart.|merchant_id^N^1^merchant~items_json^S^1^[{itemId,qty,modifierIds}]

food_prepare_order|-|Price cart.|merchant_id^N^1^merchant~is_pickup^N^0^1=pickup 0=delivery~address_id^S^0^addr id~tip_cents^N^0^tip cents~promo^S^0^promo


place_food_order|H|Order summary; user pays in app.|merchant_id^N^1^merchant
get_food_orders|-|Get the user's past FoodDelivery.|
search_products|-|Search the Shop catalog. Each.|query^S^1^search text~limit^N^0^max (def 5)
get_product_detail|-|Product variants.|shop_domain^S^1^domain~product_id^S^1^product~variant_id^S^0^variant
shop_get_cart|-|Get the current Shop cart, grouped.|
shop_add_to_cart|L|Add exact variant to Shop cart.|shop_domain^S^1^domain~variant_id^S^1^exact~quantity^N^0^qty 1-99
shop_remove_from_cart|L|Remove a variant from the Shop.|variant_id^S^1^variant id
start_shop_checkout|H|Cart summary; user checks out in.|shop_domain^S^1^domain to
get_shop_orders|-|Get the user's Shop order summaries|
get_memories|-|Get memories (last 100)|
education_get_progress|-|Education progress by course/subject, streak, deadlines (aggregates).|
news_search_headlines|-|Search News headlines|query^S^1^~category^S^0^WORLD US TECHNOLOGY SCIENCE LOCAL~limit^N^0^1-10, default 5
news_top_stories|-|Top News stories by source count, then newest|category^S^0^WORLD US TECHNOLOGY SCIENCE LOCAL~limit^N^0^1-10, default 5
news_get_story|-|Get a News story by story_id|story_id^S^1^from news search/top
news_read_article|-|Read a News article (3000 chars/page)|url^S^1^from a news result~offset^N^0^char offset
health_get_metric_summary|-|Health summary aggregates only: latest/avg/min/max/totals.|metric^S^1^steps/sleep/weight/heart_rate/hydration~range^S^0^today/7d (default)/30d


remove_memory|C|Remove a memory by its id (requires confirmation)|id^N^1^


add_to_memory|-|Add a new memory to the list of memories|content^S^1^


astronomy_get_tonight|-|Tonight: sunset/Moon/planets.|latitude^N^0^~longitude^N^0^
get_weather_forecast|-|Forecast (5d+hours).|location^S^1^place~days^N^0^1-5 (def 3)
appstore_search_apps|-|AppStore app search.|query^S^1^search text~limit^N^0^max 1-10
appstore_get_updates|-|AppStore update count/names.|
travel_get_trips|-|Trip summaries (name, dates,.|when^S^0^upcoming/pas~limit^N^0^1-10 (def 5)
translate_text|-|Translate.|text^S^1^~target_lang^S^1^es~source_lang^S^0^auto
photos_search_photos|-|Search photo metadata (name, date, size, folder); count + up to 10 hits; never image data.|query^S^0^~album^S^0^~from_millis^N^0^~to_millis^N^0^~limit^N^0^1-10
youpipe_get_subscriptions_latest|-|Latest YouPipe subscription.|query^S^0^filter~category^S^0^category~limit^N^0^max 10
files_search_files|-|Search files by filename.|query^S^1^filename~limit^N^0^1-10 (def 5)
music_get_now_playing|-|What is playing now in Music|
music_get_playlists|-|Music playlists with track counts (max 10)|query^S^0^name filter~limit^N^0^max 1-10 (default 10)
music_get_playlist_tracks|-|Track titles in one Music playlist (max 10)|playlist_id^N^1^from music_get_playlists~query^S^0^title filter~limit^N^0^max 1-10 (default 10)
"""
