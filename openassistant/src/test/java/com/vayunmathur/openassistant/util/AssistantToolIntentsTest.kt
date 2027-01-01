package com.vayunmathur.openassistant.util

import androidx.activity.ComponentActivity
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.intents.calendar.EventData
import com.vayunmathur.library.intents.clock.SetAlarmData
import com.vayunmathur.library.intents.clock.SetTimerData
import com.vayunmathur.library.intents.contacts.ContactData
import com.vayunmathur.library.intents.email.EmailData
import com.vayunmathur.library.intents.music.PlayMusicData
import com.vayunmathur.library.intents.notes.NoteData
import com.vayunmathur.library.intents.todo.CompleteTodoData
import com.vayunmathur.library.intents.todo.GetTodosQuery
import com.vayunmathur.library.intents.todo.InsertTodoData
import com.vayunmathur.library.util.IntentLauncher
import com.vayunmathur.openassistant.MainActivity
import com.vayunmathur.openassistant.data.AppDatabase
import com.vayunmathur.openassistant.platform.AssistantToolIntents
import com.vayunmathur.openassistant.platform.CreateLinkRequest
import com.vayunmathur.openassistant.platform.LauncherUnavailableException
import com.vayunmathur.openassistant.platform.MissingAppException
import com.vayunmathur.openassistant.platform.WeatherLatLonRequest
import com.vayunmathur.openassistant.platform.WeatherNameRequest
import com.vayunmathur.openassistant.platform.parseSetCartItems
import com.vayunmathur.openassistant.platform.summarizeConversationMessages
import com.vayunmathur.openassistant.platform.summarizeConversations
import com.vayunmathur.openassistant.platform.summarizeFoodCart
import com.vayunmathur.openassistant.platform.summarizeMenu
import com.vayunmathur.openassistant.platform.summarizePlaces
import com.vayunmathur.openassistant.platform.summarizeProducts
import com.vayunmathur.openassistant.platform.summarizeSendResult
import com.vayunmathur.openassistant.platform.summarizeShopCart
import kotlinx.coroutines.test.runTest
import org.robolectric.Robolectric
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * AssistantToolIntents against Robolectric: cross-app packages are not
 * installed, so every IPC tool surfaces the missing-app path; memory tools
 * run against a real in-memory DAO.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class AssistantToolIntentsTest {
    private lateinit var tools: AssistantToolIntents
    private lateinit var db: AppDatabase

    @BeforeTest fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        MainActivity.intentLauncher = IntentLauncher(activity)
        tools = AssistantToolIntents(ctx)
        db =
            Room
                .inMemoryDatabaseBuilder(ctx, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }

    @AfterTest fun tearDown() {
        db.close()
    }

    @Test fun missingAppMessagesNameTheApp() {
        assertTrue(
            AssistantToolIntents
                .getMissingAppMessage("com.vayunmathur.notes")
                .startsWith("The Notes app is required but not installed."),
        )
        assertTrue(
            AssistantToolIntents
                .getMissingAppMessage("com.vayunmathur.todo")
                .contains("The Todo app"),
        )
        // Unknown packages fall back to the raw package name.
        assertTrue(
            AssistantToolIntents
                .getMissingAppMessage("com.example.other")
                .startsWith("The com.example.other app is required"),
        )
        assertTrue(
            tools
                .handleMissingApp("com.vayunmathur.clock")
                .contains("Try to help the user with your own knowledge instead."),
        )
    }

    @Test fun runToolWrapsSuccessAndErrors() =
        runTest {
            assertEquals("done", tools.runTool { "done" })
            assertEquals("Error: boom", tools.runTool { throw IllegalStateException("boom") })
            assertEquals("Error: null", tools.runTool { throw IllegalStateException() })
        }

    @Test fun runToolWrapsMissingApps() =
        runTest {
            val missing = tools.runTool { throw MissingAppException("com.vayunmathur.email") }
            assertTrue(missing.startsWith("The Email app is required"), missing)
        }

    @Test fun crossAppToolsThrowMissingApp() =
        runTest {
            assertFailsWith<MissingAppException> { tools.getNotes() }
            assertFailsWith<MissingAppException> { tools.insertNote(NoteData(title = "t", content = "c")) }
            assertFailsWith<MissingAppException> { tools.getTodos(GetTodosQuery()) }
            assertFailsWith<MissingAppException> { tools.insertTodo(InsertTodoData(title = "t")) }
            assertFailsWith<MissingAppException> { tools.completeTodo(CompleteTodoData(id = "1")) }
            assertFailsWith<MissingAppException> { tools.getContacts() }
            assertFailsWith<MissingAppException> { tools.insertContact(ContactData(name = "Ann", phoneNumber = "123")) }
            assertFailsWith<MissingAppException> { tools.getCalendarEvents() }
            assertFailsWith<MissingAppException> {
                tools.insertCalendarEvent(EventData(title = "Meet", start = 1L, end = 2L))
            }
            assertFailsWith<MissingAppException> { tools.getFamilyLocations() }
            assertFailsWith<MissingAppException> { tools.createLocationShareLink("Ann", 60_000.0) }
            assertFailsWith<MissingAppException> { tools.searchMusic("jazz") }
            assertFailsWith<MissingAppException> { tools.playMusic(PlayMusicData(id = 1L, type = "song")) }
            assertFailsWith<MissingAppException> { tools.searchEmails("invoice") }
            assertFailsWith<MissingAppException> { tools.getRecentEmails() }
            assertFailsWith<MissingAppException> {
                tools.setAlarm(SetAlarmData(hour = 7, minute = 30))
            }
            assertFailsWith<MissingAppException> { tools.setTimer(SetTimerData(seconds = 300)) }
            assertFailsWith<MissingAppException> { tools.getWeather(1.0, 2.0) }
            assertFailsWith<MissingAppException> { tools.getWeatherByName("Lisbon") }
            assertFailsWith<MissingAppException> { tools.getDirections(1.0, 2.0, 3.0, 4.0, "drive") }
            assertFailsWith<MissingAppException> { tools.getRideEstimate(1.0, 2.0, 3.0, 4.0, "", "") }
            assertFailsWith<MissingAppException> { tools.foodOrderLookup("Sushi", 1.0, 2.0, "") }
            assertFailsWith<MissingAppException> { tools.searchContacts("ann") }
            assertTrue(
                AssistantToolIntents.getMissingAppMessage("com.vayunmathur.maps").contains("The Maps app"),
            )
            assertTrue(
                AssistantToolIntents.getMissingAppMessage("com.vayunmathur.taxi").contains("The Taxi app"),
            )
            assertTrue(
                AssistantToolIntents
                    .getMissingAppMessage("com.vayunmathur.fooddelivery")
                    .contains("The FoodDelivery app"),
            )
            // And via runTool they become the friendly message instead of a throw.
            assertTrue(tools.runTool { tools.getNotes() }.startsWith("The Notes app is required"))
        }

    @Test fun memoryToolsUseDao() =
        runTest {
            val dao = db.memoryDao()
            assertEquals("Error: MemoryDao is null", tools.getMemories(null))
            assertEquals("Error: MemoryDao is null", tools.addToMemory(null, "x"))
            assertEquals("Error: MemoryDao is null", tools.removeMemory(null, 1.0))

            assertEquals("Success: Added memory", tools.addToMemory(dao, "likes tea"))
            tools.addToMemory(dao, "lives in Lisbon")
            val all = tools.getMemories(dao)
            assertTrue(all.contains("likes tea"), all)
            assertTrue(all.contains("lives in Lisbon"), all)
            val id = dao.getAll().first { it.content == "likes tea" }.id
            assertEquals("Success: Removed memory with id $id", tools.removeMemory(dao, id.toDouble()))
            assertEquals(listOf("lives in Lisbon"), dao.getAll().map { it.content })
        }

    @Test fun messagingToolsThrowMissingAppAndSummariesTruncate() =
        runTest {
            assertFailsWith<MissingAppException> { tools.findConversations("ann", 5) }
            assertFailsWith<MissingAppException> { tools.getConversationMessages("Sim:1", 10) }
            assertFailsWith<MissingAppException> {
                tools.sendMessageV2(
                    com.vayunmathur.library.intents.communicate
                        .SendMessageRequest("+1", "Sim", "hi"),
                )
            }
            assertTrue(
                AssistantToolIntents
                    .getMissingAppMessage("com.vayunmathur.communicate")
                    .contains("The Communicate app"),
            )
            val convs =
                summarizeConversations(
                    listOf(
                        com.vayunmathur.library.intents.communicate.ConversationData(
                            "Sim:1",
                            "+1555",
                            "Ann",
                            "see you",
                            "Sim",
                            false,
                        ),
                    ),
                )
            assertTrue(convs.contains("thread_key=Sim:1") && convs.contains("Ann"), convs)
            assertEquals("No conversations found", summarizeConversations(emptyList()))
            val msgs =
                summarizeConversationMessages(
                    listOf(
                        com.vayunmathur.library.intents.communicate.ConversationMessageData(
                            "hello",
                            "+1555",
                            1L,
                            false,
                            "Sim",
                        ),
                    ),
                )
            assertTrue(msgs.contains("hello"), msgs)
            assertEquals(
                "Success: Message sent",
                summarizeSendResult(
                    com.vayunmathur.library.intents.communicate
                        .SendMessageResult(true),
                ),
            )
            assertTrue(
                summarizeSendResult(
                    com.vayunmathur.library.intents.communicate.SendMessageResult(
                        false,
                        "GOOGLE_VOICE_REQUIRES_ACTIVITY",
                    ),
                ).contains("Google Voice"),
            )
        }

    @Test fun mapsPlaceSummariesCapCountAndText() {
        val long = "x".repeat(300)
        val places =
            (1..15).map {
                com.vayunmathur.library.intents.maps.PlaceData(
                    id = "poi:$it",
                    name = long,
                    address = long,
                    lat = 1.0,
                    lng = 2.0,
                    category = "Cafe",
                )
            }
        val out = summarizePlaces(places)
        val lines = out.lines()
        assertEquals(10, lines.size)
        assertTrue(lines.all { it.length <= 10 + 120 + 3 + 120 + 8 + 40 }, out)
        assertTrue(out.contains("lat=1.0 lng=2.0"), out)
        assertEquals("No places found", summarizePlaces(emptyList()))
        assertEquals(
            "No saved places found",
            summarizePlaces(emptyList(), emptyMessage = "No saved places found"),
        )
    }

    @Test fun foodToolsThrowMissingAppAndSummariesParse() =
        runTest {
            assertFailsWith<MissingAppException> { tools.findRestaurants("sushi", 1.0, 2.0, 5) }
            assertFailsWith<MissingAppException> { tools.getRestaurantMenu(7) }
            assertFailsWith<MissingAppException> { tools.getFoodCart() }
            assertFailsWith<MissingAppException> { tools.getFoodOrders() }
            val parsed = parseSetCartItems("[{\"itemId\":1,\"qty\":2,\"modifierIds\":[3]}]")
            assertEquals(1, parsed?.size)
            assertEquals(3, parsed?.first()?.modifierIds?.first())
            assertEquals(null, parseSetCartItems("nope"))
            assertEquals(null, parseSetCartItems("[{\"qty\":2}]"))
            val cart =
                summarizeFoodCart(
                    com.vayunmathur.library.intents.fooddelivery.CartData(
                        merchantId = 7,
                        merchantName = "Sushi",
                        items =
                            listOf(
                                com.vayunmathur.library.intents.fooddelivery
                                    .CartItemData(1, "Roll", 2, emptyList(), 2400),
                            ),
                        totalCents = 2400,
                    ),
                )
            assertTrue(cart.contains("Roll") && cart.contains("2400c"), cart)
            assertEquals(
                "Cart is empty",
                summarizeFoodCart(
                    com.vayunmathur.library.intents.fooddelivery
                        .CartData(),
                ),
            )
            assertTrue(
                summarizeMenu(
                    com.vayunmathur.library.intents.fooddelivery
                        .MenuData(error = "DOWN"),
                ).contains("DOWN"),
            )
        }

    @Test fun shopToolsThrowMissingAppAndSummaries() =
        runTest {
            assertFailsWith<MissingAppException> { tools.searchProducts("mug", 5) }
            assertFailsWith<MissingAppException> { tools.getProductDetail("s.example", "p1", null) }
            assertFailsWith<MissingAppException> { tools.getShopCart() }
            assertFailsWith<MissingAppException> { tools.getShopOrders() }
            assertTrue(
                AssistantToolIntents.getMissingAppMessage("com.vayunmathur.shop").contains("The Shop app"),
            )
            val products =
                summarizeProducts(
                    listOf(
                        com.vayunmathur.library.intents.shop.ProductData(
                            "Mug",
                            "p1",
                            "v1",
                            "s.example",
                            "Store",
                            1500,
                            "USD",
                            "",
                            true,
                        ),
                    ),
                )
            assertTrue(products.contains("variant_id=v1"), products)
            val cart =
                summarizeShopCart(
                    com.vayunmathur.library.intents.shop.CartData(
                        stores =
                            listOf(
                                com.vayunmathur.library.intents.shop.CartStoreData(
                                    "s.example",
                                    "Store",
                                    listOf(
                                        com.vayunmathur.library.intents.shop.CartLineData(
                                            "Mug",
                                            "Blue",
                                            "v1",
                                            "s.example",
                                            "Store",
                                            1500,
                                            "USD",
                                            2,
                                        ),
                                    ),
                                ),
                            ),
                        totalItems = 2,
                    ),
                )
            assertTrue(cart.contains("Mug") && cart.contains("Store"), cart)
            assertEquals(
                "Shop cart is empty",
                summarizeShopCart(
                    com.vayunmathur.library.intents.shop
                        .CartData(),
                ),
            )
        }

    @Test fun requestPayloadShapes() {
        assertEquals(3.5, WeatherLatLonRequest(3.5, -1.25).latitude)
        assertEquals("Lisbon", WeatherNameRequest("Lisbon").name)
        assertEquals(90L, CreateLinkRequest("Ann", 90L).expiryMillis)
        assertTrue(EmailData::class.java.name.endsWith("EmailData"))
    }

    @Test fun nullIntentLauncherReturnsGracefulMessageInsteadOfCrashing() =
        runTest {
            val saved = MainActivity.intentLauncherOrNull
            try {
                MainActivity.intentLauncher = null
                assertFailsWith<LauncherUnavailableException> { tools.getNotes() }
                assertFailsWith<LauncherUnavailableException> {
                    tools.insertNote(NoteData(title = "Groceries", content = "milk"))
                }
                assertEquals(
                    "Please open OpenAssistant on your phone to access Notes.",
                    tools.runTool { tools.getNotes() },
                )
                assertEquals(
                    "Please open OpenAssistant on your phone to access Files.",
                    tools.runTool { tools.searchFiles("budget", 5).toString() },
                )
            } finally {
                MainActivity.intentLauncher = saved
            }
        }

    @Test fun appNamesCoverAllTargetsAndLiveInfoAppsSuggestWebSearch() {
        assertEquals("Files", AssistantToolIntents.appNameFor("com.vayunmathur.files"))
        assertEquals("Photos", AssistantToolIntents.appNameFor("com.vayunmathur.photos"))
        assertEquals("YouPipe", AssistantToolIntents.appNameFor("com.vayunmathur.youpipe"))
        assertEquals("Games Hub", AssistantToolIntents.appNameFor("com.vayunmathur.games.hub"))

        val liveInfo =
            listOf(
                "com.vayunmathur.weather" to "Weather",
                "com.vayunmathur.news" to "News",
                "com.vayunmathur.astronomy" to "Astronomy",
                "com.vayunmathur.shop" to "Shop",
                "com.vayunmathur.translate" to "Translate",
            )
        for ((pkg, label) in liveInfo) {
            assertEquals(
                "The $label app is required but not installed. " +
                    "[Download from GitHub](https://github.com/vayun-mathur/Modern-Apps). " +
                    "Use web_search to answer with current information instead if helpful.",
                tools.handleMissingApp(pkg),
            )
        }
        assertTrue(
            tools
                .handleMissingApp("com.vayunmathur.notes")
                .endsWith("Try to help the user with your own knowledge instead."),
        )
    }

    class ThrowingNotFoundActivity : ComponentActivity() {
        override fun startActivity(intent: android.content.Intent) {
            val component = intent.component
            throw android.content.ActivityNotFoundException(
                "Unable to find explicit activity class {${component?.packageName}/${component?.className}}; " +
                    "have you declared this activity in your AndroidManifest.xml?",
            )
        }
    }

    @Test fun outdatedCompanionAppReportsUpdateNeededWithoutRawException() =
        runTest {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val pkg = "com.vayunmathur.notes"
            org.robolectric.Shadows.shadowOf(ctx.packageManager).installPackage(
                android.content.pm.PackageInfo().apply { packageName = pkg },
            )
            val err = assertFailsWith<MissingAppException> { tools.insertNote(NoteData("T", "C")) }
            assertTrue(err.needsUpdate, "installed package missing activity should set needsUpdate")
            val message = tools.runTool {
                tools.insertNote(NoteData("T", "C"))
                "ok"
            }
            assertTrue(message.contains("The Notes app is installed but needs an update"), message)
            assertTrue(!message.contains("ActivityNotFoundException"), message)
            assertTrue(!message.contains("AndroidManifest.xml"), message)
        }

    @Test fun activityNotFoundFromStartActivityNeverLeaksRawManifestError() =
        runTest {
            val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
            val shadowPm = org.robolectric.Shadows.shadowOf(ctx.packageManager)
            val targets =
                listOf(
                    "com.vayunmathur.notes" to "com.vayunmathur.notes.intents.InsertIntent",
                    "com.vayunmathur.clock" to "com.vayunmathur.clock.intents.SetAlarmIntent",
                    "com.vayunmathur.calendar" to "com.vayunmathur.calendar.intents.InsertIntent",
                    "com.vayunmathur.contacts" to "com.vayunmathur.contacts.intents.InsertIntent",
                    "com.vayunmathur.todo" to "com.vayunmathur.todo.intents.InsertTodoIntent",
                    "com.vayunmathur.communicate" to "com.vayunmathur.communicate.intents.SendMessageIntent",
                )
            for ((pkg, cls) in targets) {
                shadowPm.addActivityIfNotPresent(android.content.ComponentName(pkg, cls))
            }
            val throwingActivity = Robolectric.buildActivity(ThrowingNotFoundActivity::class.java).setup().get()
            val saved = MainActivity.intentLauncherOrNull
            MainActivity.intentLauncher = IntentLauncher(throwingActivity)
            try {
                val calls: List<Pair<String, suspend () -> String>> =
                    listOf(
                        "Notes" to {
                            tools.runTool {
                                tools.insertNote(NoteData("T", "C"))
                                "ok"
                            }
                        },
                        "Clock" to {
                            tools.runTool {
                                tools.setAlarm(SetAlarmData(7, 30))
                                "ok"
                            }
                        },
                        "Calendar" to {
                            tools.runTool {
                                tools.insertCalendarEvent(EventData("Meet", 1L, 2L))
                                "ok"
                            }
                        },
                        "Contacts" to {
                            tools.runTool {
                                tools.insertContact(ContactData("Ann", "123"))
                                "ok"
                            }
                        },
                        "Todo" to {
                            tools.runTool { tools.insertTodo(InsertTodoData("Buy milk")) }
                        },
                        "Communicate" to {
                            tools.runTool {
                                tools
                                    .sendMessageV2(
                                        com.vayunmathur.library.intents.communicate
                                            .SendMessageRequest("+1", "Sim", "hi"),
                                    ).toString()
                            }
                        },
                    )
                for ((appLabel, invokeCall) in calls) {
                    val result = invokeCall()
                    assertTrue(result.contains("The $appLabel app"), "$appLabel: $result")
                    assertTrue(!result.contains("Unable to find explicit activity class"), "$appLabel: $result")
                    assertTrue(!result.contains("AndroidManifest.xml"), "$appLabel: $result")
                }
            } finally {
                MainActivity.intentLauncher = saved
            }
        }

    @Test fun runToolCatchesDirectActivityNotFoundExceptionCleanly() =
        runTest {
            val result =
                tools.runTool {
                    throw android.content.ActivityNotFoundException(
                        "Unable to find explicit activity class {com.vayunmathur.notes/com.vayunmathur.notes.intents.InsertIntent}; " +
                            "have you declared this activity in your AndroidManifest.xml?",
                    )
                }
            assertTrue(result.contains("not installed or needs an update"), result)
            assertTrue(!result.contains("AndroidManifest.xml"), result)
            assertTrue(!result.contains("Unable to find explicit activity class"), result)
        }
}
