package com.vayunmathur.openassistant.domain

/** Domain pack classification for on-device tool routing. */
enum class ToolDomainPack {
    CORE,
    CALENDAR_CLOCK,
    CONTACTS_MESSAGES_EMAIL,
    MAPS_RIDE_WEATHER,
    WEB_NEWS_SEARCH,
    NOTES_TODO_MEMORY,
    FOOD,
    SHOP,
    MEDIA_MUSIC_PHOTOS,
    HEALTH_EDUCATION,
    SYSTEM_DEVICE_GAMES,
}

/** Static routing metadata for one tool. */
internal data class ToolRouteEntry(
    val name: String,
    val pack: ToolDomainPack,
    val keywords: Set<String>,
    val phrases: Set<String> = emptySet(),
    val companions: List<String> = emptyList(),
)

/** Always-included core tools retained regardless of user query. */
val CORE_TOOL_NAMES: List<String> = listOf(
    "set_conversation_title",
    "get_memories",
    "add_to_memory",
    "render_ui",
)

/** High-utility fallback selection when a query matches no specific tool pack. */
internal val FALLBACK_TOOL_NAMES: List<String> = listOf(
    "web_search",
    "web_read_result",
    "get_local_current_date_time",
    "get_calendar_events",
    "get_notes",
    "get_todos",
    "get_weather_by_name",
    "search_contacts",
    "find_conversations",
    "maps_search_places",
    "calculator_evaluate",
    "news_top_stories",
)

/** Routing table covering every one of the 78 tools in [ASSISTANT_TOOL_SPECS]. */
internal val TOOL_ROUTE_ENTRIES: List<ToolRouteEntry> = parseRouteEntries()

private fun parseRouteEntries(): List<ToolRouteEntry> {
    val entries = mutableListOf<ToolRouteEntry>()
    for (row in ROUTE_DATA.split('\n')) {
        val trimmed = row.trim()
        if (trimmed.isEmpty() || trimmed.startsWith('#')) continue
        val parts = trimmed.split('|')
        val name = parts[0]
        val pack = ToolDomainPack.valueOf(parts[1])
        val keywords = parts.getOrElse(2) { "" }.split(' ').filter { it.isNotEmpty() }.toSet()
        val phrases = parts.getOrElse(3) { "" }.split(';').filter { it.isNotEmpty() }.toSet()
        val companions = parts.getOrElse(4) { "" }.split(',').filter { it.isNotEmpty() }
        entries += ToolRouteEntry(name, pack, keywords, phrases, companions)
    }
    return entries
}

// Format: name|PACK|space-separated keywords|semicolon-separated phrases|comma-separated companions
private const val ROUTE_DATA = """
# Core (4)
set_conversation_title|CORE|title rename chat conversation topic||
get_memories|CORE|memory memories recall saved preference|my memories;what do you remember|
add_to_memory|CORE|memorize preference memory|remember that;save to memory;add to memory|
render_ui|CORE|widget form picker interactive card|render ui;interactive card|
# Calendar & Clock (5)
get_calendar_events|CALENDAR_CLOCK|calendar event events schedule agenda meeting meetings appointment|on my calendar;my schedule;upcoming events;am i busy;free tomorrow|create_calendar_event
create_calendar_event|CALENDAR_CLOCK|calendar event schedule appointment meeting invite|add event;create event;schedule a meeting;put on my calendar;book a meeting|get_calendar_events
get_local_current_date_time|CALENDAR_CLOCK|timezone weekday clock|what time;what day is;current time;current date;todays date;date and time|
set_alarm|CALENDAR_CLOCK|alarm wakeup clock|set an alarm;wake me up;set alarm;alarm for|set_timer
set_timer|CALENDAR_CLOCK|timer countdown stopwatch|set a timer;start a timer;countdown for;timer for|set_alarm
# Contacts, Messages & Email (11)
get_contacts|CONTACTS_MESSAGES_EMAIL|contacts addressbook phonebook directory|all contacts;list contacts;my contacts;show contacts|search_contacts
search_contacts|CONTACTS_MESSAGES_EMAIL|contact contacts phonebook|phone number;contact info;find contact;search contacts;number for|get_contacts,send_message,make_phone_call,draft_message
create_contact|CONTACTS_MESSAGES_EMAIL|contact phonebook|add contact;new contact;create contact;save contact;save phone number|search_contacts
search_emails|CONTACTS_MESSAGES_EMAIL|email emails mail inbox gmail sender subject|search email;find email;emails from;emails about|get_recent_emails
get_recent_emails|CONTACTS_MESSAGES_EMAIL|email emails inbox unread mail gmail|recent emails;check my email;check inbox;new emails;latest emails|search_emails
send_message|CONTACTS_MESSAGES_EMAIL|sms text texts|send a text;text message;send sms;send a message;text sarah|search_contacts,draft_message,send_message_v2
make_phone_call|CONTACTS_MESSAGES_EMAIL|dial phonecall|make a call;phone call;call mom;call dad;call sarah;dial number;give a call|search_contacts
find_conversations|CONTACTS_MESSAGES_EMAIL|thread threads conversation conversations communicate texts|find conversation;recent texts;chat with;messages from;message thread|get_conversation_messages,draft_message,send_message_v2
get_conversation_messages|CONTACTS_MESSAGES_EMAIL|thread threads communicate texts|read messages;recent messages;last message;chat history;message history;messages in|find_conversations,draft_message
draft_message|CONTACTS_MESSAGES_EMAIL|draft compose communicate sms|draft a message;draft text;write a text;compose a message;reply to|find_conversations,search_contacts,send_message_v2
send_message_v2|CONTACTS_MESSAGES_EMAIL|communicate sms text|send message;send via communicate;send text;send a text|find_conversations,draft_message,search_contacts
# Maps, Ride, Weather, Astronomy & Travel (11)
get_family_locations|MAPS_RIDE_WEATHER|findfamily family|where is my family;family location;family locations;where is mom;where is dad|create_location_share_link
create_location_share_link|MAPS_RIDE_WEATHER|eta gps|share my location;location link;location share;share location|get_family_locations
get_weather|MAPS_RIDE_WEATHER|weather temperature humidity wind coordinates lat lng|weather at coordinates;current weather|get_weather_by_name,get_weather_forecast
get_weather_by_name|MAPS_RIDE_WEATHER|weather temperature forecast umbrella humidity|weather in;whats the weather;how hot is it;how cold is it;is it raining;is it snowing|get_weather_forecast,get_weather
get_weather_forecast|MAPS_RIDE_WEATHER|forecast weather hourly|weather forecast;five day;5 day;next week weather;will it rain;going to rain;weekend weather|get_weather_by_name
get_directions|MAPS_RIDE_WEATHER|directions route navigate navigation transit eta maps|how to get to;directions to;route to;navigate to;drive to;walk to|maps_search_places,maps_get_saved_places,get_ride_estimate
maps_search_places|MAPS_RIDE_WEATHER|maps nearby cafe coffee pharmacy hospital hotel gas|find nearby;places near;search maps;nearest|get_directions,maps_get_saved_places,get_ride_estimate
maps_get_saved_places|MAPS_RIDE_WEATHER|bookmarks maps|saved places;favorite places;my saved places;saved locations|maps_search_places,get_directions
get_ride_estimate|MAPS_RIDE_WEATHER|taxi cab ride uber lyft fare pickup dropoff|ride estimate;taxi fare;how much is a ride;cab to;uber to|maps_search_places,get_directions
astronomy_get_tonight|MAPS_RIDE_WEATHER|astronomy stargazing eclipse meteor constellation|night sky;tonights sky;moon phase;stargazing tonight;planets tonight;stars tonight|
travel_get_trips|MAPS_RIDE_WEATHER|travel trip trips itinerary vacation flights|my trips;upcoming trips;travel plans;past trips;trip summary|
# Web, News & Translate (8)
web_search|WEB_NEWS_SEARCH|google online internet web|search the web;look up;search online;find online;web search|web_read_result,web_read
web_read|WEB_NEWS_SEARCH|url webpage website link http https|read this url;open this link;read page;summarize url;read website;web page|web_search,web_read_result
web_read_result|WEB_NEWS_SEARCH|snippet|read result;first result;second result;third result;read the top result;search result|web_search,web_read
news_search_headlines|WEB_NEWS_SEARCH|news headlines headline breaking journalism|news about;search news;latest news|news_top_stories,news_get_story,news_read_article
news_top_stories|WEB_NEWS_SEARCH|news headlines briefing|top stories;top news;daily news;news today;whats in the news|news_search_headlines,news_get_story,news_read_article
news_get_story|WEB_NEWS_SEARCH|news|news story;story details;get story;story id|news_top_stories,news_read_article
news_read_article|WEB_NEWS_SEARCH|article news|read article;read the article;news article;full article|news_get_story,news_top_stories,web_read
translate_text|WEB_NEWS_SEARCH|translate translation spanish french german japanese chinese hindi arabic korean italian|how do you say;translate to;translate into;in spanish;in french;in japanese;in german|
# Notes, Todo & Memory (6 non-core)
get_notes|NOTES_TODO_MEMORY|note notes memo memos notebook|my notes;list notes;show notes;check my notes;saved notes|create_note
create_note|NOTES_TODO_MEMORY|note memo notebook jot|new note;create note;take a note;save a note;add a note;write a note|get_notes
get_todos|NOTES_TODO_MEMORY|todo todos task tasks checklist errands|to do;todo list;my tasks;open tasks;what do i need to do|create_todo,complete_todo
create_todo|NOTES_TODO_MEMORY|todo task checklist priority|add task;create task;add to my todo;new todo;remind me to;add a task|get_todos,complete_todo
complete_todo|NOTES_TODO_MEMORY|todo task|mark done;mark complete;check off;finish task;complete task;done with task|get_todos
remove_memory|NOTES_TODO_MEMORY|memory memories|forget that;delete memory;remove memory;forget my|
# Food Delivery (8)
food_order_lookup|FOOD|orderable fooddelivery deliver delivery|deliver from;can i order from;food delivery lookup;does it deliver|find_restaurants,get_restaurant_menu
find_restaurants|FOOD|restaurant restaurants pizza sushi burger thai mexican indian takeout fooddelivery|order food;find restaurants;restaurants near;places to eat;food delivery;order dinner;order lunch|get_restaurant_menu,food_set_cart,food_prepare_order,place_food_order
get_restaurant_menu|FOOD|menu dishes restaurant fooddelivery|restaurant menu;show menu;whats on the menu;menu items|find_restaurants,food_set_cart,food_prepare_order
food_get_cart|FOOD|fooddelivery|food cart;my food cart;whats in my food cart;delivery cart|food_set_cart,food_prepare_order,place_food_order
food_set_cart|FOOD|fooddelivery|add to food cart;update food cart;set food cart;put in my food cart|get_restaurant_menu,food_get_cart,food_prepare_order,place_food_order
food_prepare_order|FOOD|subtotal tip promo pickup fooddelivery|prepare order;price my cart;food total;calculate food order;food order price|food_get_cart,food_set_cart,place_food_order
place_food_order|FOOD|fooddelivery|place food order;checkout food;place my food order;finish food order|food_prepare_order,food_get_cart
get_food_orders|FOOD|fooddelivery|past food orders;food order history;previous food orders;my food orders|find_restaurants
# Shopping (7)
search_products|SHOP|shop storefront product products catalog headphones sneakers|search products;shop for;buy a;find products;browse shop|get_product_detail,shop_add_to_cart,start_shop_checkout
get_product_detail|SHOP|product variant variants shop|product detail;product variants;check variants;product specs|search_products,shop_add_to_cart
shop_get_cart|SHOP|shop|shop cart;shopping cart;whats in my cart;view cart|shop_add_to_cart,shop_remove_from_cart,start_shop_checkout
shop_add_to_cart|SHOP|shop variant|add to cart;add to shop cart;put in my cart|search_products,get_product_detail,shop_get_cart,start_shop_checkout
shop_remove_from_cart|SHOP|shop variant|remove from cart;delete from cart;drop from cart|shop_get_cart
start_shop_checkout|SHOP|checkout shop|shop checkout;check out;checkout my cart;checkout cart|shop_get_cart
get_shop_orders|SHOP|shop shipment tracking|shop orders;my orders;order history;past purchases;recent orders|search_products
# Media, Music, Photos & Video (7)
search_music|MEDIA_MUSIC_PHOTOS|music song songs track tracks album artist|search music;find song;find music;look for song|play_music,music_get_playlists
play_music|MEDIA_MUSIC_PHOTOS|music song track album artist|play music;play song;play track;play some music;play the album|search_music,music_get_now_playing,music_get_playlists
music_get_now_playing|MEDIA_MUSIC_PHOTOS|music song track|now playing;whats playing;what song is playing;current song;currently playing|play_music
music_get_playlists|MEDIA_MUSIC_PHOTOS|playlist playlists music|my playlists;list playlists;music playlists;show playlists|music_get_playlist_tracks,play_music
music_get_playlist_tracks|MEDIA_MUSIC_PHOTOS|playlist tracks songs music|playlist tracks;songs in playlist;tracks in playlist;whats in my playlist|music_get_playlists,play_music
photos_search_photos|MEDIA_MUSIC_PHOTOS|photo photos picture pictures album gallery screenshot screenshots|find photos;search photos;pictures from;photos from;my photos|
youpipe_get_subscriptions_latest|MEDIA_MUSIC_PHOTOS|youpipe youtube video videos channel channels subscriptions|latest videos;new videos;subscription videos;youpipe subscriptions;subscribed channels|
# Health & Education (2)
health_get_metric_summary|HEALTH_EDUCATION|health steps sleep heartrate calories workout exercise fitness bpm|step count;heart rate;sleep summary;health summary;how many steps;my steps|
education_get_progress|HEALTH_EDUCATION|education courses lessons flashcards quiz|learning progress;study progress;education progress;my courses|
# System, Device, Utilities & Games (9)
get_app_list|SYSTEM_DEVICE_GAMES|apps applications packages launcher|installed apps;list apps;what apps;my apps|open_app
open_app|SYSTEM_DEVICE_GAMES|package launcher|open app;launch app;start app;open the app|get_app_list
screentime_get_usage|SYSTEM_DEVICE_GAMES|screentime wellbeing|screen time;app usage;phone usage;how long on my phone;usage today|
calculator_evaluate|SYSTEM_DEVICE_GAMES|calculate calculator compute sqrt sin cos log percent percentage|square root;calculate the;compute the;evaluate the|calculator_convert_unit
calculator_convert_unit|SYSTEM_DEVICE_GAMES|convert conversion units miles kilometers km meters feet inches pounds kg celsius fahrenheit liters gallons oz|convert to;how many miles;how many km;fahrenheit to celsius;celsius to fahrenheit|calculator_evaluate
appstore_search_apps|SYSTEM_DEVICE_GAMES|appstore catalog|app store;search appstore;find app to install;download app;install app|appstore_get_updates
appstore_get_updates|SYSTEM_DEVICE_GAMES|appstore updates upgrade outdated|app updates;available updates;check for updates;updates pending|appstore_search_apps
files_search_files|SYSTEM_DEVICE_GAMES|file files pdf folder downloads filename|find file;search files;find pdf;my files;search documents|
games_get_achievements_summary|SYSTEM_DEVICE_GAMES|achievement achievements xp streak trophy leaderboard|games hub;game achievements;gaming streak;my xp;my level|
"""
