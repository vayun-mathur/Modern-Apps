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
create_note|C|Create a new note in the|title^S^1^~content^S^1^
get_todos|-|Get open tasks (max 50). Due|scope^S^0^
create_todo|C|Create a task in Todo|title^S^1^~due^N^0^~notes^S^0^~priority^N^0^
complete_todo|C|Mark a task done (requires|id^S^0^~title^S^0^
get_contacts|-|Get contacts (max 50; prefer|


create_contact|C|Create a new contact|name^S^1^~phone_number^S^1^
get_calendar_events|-|Get calendar events (max 50|
create_calendar_event|C|Create a new calendar event|title^S^1^~start^N^1^~end^N^1^~location^S^0^
get_family_locations|-|Get family locations (max|
create_location_share_link|C|Create a temporary|name^S^1^~duration_millis^N^1^
search_music|-|Search music (max 20)|query^S^1^
play_music|C|Play music given its id and|id^N^1^~type^S^1^
search_emails|-|Search emails (max 10|query^S^1^
get_recent_emails|-|Get recent emails (max 10|
get_local_current_date_time|-|Get the current date and|
get_app_list|-|Get installed apps (max 100)|
open_app|-|Open an app given its|package_id^S^1^






send_message|-|Send a message|recipient^S^1^~message^S^1^
make_phone_call|-|Call a phone number|recipient^S^1^
set_alarm|C|Set Clock alarm at.|hour^N^1^~minute^N^1^~label^S^0^
set_timer|C|Start Clock countdown timer.|seconds^N^1^~label^S^0^
set_conversation_title|-|Set conversation title|new_title^S^1^
get_weather|-|Current weather at lat/lng.|latitude^N^1^~longitude^N^1^
get_weather_by_name|-|Current weather for a named.|location^S^1^
screentime_get_usage|-|Screen time: total + top 5.|
render_ui|-|Render UI card (A2UI).|components_json^S^1^~data_json^S^0^
get_directions|-|Directions.|from_lat^N^1^~from_lng^N^1^~to_lat^N^1^~to_lng^N^1^~mode^S^0^
maps_search_places|-|Maps places; returns|query^S^1^~near_lat^N^0^~near_lng^N^0^~category^S^0^~limit^N^0^
maps_get_saved_places|-|Saved Maps places (name +.|query^S^0^~limit^N^0^
get_ride_estimate|-|Taxi fare/ETA.|pickup_lat^N^1^~pickup_lng^N^1^~dest_lat^N^1^~dest_lng^N^1^~pickup_label^S^0^~dest_label^S^0^
food_order_lookup|-|Restaurant orderable nearby?|name^S^1^~lat^N^1^~lng^N^1^~address^S^0^
calculator_evaluate|-|Evaluate math via|expression^S^1^
calculator_convert_unit|-|Convert units.|value^N^1^~from_unit^S^1^~to_unit^S^1^
search_contacts|-|Search contacts by|query^S^1^
web_search|-|Web search for current|query^S^1^~count^N^0^~kind^S^0^
web_read|-|Read a web page by URL and|url^S^1^
web_read_result|-|Read a result from the last|index^N^1^~offset^N^0^
find_conversations|-|Find Communicate|query^S^0^~limit^N^0^
get_conversation_messages|-|Get recent messages from a|thread_key^S^1^~limit^N^0^
draft_message|-|Show a message composer card|recipient_name^S^0^~address^S^1^~line^S^1^~body^S^1^~thread_remote_id^S^0^
send_message_v2|C|Send via Communicate|address^S^1^~line^S^1^~body^S^1^~thread_remote_id^S^0^
find_restaurants|-|Find restaurants near a|query^S^0^~lat^N^1^~lng^N^1^~limit^N^0^
get_restaurant_menu|-|Get the menu of a restaurant|merchant_id^N^1^


food_get_cart|-|Get the current FoodDelivery|
food_set_cart|L|Replace cart.|merchant_id^N^1^~items_json^S^1^

food_prepare_order|-|Price cart.|merchant_id^N^1^~is_pickup^N^0^~address_id^S^0^~tip_cents^N^0^~promo^S^0^


place_food_order|H|Order summary; user pays in|merchant_id^N^1^
get_food_orders|-|Get the user's past|
search_products|-|Search the Shop catalog.|query^S^1^~limit^N^0^
get_product_detail|-|Product variants.|shop_domain^S^1^~product_id^S^1^~variant_id^S^0^
shop_get_cart|-|Get the current Shop cart|
shop_add_to_cart|L|Add exact variant to Shop|shop_domain^S^1^~variant_id^S^1^~quantity^N^0^
shop_remove_from_cart|L|Remove a variant from the|variant_id^S^1^
start_shop_checkout|H|Cart summary; user checks|shop_domain^S^1^
get_shop_orders|-|Get the user's Shop order|
get_memories|-|Get memories (last 100)|
education_get_progress|-|Education progress by|
news_search_headlines|-|Search News headlines|query^S^1^~category^S^0^~limit^N^0^
news_top_stories|-|Top News stories by source|category^S^0^~limit^N^0^
news_get_story|-|Get a News story by story_id|story_id^S^1^
news_read_article|-|Read a News article (3000|url^S^1^~offset^N^0^
health_get_metric_summary|-|Health summary aggregates|metric^S^1^~range^S^0^


remove_memory|C|Remove a memory by its id|id^N^1^


add_to_memory|-|Add a new memory to the list|content^S^1^



astronomy_get_tonight|-|Tonight:|latitude^N^0^~longitude^N^0^
get_weather_forecast|-|Forecast (5d+hours).|location^S^1^~days^N^0^
appstore_search_apps|-|AppStore app search.|query^S^1^~limit^N^0^
appstore_get_updates|-|AppStore update count/names.|
travel_get_trips|-|Trip summaries (name|when^S^0^~limit^N^0^
translate_text|-|Translate.|text^S^1^~target_lang^S^1^~source_lang^S^0^
photos_search_photos|-|Search photo metadata only, never image data|query^S^0^~album^S^0^~from_millis^N^0^~to_millis^N^0^~limit^N^0^max 1-10
youpipe_get_subscriptions_latest|-|Latest YouPipe subscription.|query^S^0^~category^S^0^~limit^N^0^
files_search_files|-|Search files by filename.|query^S^1^~limit^N^0^
music_get_now_playing|-|What is playing now in Music|
music_get_playlists|-|Music playlists with track.|query^S^0^~limit^N^0^
music_get_playlist_tracks|-|Track titles in one Music.|playlist_id^N^1^~query^S^0^~limit^N^0^
games_get_achievements_summary|-|Games Hub level, XP, streak|
"""
