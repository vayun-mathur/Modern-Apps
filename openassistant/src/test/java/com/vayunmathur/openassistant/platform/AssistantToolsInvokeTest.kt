package com.vayunmathur.openassistant.platform

import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.openassistant.data.AppDatabase
import com.vayunmathur.openassistant.domain.ParsedToolCall
import com.vayunmathur.openassistant.util.InferenceService
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AssistantTools.invoke dispatch: unknown/invalid calls, missing-app results
 * for every cross-app tool, device-local tools, and memory tools.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class AssistantToolsInvokeTest {
    private lateinit var db: AppDatabase
    private lateinit var tools: AssistantTools

    @BeforeTest fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val activity =
            org.robolectric.Robolectric
                .buildActivity(
                    androidx.activity.ComponentActivity::class.java,
                ).setup()
                .get()
        com.vayunmathur.openassistant.MainActivity.intentLauncher =
            com.vayunmathur.library.util
                .IntentLauncher(activity)
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        tools = AssistantTools(ctx, db.memoryDao())
    }

    @AfterTest fun tearDown() {
        db.close()
    }

    private fun call(
        name: String,
        vararg args: Pair<String, String>,
    ) = runBlocking { tools.invoke(ParsedToolCall(name, mapOf(*args))) }

    @Test fun unknownAndInvalidCalls() {
        assertEquals("Error: unknown tool 'nope'", call("nope"))
        assertEquals("Error: create_note needs title", call("create_note", "content" to "x"))
        assertTrue(
            call("set_timer", "seconds" to "abc").contains("must be a number"),
        )
        assertEquals(78, tools.declarations.size)
    }

    @Test fun crossAppToolsReportMissingApps() {
        assertTrue(call("get_notes").startsWith("The Notes app is required"))
        assertEquals(
            "Error: confirmation required for create_note",
            call(
                "create_note",
                "title" to "T",
                "content" to "C",
            ),
        )
        assertTrue(call("get_todos").startsWith("The Todo app is required"))
        assertEquals("Error: confirmation required for create_todo", call("create_todo", "title" to "T"))
        assertEquals("Error: confirmation required for complete_todo", call("complete_todo", "id" to "1"))
        assertTrue(call("get_contacts").startsWith("The Contacts app is required"))
        assertEquals(
            "Error: confirmation required for create_contact",
            call(
                "create_contact",
                "name" to "A",
                "phone_number" to "1",
            ),
        )
        assertTrue(call("get_calendar_events").startsWith("The Calendar app is required"))
        assertEquals(
            "Error: confirmation required for create_calendar_event",
            call("create_calendar_event", "title" to "M", "start" to "1", "end" to "2"),
        )
        assertTrue(call("get_family_locations").startsWith("The FindFamily app is required"))
        assertEquals(
            "Error: confirmation required for create_location_share_link",
            call("create_location_share_link", "name" to "A", "duration_millis" to "60000"),
        )
        assertTrue(call("search_music", "query" to "jazz").startsWith("The Music app is required"))
        assertEquals("Error: confirmation required for play_music", call("play_music", "id" to "3", "type" to "song"))
        assertTrue(call("search_emails", "query" to "hi").startsWith("The Email app is required"))
        assertTrue(call("get_recent_emails").startsWith("The Email app"))
        assertEquals("Error: confirmation required for set_alarm", call("set_alarm", "hour" to "7", "minute" to "30"))
        assertEquals("Error: confirmation required for set_timer", call("set_timer", "seconds" to "60"))
        assertTrue(
            call("get_weather", "latitude" to "1.5", "longitude" to "2.5")
                .startsWith("The Weather app is required"),
        )
        assertTrue(call("get_weather_by_name", "location" to "Lisbon").startsWith("The Weather app"))
        assertTrue(call("astronomy_get_tonight").startsWith("The Astronomy app is required"))
        assertTrue(
            call("astronomy_get_tonight", "latitude" to "40.7", "longitude" to "-74.0")
                .startsWith("The Astronomy app is required"),
        )
        assertTrue(
            call("get_weather_forecast", "location" to "Lisbon", "days" to "4")
                .startsWith("The Weather app"),
        )
        assertTrue(
            call(
                "get_directions",
                "from_lat" to "1.0",
                "from_lng" to "2.0",
                "to_lat" to "3.0",
                "to_lng" to "4.0",
            ).startsWith("The Maps app is required"),
        )
        assertTrue(
            call(
                "get_ride_estimate",
                "pickup_lat" to "1.0",
                "pickup_lng" to "2.0",
                "dest_lat" to "3.0",
                "dest_lng" to "4.0",
            ).startsWith("The Taxi app is required"),
        )
        assertTrue(
            call("food_order_lookup", "name" to "Sushi", "lat" to "1.0", "lng" to "2.0")
                .startsWith("The FoodDelivery app is required"),
        )
        assertTrue(
            call("search_contacts", "query" to "ann").startsWith("The Contacts app is required"),
        )
        assertTrue(
            call("travel_get_trips", "when" to "upcoming", "limit" to "5")
                .startsWith("The Travel app is required"),
        )
    }

    @Test fun deviceToolsRunLocally() {
        val dateTime = call("get_local_current_date_time")
        assertTrue(dateTime.contains("epochMillis="), dateTime)
        // App list renders whatever Robolectric reports installed (possibly none).
        val appList = call("get_app_list")
        assertTrue(appList == "No apps found" || appList.startsWith("- "), appList)
        // Unknown package has no launch intent: missing-app handler answers.
        assertTrue(
            call("open_app", "package_id" to "com.example.absent")
                .startsWith("The com.example.absent app is required"),
        )
        assertEquals("Opened messaging app.", call("send_message", "recipient" to "123", "message" to "hi"))
        assertEquals("Opened dialer.", call("make_phone_call", "recipient" to "123"))
        assertEquals(
            "Conversation title set successfully",
            call("set_conversation_title", "new_title" to "Trip planning"),
        )
        assertEquals("Trip planning", InferenceService.newTitle)
    }

    @Test fun memoryToolsRoundTrip() {
        assertEquals("Success: Added memory", call("add_to_memory", "content" to "likes tea"))
        val listed = call("get_memories")
        assertTrue(listed.contains("likes tea"), listed)
        assertEquals("Success: Added memory", call("add_to_memory", "content" to "second"))
        assertTrue(call("get_memories").contains("second"))
    }

    @Test fun memoryToolsWithoutDaoError() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val noDao = AssistantTools(ctx, null)
            assertEquals("Error: MemoryDao is null", noDao.invoke(ParsedToolCall("get_memories", emptyMap())))
            assertEquals(
                "Error: MemoryDao is null",
                noDao.invoke(ParsedToolCall("add_to_memory", mapOf("content" to "x"))),
            )
            assertEquals(
                "Error: confirmation required for remove_memory",
                noDao.invoke(ParsedToolCall("remove_memory", mapOf("id" to "1"))),
            )
            val pending = noDao.createPending(ParsedToolCall("remove_memory", mapOf("id" to "1")))!!
            assertEquals("Error: MemoryDao is null", noDao.invokeConfirmed(pending.id))
        }

    @Test fun writeConfirmGateNeverExecutesUnconfirmed() {
        // create_note would report the missing Notes app if it executed; the gate must win.
        assertEquals(
            "Error: confirmation required for create_note",
            call("create_note", "title" to "T", "content" to "secret-body"),
        )
        // add_to_memory stays READ/ungated.
        assertEquals("Success: Added memory", call("add_to_memory", "content" to "likes tea"))
    }

    @Test fun invokeConfirmedIsIdempotentAndChecksExpiry() =
        runBlocking {
            val ctx2 = ApplicationProvider.getApplicationContext<android.content.Context>()
            var now = 1_000_000L
            var seq = 0
            val gated =
                AssistantTools(
                    ctx2,
                    db.memoryDao(),
                    nowMillis = { now },
                    idGenerator = { "pending-${seq++}" },
                )
            val pending =
                gated.createPending(
                    ParsedToolCall("remove_memory", mapOf("id" to "999")),
                )!!
            assertEquals("pending-0", pending.id)
            // First confirmed call executes (handler reports no such memory / dao result).
            val first = gated.invokeConfirmed(pending.id)
            assertTrue(first.contains("Removed") || first.startsWith("Success") || first.isNotBlank(), first)
            val second = gated.invokeConfirmed(pending.id)
            assertEquals("Error: pending tool call already consumed", second)
            assertEquals("Error: pending tool call not found", gated.invokeConfirmed("nope"))
            // Expired pending never executes.
            val expired =
                gated.createPending(
                    ParsedToolCall("remove_memory", mapOf("id" to "999")),
                )!!
            now += com.vayunmathur.openassistant.domain.PendingToolCall.TTL_MILLIS + 1
            assertEquals("Error: pending tool call expired", gated.invokeConfirmed(expired.id))
        }

    @Test fun renderUiValidatesAndStashesEnvelope() {
        // Invalid JSON and unusable components are errors and stash nothing.
        assertTrue(call("render_ui", "components_json" to "{not json").startsWith("Error:"), "bad json")
        assertEquals(null, tools.pendingRenderUi)
        assertTrue(
            call("render_ui", "components_json" to """{"components":[]}""").startsWith("Error: invalid A2UI"),
        )
        assertEquals(null, tools.pendingRenderUi)
        // Oversize payloads are rejected before stashing.
        val big = """{"components":[{"id":"root","component":"Text","text":"${"x".repeat(13_000)}"}]}"""
        assertTrue(call("render_ui", "components_json" to big).contains("too large"))
        assertEquals(null, tools.pendingRenderUi)
        // Valid UI succeeds, merges data_json, and is consumable exactly once by the engine.
        val ok =
            call(
                "render_ui",
                "components_json" to """{"components":[{"id":"root","component":"Text","text":"Hi"}]}""",
                "data_json" to """{"name":"Ada"}""",
            )
        assertEquals("UI rendered", ok)
        val stashed = tools.pendingRenderUi
        assertTrue(stashed != null && stashed.contains("Ada"), "$stashed")
        assertEquals(stashed, tools.consumePendingRenderUi())
        assertEquals(null, tools.consumePendingRenderUi())
        // Bare component arrays are accepted too.
        assertEquals(
            "UI rendered",
            call("render_ui", "components_json" to """[{"id":"root","component":"Text","text":"Yo"}]"""),
        )
        tools.consumePendingRenderUi()
    }

    @Test fun webToolsRunThroughHandlersWithFakeTransport() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val fake =
                com.vayunmathur.openassistant.network.AssistantWebTools(
                    transport = {
                        """{"type":"text","query":"sushi","text":[{"title":"Sushi Guide","url":"https://example.com/sushi","snippet":"All about sushi"}]}"""
                    },
                    readTransport = { proxyUrl ->
                        val target = java.net.URLDecoder.decode(proxyUrl.substringAfter("url="), "UTF-8")
                        com.vayunmathur.openassistant.network.ReadProxyResponse(
                            body =
                                """{"url":"$target","title":"Sushi Guide",""" +
                                    """"text":"Raw fish, explained.","truncated":false}""",
                        )
                    },
                    nowMillis = { 1_000L },
                )
            val webbed = AssistantTools(ctx, db.memoryDao(), webTools = fake)
            val search =
                webbed.invoke(
                    ParsedToolCall("web_search", mapOf("query" to "sushi", "count" to "5")),
                )
            assertTrue(search.contains("[1] Sushi Guide"), search)
            // web_search relies on inline Markdown citations rather than an A2UI card wall.
            assertEquals(null, webbed.consumePendingRenderUi())
            val read = webbed.invoke(ParsedToolCall("web_read_result", mapOf("index" to "1")))
            assertTrue(read.contains("Raw fish, explained."), read)
            val direct =
                webbed.invoke(
                    ParsedToolCall("web_read", mapOf("url" to "https://example.com/sushi")),
                )
            assertTrue(direct.contains("Raw fish, explained."), direct)
        }

    @Test fun messagingToolsGateAndDraftLocally() {
        assertTrue(call("find_conversations", "query" to "ann").startsWith("The Communicate app is required"))
        assertTrue(
            call("get_conversation_messages", "thread_key" to "Sim:1").startsWith("The Communicate app is required"),
        )
        assertEquals(
            "Error: confirmation required for send_message_v2",
            call("send_message_v2", "address" to "+1", "line" to "Sim", "body" to "hi"),
        )
        // draft_message is local: it renders the composer and sends nothing.
        val drafted =
            call(
                "draft_message",
                "address" to "+15551234",
                "line" to "Sim",
                "body" to "Running late",
            )
        assertTrue(drafted.contains("Composer shown"), drafted)
        val card = tools.consumePendingRenderUi()
        assertTrue(card != null && card.contains("msg.send") && card.contains("Running late"), "$card")
    }

    @Test fun foodToolsMissingAppAndLightWriteExecutes() {
        assertTrue(
            call("find_restaurants", "lat" to "1.0", "lng" to "2.0").startsWith("The FoodDelivery app is required"),
        )
        assertTrue(call("get_restaurant_menu", "merchant_id" to "3").startsWith("The FoodDelivery app is required"))
        assertTrue(call("food_get_cart").startsWith("The FoodDelivery app is required"))
        assertTrue(call("get_food_orders").startsWith("The FoodDelivery app is required"))
        // Light write: no confirmation gate — it executes (and reports the missing app here).
        val light = call("food_set_cart", "merchant_id" to "3", "items_json" to "[{\"itemId\":1,\"qty\":2}]")
        assertTrue(light.startsWith("The FoodDelivery app is required"), light)
        assertEquals(
            "Error: items_json must be a JSON array of {itemId, qty, modifierIds}",
            call("food_set_cart", "merchant_id" to "3", "items_json" to "not json"),
        )
        // Handoff-prep executes its read side only; it never gates and never orders.
        assertTrue(call("place_food_order", "merchant_id" to "3").startsWith("The FoodDelivery app is required"))
    }

    @Test fun shopToolsMissingAppAndPrepareOnly() {
        assertTrue(call("search_products", "query" to "mug").startsWith("The Shop app is required"))
        assertTrue(
            call(
                "get_product_detail",
                "shop_domain" to "s.example",
                "product_id" to "p1",
            ).startsWith("The Shop app is required"),
        )
        assertTrue(call("shop_get_cart").startsWith("The Shop app is required"))
        assertTrue(call("get_shop_orders").startsWith("The Shop app is required"))
        // Light writes execute without a gate (missing app surfaces here).
        assertTrue(
            call(
                "shop_add_to_cart",
                "shop_domain" to "s.example",
                "variant_id" to "v1",
            ).startsWith("The Shop app is required"),
        )
        assertTrue(call("shop_remove_from_cart", "variant_id" to "v1").startsWith("The Shop app is required"))
        // Handoff reads the cart only; there is no checkout tool at all.
        assertTrue(call("start_shop_checkout", "shop_domain" to "s.example").startsWith("The Shop app is required"))
        assertEquals(null, tools.specFor("shop_checkout"))
        assertEquals(null, tools.specFor("create_checkout"))
    }

    @Test fun appStoreToolsMissingAppAndReadOnly() {
        assertTrue(call("appstore_search_apps", "query" to "maps").startsWith("The App Store app is required"))
        assertTrue(call("appstore_get_updates").startsWith("The App Store app is required"))
        // Read-only: the tools execute without a confirmation gate, and no
        // install/uninstall/update-applying tool exists for the appstore.
        assertEquals(null, tools.specFor("appstore_install_app"))
        assertEquals(null, tools.specFor("appstore_uninstall_app"))
        assertEquals(null, tools.specFor("appstore_apply_updates"))
    }

    @Test fun riskClassificationMatchesDesign() {
        val gated =
            setOf(
                "create_note",
                "create_todo",
                "complete_todo",
                "create_contact",
                "create_calendar_event",
                "create_location_share_link",
                "play_music",
                "set_alarm",
                "set_timer",
                "remove_memory",
                "send_message_v2",
            )
        val light = setOf("food_set_cart", "shop_add_to_cart", "shop_remove_from_cart")
        val handoff = setOf("place_food_order", "start_shop_checkout")
        for (spec in com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS) {
            val expected =
                when (spec.name) {
                    in gated -> com.vayunmathur.openassistant.domain.ToolRisk.WRITE_CONFIRM
                    in light -> com.vayunmathur.openassistant.domain.ToolRisk.WRITE_LIGHT
                    in handoff -> com.vayunmathur.openassistant.domain.ToolRisk.HANDOFF_PREP
                    else -> com.vayunmathur.openassistant.domain.ToolRisk.READ
                }
            assertEquals(expected, spec.risk, spec.name)
        }
    }

    @Test fun unavailableTargetMessageGuardsWriteConfirmToolsBeforePrompting() =
        runBlocking {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val shadowPm = org.robolectric.Shadows.shadowOf(ctx.packageManager)
            val noteCall = ParsedToolCall("create_note", mapOf("title" to "Profile", "content" to "Name"))

            // 1. Companion app not installed -> friendly message before confirmation.
            val missing = tools.unavailableTargetMessage(noteCall)
            assertTrue(
                missing != null && missing.startsWith("The Notes app is required but not installed."),
                "$missing",
            )

            // Confirming a previously queued call when Notes is absent still returns a clean message.
            val pendingMissing = tools.createPending(noteCall)!!
            val confirmedMissing = tools.invokeConfirmed(pendingMissing.id)
            assertTrue(confirmedMissing.startsWith("The Notes app is required but not installed."), confirmedMissing)
            assertTrue(!confirmedMissing.contains("Unable to find explicit activity class"), confirmedMissing)

            // 2. Companion package installed without InsertIntent -> update-needed message.
            shadowPm.installPackage(
                android.content.pm
                    .PackageInfo()
                    .apply { packageName = "com.vayunmathur.notes" },
            )
            val outdated = tools.unavailableTargetMessage(noteCall)
            assertTrue(
                outdated != null && outdated.contains("The Notes app is installed but needs an update"),
                "$outdated",
            )
            val pendingOutdated = tools.createPending(noteCall)!!
            val confirmedOutdated = tools.invokeConfirmed(pendingOutdated.id)
            assertTrue(confirmedOutdated.contains("The Notes app is installed but needs an update"), confirmedOutdated)
            assertTrue(!confirmedOutdated.contains("AndroidManifest.xml"), confirmedOutdated)

            // 3. Explicit InsertIntent registered -> preflight passes (returns null).
            shadowPm.addActivityIfNotPresent(
                android.content.ComponentName("com.vayunmathur.notes", "com.vayunmathur.notes.intents.InsertIntent"),
            )
            assertEquals(null, tools.unavailableTargetMessage(noteCall))

            // 4. Local WRITE_CONFIRM tool (remove_memory) needs no companion app -> returns null.
            assertEquals(null, tools.unavailableTargetMessage(ParsedToolCall("remove_memory", mapOf("id" to "1"))))
        }
}
