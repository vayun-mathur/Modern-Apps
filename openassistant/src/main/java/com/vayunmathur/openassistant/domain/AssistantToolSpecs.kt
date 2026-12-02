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
make_phone_call|-|Make a phone call|recipient^S^1^
set_alarm|C|Set an alarm in the Clock app at a specific hour and minute (24-hour time) (requires confirmation).|hour^N^1^hour 0-23 (24h)~minute^N^1^minute 0-59~label^S^0^optional label
set_timer|C|Start a countdown timer in the Clock app for a number of seconds (requires confirmation).|seconds^N^1^timer length in seconds~label^S^0^optional label for the timer
set_conversation_title|-|Set title of current conversation. Mandatory for first response|new_title^S^1^
get_weather|-|Get the current weather conditions at a specific latitude/longitude.|latitude^N^1^~longitude^N^1^
get_weather_by_name|-|Get the current weather conditions for a named place (city, address, landmark).|location^S^1^city or place name
render_ui|-|Render a rich UI card (A2UI) attached to your reply; prefer this over a ```a2ui fence. components_json: {"components":[...]} (or a bare array) using the RICH UI types; data_json: optional initial data object.|components_json^S^1^A2UI components as a JSON string~data_json^S^0^optional initial data model as a JSON object string
get_directions|-|Get Maps directions between two coordinates: distance, duration, segment count.|from_lat^N^1^origin latitude~from_lng^N^1^origin longitude~to_lat^N^1^destination latitude~to_lng^N^1^destination longitude~mode^S^0^drive (default), transit, walk, or bicycle
maps_search_places|-|Search Maps places by name/category; returns lat/lng for get_directions/get_ride_estimate.|query^S^1^name or category~near_lat^N^0^latitude to search near~near_lng^N^0^longitude to search near~category^S^0^category e.g. Cafe~limit^N^0^max 1-10 (default 5)
maps_get_saved_places|-|Get user's saved Maps places (name and coordinates only).|query^S^0^name filter~limit^N^0^max 1-10 (default 10)
get_ride_estimate|-|Get a ride fare and pickup ETA estimate from the Taxi app.|pickup_lat^N^1^pickup latitude~pickup_lng^N^1^pickup longitude~dest_lat^N^1^destination latitude~dest_lng^N^1^destination longitude~pickup_label^S^0^optional pickup label~dest_label^S^0^optional destination label
food_order_lookup|-|Check whether a named restaurant is orderable near a location via the FoodDelivery app.|name^S^1^restaurant name~lat^N^1^latitude~lng^N^1^longitude~address^S^0^optional address
calculator_evaluate|-|Evaluate a math expression with the Calculator app (functions, pi/e, units like 5km+2mi). Returns one scalar result.|expression^S^1^math expression, up to 200 chars
calculator_convert_unit|-|Convert a value between units with the Calculator app (incl. currency codes like USD).|value^N^1^value to convert~from_unit^S^1^source unit: km, ft, degC, USD~to_unit^S^1^target unit: mi, m, degF, EUR
search_contacts|-|Search contacts by name or phone number substring (case-insensitive, max 10 results).|query^S^1^name or phone substring to search for
web_search|-|Search the web for current/external facts. Returns numbered results; web_read_result reads the best ones.|query^S^1^search query~count^N^0^result count 1-10 (default 5)~kind^S^0^text (default) or news
web_read|-|Read a web page by URL and return its extracted text.|url^S^1^page URL to read
web_read_result|-|Read a result from the last web_search by its 1-based index.|index^N^1^1-based index into the last web_search results~offset^N^0^optional character offset for long pages
find_conversations|-|Find Communicate conversations by name, number or snippet. Returns thread_key values for get_conversation_messages.|query^S^0^name, number or text to search (blank lists recent)~limit^N^0^optional max conversations 1-50 (default 5)
get_conversation_messages|-|Get recent messages from a messaging conversation by its thread_key from find_conversations.|thread_key^S^1^thread key like Sim:42 or WhatsApp:123@s.whatsapp.net~limit^N^0^optional max messages 1-50 (default 10)
draft_message|-|Show a message composer card (recipient, line, draft body). Sends nothing; the user edits and taps Send, which asks for confirmation first.|recipient_name^S^0^recipient display name~address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^draft message text~thread_remote_id^S^0^optional existing thread id to reply into
send_message_v2|C|Send via Communicate (requires confirmation, EXPLICIT request only). GoogleVoice cannot send here; use draft_message instead.|address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^message text~thread_remote_id^S^0^optional existing thread id to reply into
find_restaurants|-|Find restaurants near a location via the FoodDelivery app, optionally filtered by name or tag.|query^S^0^optional name or tag filter~lat^N^1^latitude~lng^N^1^longitude~limit^N^0^optional max results (default 5)
get_restaurant_menu|-|Get the menu of a restaurant (merchant_id from find_restaurants). Items carry ids, prices in cents, availability and modifier groups.|merchant_id^N^1^merchant id from find_restaurants
food_get_cart|-|Get the current FoodDelivery cart (items and total)|
food_set_cart|L|Replace the FoodDelivery cart with items_json: [{"itemId":1,"qty":2,"modifierIds":[]}]. Re-validated and shown back; no order is placed and no money moves.|merchant_id^N^1^merchant id the items belong to~items_json^S^1^JSON array of {itemId, qty, modifierIds}
food_prepare_order|-|Price the current cart (pickup or delivery); creates no order.|merchant_id^N^1^merchant id~is_pickup^N^0^1 pickup, 0 delivery (default)~address_id^S^0^optional address id~tip_cents^N^0^optional tip (cents)~promo^S^0^optional promo
place_food_order|H|Show the current cart's order summary. The user places and pays in FoodDelivery itself; this never creates an order or charges a card.|merchant_id^N^1^merchant id
get_food_orders|-|Get the user's past FoodDelivery orders|
search_products|-|Search the Shop catalog. Each result is one purchasable variant with its variant_id, store and exact price.|query^S^1^search text~limit^N^0^max results (default 5)
get_product_detail|-|Get one product's variants (exact prices, availability). Confirm the exact variant with the user before adding to cart.|shop_domain^S^1^store domain~product_id^S^1^product id~variant_id^S^0^optional variant to price
shop_get_cart|-|Get the current Shop cart, grouped by store|
shop_add_to_cart|L|Add an exact variant to the Shop cart (re-verified first, shown back; no checkout).|shop_domain^S^1^store domain~variant_id^S^1^exact variant id~quantity^N^0^quantity 1-99 (default 1)
shop_remove_from_cart|L|Remove a variant from the Shop cart; the cart is shown back to the user.|variant_id^S^1^variant id to remove
start_shop_checkout|H|Show the per-store cart summary for one store. The user checks out in Shop itself; this never creates a checkout or charges anything.|shop_domain^S^1^store domain to check out
get_shop_orders|-|Get the user's Shop order summaries|
get_memories|-|Get memories (last 100)|
remove_memory|C|Remove a memory by its id (requires confirmation)|id^N^1^
add_to_memory|-|Add a new memory to the list of memories|content^S^1^
"""
