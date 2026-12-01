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
get_notes|-|Get a list of all notes|
create_note|C|Create a new note in the notes app (requires confirmation). Should only be used with EXPLICIT request by user|title^S^1^~content^S^1^
get_todos|-|Get the user's open tasks from the todo app. Due times are epoch milliseconds; each task has an id usable with complete_todo.|scope^S^0^today (default), upcoming, or all
create_todo|C|Create a task in the todo app (requires confirmation). Should only be used with EXPLICIT request by user. The title may include words like 'tomorrow 6pm' or '#tag', which are understood when no due time is given.|title^S^1^~due^N^0^optional due time as epoch milliseconds~notes^S^0^~priority^N^0^optional priority, 1 (highest) to 4
complete_todo|C|Mark a task done (requires confirmation). Should only be used with EXPLICIT request by user.|id^S^0^task id from get_todos~title^S^0^exact task title, used when no id is given
get_contacts|-|Get a list of all contacts|
create_contact|C|Create a new contact (requires confirmation)|name^S^1^~phone_number^S^1^
get_calendar_events|-|Get a list of calendar events. Each event's start and end times are epoch milliseconds.|
create_calendar_event|C|Create a new calendar event (requires confirmation). Start and end times must be epoch milliseconds.|title^S^1^~start^N^1^start time as epoch milliseconds~end^N^1^end time as epoch milliseconds~location^S^0^
get_family_locations|-|Get a list of family members and their current locations|
create_location_share_link|C|Create a temporary FindFamily link that shares the user's live location (requires confirmation).|name^S^1^name or label for who the link is for~duration_millis^N^1^how long the link stays active, in milliseconds
search_music|-|Search for music (songs, albums, artists, or playlists)|query^S^1^
play_music|C|Play music given its id and type (song, album, artist, or playlist) (requires confirmation)|id^N^1^~type^S^1^
search_emails|-|Search emails by keyword|query^S^1^
get_recent_emails|-|Get recent emails from the inbox|
get_local_current_date_time|-|Get the current date and time in the local timezone.|
get_app_list|-|Get a list of installed apps on the device|
open_app|-|Open an app given its package id|package_id^S^1^package id
send_message|-|Send a message|recipient^S^1^~message^S^1^
make_phone_call|-|Make a phone call|recipient^S^1^
set_alarm|C|Set an alarm in the Clock app at a specific hour and minute (24-hour time) (requires confirmation).|hour^N^1^hour in 24-hour format, 0-23~minute^N^1^minute, 0-59~label^S^0^optional label for the alarm
set_timer|C|Start a countdown timer in the Clock app for a number of seconds (requires confirmation).|seconds^N^1^timer length in seconds~label^S^0^optional label for the timer
set_conversation_title|-|Set title of current conversation. Mandatory for first response|new_title^S^1^
get_weather|-|Get the current weather conditions at a specific latitude/longitude.|latitude^N^1^~longitude^N^1^
get_weather_by_name|-|Get the current weather conditions for a named place (city, address, landmark).|location^S^1^city or place name
render_ui|-|Render a rich UI card (A2UI) attached to your reply. Prefer this over writing a ```a2ui fence. components_json is a JSON string: {"components":[...]} (or a bare component array) using the RICH UI types; data_json is an optional JSON object string with initial data values.|components_json^S^1^A2UI components as a JSON string~data_json^S^0^optional initial data model as a JSON object string
get_directions|-|Get directions between two coordinates in the Maps app. Returns distance, duration and segment count.|from_lat^N^1^origin latitude~from_lng^N^1^origin longitude~to_lat^N^1^destination latitude~to_lng^N^1^destination longitude~mode^S^0^drive (default), transit, walk, or bicycle
get_ride_estimate|-|Get a ride fare and pickup ETA estimate from the Taxi app.|pickup_lat^N^1^pickup latitude~pickup_lng^N^1^pickup longitude~dest_lat^N^1^destination latitude~dest_lng^N^1^destination longitude~pickup_label^S^0^optional pickup label~dest_label^S^0^optional destination label
food_order_lookup|-|Check whether a named restaurant is orderable near a location via the FoodDelivery app.|name^S^1^restaurant name~lat^N^1^latitude~lng^N^1^longitude~address^S^0^optional address
search_contacts|-|Search contacts by name or phone number substring (case-insensitive, max 10 results).|query^S^1^name or phone substring to search for
web_search|-|Search the web for current or external facts. Returns numbered results; use web_read_result to read the most relevant ones before answering.|query^S^1^search query~count^N^0^optional result count, 1-10 (default 5)~kind^S^0^optional: text (default) or news
web_read|-|Read a web page by URL and return its extracted text.|url^S^1^page URL to read
web_read_result|-|Read a result from the last web_search by its 1-based index.|index^N^1^1-based index into the last web_search results~offset^N^0^optional character offset for long pages
find_conversations|-|Find messaging conversations in the Communicate app by name, number or text snippet. Returns thread_key values usable with get_conversation_messages.|query^S^0^name, number or text to search (blank lists recent)~limit^N^0^optional max conversations 1-50 (default 5)
get_conversation_messages|-|Get recent messages from a messaging conversation by its thread_key from find_conversations.|thread_key^S^1^thread key like Sim:42 or WhatsApp:123@s.whatsapp.net~limit^N^0^optional max messages 1-100 (default 10)
draft_message|-|Show a message composer card with recipient, line and a draft body. Sends nothing; the user can edit the body and tap Send, which then asks for confirmation before sending.|recipient_name^S^0^recipient display name~address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^draft message text~thread_remote_id^S^0^optional existing thread id to reply into
send_message_v2|C|Send a message via the Communicate app (requires confirmation). Should only be used with EXPLICIT request by user. GoogleVoice cannot send from here; use draft_message so the user can open the conversation instead.|address^S^1^recipient phone number or address~line^S^1^Sim, Rcs, WhatsApp, Signal, or GoogleVoice~body^S^1^message text~thread_remote_id^S^0^optional existing thread id to reply into
find_restaurants|-|Find restaurants near a location via the FoodDelivery app, optionally filtered by name or tag.|query^S^0^optional name or tag filter~lat^N^1^latitude~lng^N^1^longitude~limit^N^0^optional max results (default 5)
get_restaurant_menu|-|Get the menu of a restaurant (merchant_id from find_restaurants). Items carry ids, prices in cents, availability and modifier groups.|merchant_id^N^1^merchant id from find_restaurants
food_get_cart|-|Get the current FoodDelivery cart (items and total)|
food_set_cart|L|Replace the FoodDelivery cart with items_json: a JSON array like [{"itemId":1,"qty":2,"modifierIds":[]}]. The cart is re-validated and shown back to the user right away; no order is placed and no money moves.|merchant_id^N^1^merchant id the items belong to~items_json^S^1^JSON array of {itemId, qty, modifierIds}
food_prepare_order|-|Price the current cart for an order (pickup or delivery) without creating an order. Returns the summary the user will confirm in the FoodDelivery app.|merchant_id^N^1^merchant id of the cart~is_pickup^N^0^1 for pickup, 0 (default) for delivery~address_id^S^0^optional saved address id~tip_cents^N^0^optional tip in cents~promo^S^0^optional promo code
place_food_order|H|Show the order summary for the current cart. The user places and pays for the order in the FoodDelivery app itself; this never creates an order or charges a card.|merchant_id^N^1^merchant id of the cart
get_food_orders|-|Get the user's past FoodDelivery orders|
search_products|-|Search the Shop catalog. Each result is one purchasable variant with its variant_id, store and exact price.|query^S^1^search text~limit^N^0^optional max results (default 5)
get_product_detail|-|Get one product's variants with exact prices and availability. Confirm the exact variant with the user before adding it to the cart.|shop_domain^S^1^store domain from search_products~product_id^S^1^product id from search_products~variant_id^S^0^optional variant to price
shop_get_cart|-|Get the current Shop cart, grouped by store|
shop_add_to_cart|L|Add an exact variant to the Shop cart. The variant is re-verified before writing and the cart is shown back to the user; no checkout is started.|shop_domain^S^1^store domain from search_products~variant_id^S^1^exact variant id from get_product_detail~quantity^N^0^quantity 1-99 (default 1)
shop_remove_from_cart|L|Remove a variant from the Shop cart; the cart is shown back to the user.|variant_id^S^1^variant id to remove
start_shop_checkout|H|Show the per-store cart summary for one store. The user checks out in the Shop app itself; this never creates a checkout or charges anything, and opening the cart is not a paid order.|shop_domain^S^1^store domain to check out
get_shop_orders|-|Get the user's Shop order summaries|
get_memories|-|Get a list of all memories|
remove_memory|C|Remove a memory by its id (requires confirmation)|id^N^1^
add_to_memory|-|Add a new memory to the list of memories|content^S^1^
"""
