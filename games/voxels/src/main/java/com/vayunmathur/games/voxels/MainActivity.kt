@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
// Game bootstrap: 388-line onCreate wires engine/JNI/multiplayer/UI in one place,
// with tuning literals inline. Splitting working game glue risks behavior drift;
// exception/parameter/import rules below still apply to this file.
@file:Suppress("MagicNumber", "MaxLineLength", "LongMethod", "CyclomaticComplexMethod")

package com.vayunmathur.games.voxels

import com.vayunmathur.games.voxels.R
import androidx.compose.ui.res.stringResource
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.vayunmathur.games.voxels.data.GameSettingsStore
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.domain.NetStatus
import com.vayunmathur.games.voxels.network.JoinRequests
import com.vayunmathur.games.voxels.network.MultiplayerPump
import com.vayunmathur.games.voxels.network.VoxelsSync
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.games.voxels.ui.BossBar
import com.vayunmathur.games.voxels.ui.ChestOverlay
import com.vayunmathur.games.voxels.ui.DebugOverlay
import com.vayunmathur.games.voxels.ui.FloatingLookJoystick
import com.vayunmathur.games.voxels.ui.FurnaceOverlay
import com.vayunmathur.games.voxels.ui.GlideIndicator
import com.vayunmathur.games.voxels.ui.HealthOverlay
import com.vayunmathur.games.voxels.ui.HoldButton
import com.vayunmathur.games.voxels.ui.Hotbar
import com.vayunmathur.games.voxels.ui.InventoryOverlay
import com.vayunmathur.games.voxels.ui.InventoryState
import com.vayunmathur.games.voxels.ui.LoadPhase
import com.vayunmathur.games.voxels.ui.LoadingOverlay
import com.vayunmathur.games.voxels.ui.Joystick
import com.vayunmathur.games.voxels.ui.SettingsSheet
import com.vayunmathur.games.voxels.ui.StonecutterOverlay
import com.vayunmathur.games.voxels.ui.JoinRequestChip
import com.vayunmathur.games.voxels.ui.OnlineHud
import com.vayunmathur.games.voxels.ui.TradeOverlay
import com.vayunmathur.games.voxels.ui.UseButton
import com.vayunmathur.games.voxels.ui.VoxelSurfaceView
import com.vayunmathur.games.voxels.ui.VoxelsTheme
import com.vayunmathur.games.voxels.platform.MusicFx
import com.vayunmathur.games.voxels.platform.SoundFx
import com.vayunmathur.games.voxels.platform.VoxelsAchievements
import com.vayunmathur.games.voxels.util.VoxelsNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.AchievementNotification
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.installRageShakeOverlay
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.GameHubComposeHook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import kotlin.math.PI

// Queued world-tap kinds (engine_part1.rs ACTION_*).
private const val ACTION_PLACE = 0
private const val ACTION_ACT = 1

/** Game activity for Voxels; owns the engine session, pause state, and in-game HUD. */
class MainActivity : ComponentActivity() {
    // Pause-menu state lives on the activity so onStop can pause the game: coming back from Home or
    // the lock screen lands on the pause menu instead of straight into whatever was attacking.
    private var paused by mutableStateOf(false)

    // JNI boundary: native throws unchecked exceptions, all logged here.
    @Suppress("TooGenericExceptionCaught")
    private fun initEngine(worldDir: String, worldSeed: Int) {
        try {
            if (!VoxelsNative.nativeInit(worldDir, worldSeed)) {
                Log.error(TAG, "nativeInit returned false for $worldDir")
                AppMessages.show(getString(R.string.world_load_failed))
            }
        } catch (e: RuntimeException) {
            Log.error(TAG, "nativeInit failed", e)
            AppMessages.show(getString(R.string.world_load_failed))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PAUSED, paused)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paused = savedInstanceState?.getBoolean(STATE_PAUSED, false) ?: false
        enableEdgeToEdge()
        installRageShakeOverlay()
        hideSystemBars()
        // World to load: passed by MenuActivity. Fall back to a default world if launched directly.
        val worldDir = intent.getStringExtra("world_dir")
            ?: java.io.File(filesDir, "worlds/default").apply { mkdirs() }.absolutePath
        val worldSeed = intent.getIntExtra("world_seed", 0xB10CCA)
        // The world's directory name is its id (see WorldManager.createWorld). Deriving it here beats
        // widening the Intent contract MenuActivity already has.
        val worldId = java.io.File(worldDir).name
        // Online multiplayer extras (absent for local single-player worlds).
        val online = intent.getBooleanExtra("online", false)
        val netRole = intent.getIntExtra("net_role", 0)
        val sharedWorldId = intent.getStringExtra("world_id") ?: ""
        val worldKeyB64 = intent.getStringExtra("world_key") ?: ""
        val ownerDevice = intent.getStringExtra("owner_device") ?: ""
        val worldName = intent.getStringExtra("world_name") ?: ""
        if (online) {
            try {
                NetworkClient.init(applicationContext, TrustBundle.FIRST_PARTY)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "Failed to initialize FIRST_PARTY trust bundle", e)
            }
        }
        // Absent for worlds launched by older menus: those are creative, as they always were.
        val creative = intent.getStringExtra("world_mode") != WorldMode.SURVIVAL
        if (VoxelsNative.isAvailable) {
            // Put the engine in host/client mode before the engine thread starts ticking.
            if (online) VoxelsNative.runSafely("nativeSetRole") { VoxelsNative.nativeSetRole(netRole) }
            VoxelsNative.runSafely("nativeSetCreative") { VoxelsNative.nativeSetCreative(creative) }
            // Returns immediately: the world is generated and meshed on the engine thread behind
            // the loading overlay, never on the main thread.
            initEngine(worldDir, worldSeed)
        }
        setContent {
            VoxelsTheme {
                // Synthesise/load procedural sound effects off the main thread.
                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) { SoundFx.init(this@MainActivity) }
                }
                // Empty until the engine publishes the real inventory (it used to show a fake starter
                // kit that didn't match a loaded save for the first frames).
                var inventoryJson by remember { mutableStateOf("{}") }
                var debugJson by remember { mutableStateOf("Voxels Engine\nInitializing Vulkan...\nMatcha Atlas 64x64") }
                var healthJson by remember { mutableStateOf("{}") }
                // Player settings (gear button). The debug readout is now one of them, off by default.
                var settings by remember { mutableStateOf(GameSettingsStore.load(this@MainActivity)) }
                LaunchedEffect(settings) {
                    MusicFx.setVolume(settings.musicVolume)
                    SoundFx.volume = settings.sfxVolume
                    VoxelsNative.runSafely("setLookSensitivity") { VoxelsNative.setLookSensitivity(settings.lookSensitivity) }
                    GameSettingsStore.save(this@MainActivity, settings)
                }
                var flying by rememberSaveable { mutableStateOf(false) }
                var sneaking by rememberSaveable { mutableStateOf(false) }
                val activity = LocalActivity.current
                // The full-screen screens over the world are destinations pushed over the
                // game, not open/closed booleans: Back pops the top one, so the closing order
                // is the stack order. This stack is state only — the surface and HUD below are
                // composed unconditionally and the overlays are drawn over them in stack
                // order, exactly where the old `if (xOpen)` blocks sat, so pushing or popping
                // an overlay never disturbs the Vulkan surface or the render loop.
                val backStack = rememberNavBackStack<Route>(Route.Game(worldId))
                // Overlay presence, derived from the stack for the engine polls below.
                val inventoryOpen = backStack.backStack.any { it is Route.Inventory }
                val furnaceOpen = backStack.backStack.any { it is Route.Furnace }
                val chestOpen = backStack.backStack.any { it is Route.Chest }
                val settingsOpen = backStack.backStack.any { it is Route.Settings }
                // Opening a screen that is already on the stack refreshes its arguments
                // (a second furnace tap re-reads blast-ness) instead of stacking a duplicate.
                fun openOverlay(route: Route) {
                    val idx = backStack.backStack.indexOfLast { it::class == route::class }
                    if (idx >= 0) backStack.set(idx, route) else backStack.add(route)
                }
                fun closeOverlay(route: Route) {
                    if (backStack.backStack.lastOrNull() == route) backStack.pop()
                    else if (backStack.backStack.contains(route)) {
                        backStack.reset(*backStack.backStack.filterNot { it == route }.toTypedArray())
                    }
                }
                // Closing a chest also tells the engine it is closed, on every close path.
                fun closeChest() {
                    closeOverlay(Route.Chest)
                    VoxelsNative.runSafely("closeContainer") { VoxelsNative.closeContainer() }
                }
                var recipesJson by remember { mutableStateOf("[]") }
                var blessingsJson by remember { mutableStateOf("""{"slots":[]}""") }
                var blessingCatalogJson by remember { mutableStateOf("[]") }
                var smeltingJson by remember { mutableStateOf("[]") }
                var smeltJson by remember { mutableStateOf("{}") }
                var containerJson by remember { mutableStateOf("""{"slots":[]}""") }
                var cutsJson by remember { mutableStateOf("[]") }
                var tradesJson by remember { mutableStateOf("{}") }
                // Online multiplayer HUD state.
                var netStatus by remember { mutableStateOf<NetStatus>(NetStatus.Connecting) }
                var peersJson by remember { mutableStateOf("[]") }
                var unsentCount by remember { mutableStateOf(0) }
                LaunchedEffect(Unit) {
                    VoxelsNative.runSafely("loadStaticCatalogs") {
                        recipesJson = VoxelsNative.getRecipesJson()
                        smeltingJson = VoxelsNative.getSmeltingJson()
                        blessingCatalogJson = VoxelsNative.getBlessingCatalogJson()
                        cutsJson = VoxelsNative.getCutsJson()
                    }
                }
                // World loading runs on the engine thread; poll it for the loading overlay. The phase
                // can drop back to meshing if the renderer ever has to be rebuilt.
                var loadPhase by remember { mutableIntStateOf(if (VoxelsNative.isAvailable) LoadPhase.GENERATING else LoadPhase.READY) }
                var loadProgress by remember { mutableFloatStateOf(0f) }
                LaunchedEffect(Unit) {
                    while (isActive && VoxelsNative.isAvailable) {
                        VoxelsNative.runSafelyQuiet("pollLoadState") {
                            loadPhase = VoxelsNative.nativeLoadState()
                            loadProgress = VoxelsNative.nativeLoadProgress()
                        }
                        delay(if (loadPhase == LoadPhase.READY) 500 else 100)
                    }
                }
                // Size of the world view in px; the Use button aims at its centre (the crosshair).
                var worldSize by remember { mutableStateOf(IntSize.Zero) }
                // Results of queued world taps: sounds, and the menus an interactive block opens.
                LaunchedEffect(Unit) {
                    while (isActive && VoxelsNative.isAvailable) {
                        val rawResults = VoxelsNative.runSafely("drainActionResults", "[]") { VoxelsNative.drainActionResults() }
                        val results = try {
                            JSONArray(rawResults)
                        } catch (e: JSONException) {
                            Log.debug(TAG, "Malformed action results JSON", e)
                            JSONArray()
                        }
                        for (i in 0 until results.length()) {
                            val r = results.optJSONArray(i) ?: continue
                            val kind = r.optInt(0)
                            val code = r.optInt(1)
                            // Mine/attack/use: a sound when something happened. Place/interact below.
                            if (kind == ACTION_ACT) {
                                if (code == 1) SoundFx.playBreak()
                            } else when (code) {
                                1 -> SoundFx.playPlace()
                                11 -> openOverlay(Route.Inventory(startTab = 2)) // crafting table
                                12, 14 -> { // furnace / blast furnace
                                    smeltJson = VoxelsNative.runSafely("getSmeltJson", "{}") { VoxelsNative.getSmeltJson() }
                                    openOverlay(Route.Furnace(isBlast = code == 14))
                                }
                                13 -> { // jukebox: play the held disc (or stop)
                                    val inv = try {
                                        com.vayunmathur.games.voxels.ui.voxelsJson.decodeFromString<InventoryState>(inventoryJson)
                                    } catch (e: SerializationException) {
                                        Log.debug(TAG, "Malformed inventory JSON for jukebox", e)
                                        null
                                    } catch (e: IllegalArgumentException) {
                                        Log.debug(TAG, "Invalid inventory JSON for jukebox", e)
                                        null
                                    }
                                    val held = inv?.slots?.getOrNull(inv.selected)?.id ?: 0
                                    MusicFx.toggle(this@MainActivity, com.vayunmathur.games.voxels.ui.discTrack[held])
                                }
                                15 -> openOverlay(Route.Stonecutter) // stonecutter
                                // Every villager has its own profession and level, so the stall is
                                // read fresh from the one that was tapped.
                                20 -> {
                                    tradesJson = VoxelsNative.runSafely("getTradesJson", "{}") { VoxelsNative.getTradesJson() }
                                    openOverlay(Route.Trade)
                                }
                                30 -> { // chest
                                    containerJson = VoxelsNative.runSafely("getContainerJson", """{"slots":[]}""") { VoxelsNative.getContainerJson() }
                                    openOverlay(Route.Chest)
                                    // Online clients mirror host state: ask for the real contents.
                                    if (online) VoxelsNative.runSafely("netRequestContainer") { VoxelsNative.netRequestContainer() }
                                    SoundFx.playPlace()
                                }
                                41 -> SoundFx.playPlace() // ignited a portal
                            }
                        }
                        delay(16)
                    }
                }
                var achievements by remember { mutableStateOf<VoxelsAchievements?>(null) }
                val newAchievement by (achievements?.newAchievement?.collectAsState() ?: remember { mutableStateOf(null) })

                LaunchedEffect(Unit) {
                    achievements = withContext(Dispatchers.IO) {
                        try {
                            val json = assets.open("achievements.json").bufferedReader().use { it.readText() }
                            VoxelsAchievements(this@MainActivity, json, worldId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IOException) {
                            Log.error(TAG, "Failed to read achievements.json", e)
                            null
                        } catch (e: SerializationException) {
                            Log.error(TAG, "Failed to parse achievements.json", e)
                            null
                        } catch (e: IllegalArgumentException) {
                            Log.error(TAG, "Invalid achievements.json", e)
                            null
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    var prevHp = 20f
                    // Footsteps and atmosphere cues arrive as monotonic counters; a change means the
                    // engine wants a sound. See ambience.rs.
                    var prevStep = -1
                    var prevCue = -1
                    while (isActive) {
                        if (VoxelsNative.isAvailable) {
                            VoxelsNative.runSafelyQuiet("pollHudState") {
                                try {
                                    val amb = JSONObject(VoxelsNative.getAmbienceJson())
                                    val stepN = amb.optInt("stepN", prevStep)
                                    if (prevStep >= 0 && stepN != prevStep) {
                                        SoundFx.playStep(amb.optInt("stepMat", 0))
                                    }
                                    prevStep = stepN
                                    val cueN = amb.optInt("cueN", prevCue)
                                    if (prevCue >= 0 && cueN != prevCue) {
                                        when (amb.optInt("cueKind", 0)) {
                                            1 -> SoundFx.playCave()
                                            2 -> SoundFx.playStalk()
                                        }
                                    }
                                    prevCue = cueN
                                } catch (e: JSONException) {
                                    Log.debug(TAG, "Malformed ambience JSON", e)
                                }
                                inventoryJson = VoxelsNative.getInventoryJson()
                                debugJson = VoxelsNative.getDebugJson()
                                if (furnaceOpen) smeltJson = VoxelsNative.getSmeltJson()
                                if (chestOpen) containerJson = VoxelsNative.getContainerJson()
                                if (inventoryOpen) {
                                    blessingsJson = VoxelsNative.getBlessingsJson()
                                    // Recipes reveal themselves as the player picks up ingredients.
                                    recipesJson = VoxelsNative.getRecipesJson()
                                }
                                try {
                                    healthJson = VoxelsNative.getHealthJson()
                                    val hp = JSONObject(healthJson).optDouble("hp", prevHp.toDouble()).toFloat()
                                    if (hp < prevHp - 0.5f) {
                                        if (prevHp - hp > 6f) SoundFx.playExplode()
                                        else SoundFx.playHurt()
                                    }
                                    prevHp = hp
                                } catch (e: JSONException) {
                                    Log.debug(TAG, "Malformed health JSON", e)
                                }
                                try {
                                    flying = JSONObject(debugJson).optBoolean("flying", flying)
                                } catch (e: JSONException) {
                                    Log.debug(TAG, "Debug payload is not JSON", e)
                                }
                                val stats = VoxelsNative.getStatsJson()
                                try {
                                    val obj = JSONObject(stats)
                                    val placed = obj.optInt("placed", 0)
                                    val broken = obj.optInt("broken", 0)
                                    val walked = obj.optInt("walked", 0)
                                    achievements?.let { mgr ->
                                        if (broken > 0) mgr.unlock("first_block")
                                        if (placed > 0) mgr.unlock("first_place")
                                        mgr.progress("builder_100", placed)
                                        mgr.progress("miner_100", broken)
                                        mgr.progress("explorer_100", walked)
                                        if (obj.optBoolean("night", false)) mgr.unlock("night_survivor")
                                        if (obj.optInt("depth", 128) <= 8) mgr.unlock("deep_diver")
                                        if (obj.optBoolean("silver", false)) mgr.unlock("silver_tongue")
                                        if (obj.optBoolean("steel", false)) mgr.unlock("steelworker")
                                        if (obj.optBoolean("adamant", false)) mgr.unlock("alchemist")
                                        if (obj.optBoolean("blessing", false)) mgr.unlock("blessed")
                                        if (obj.optBoolean("fullArmor", false)) mgr.unlock("fully_armed")
                                        if (obj.optBoolean("nether", false)) mgr.unlock("nether_bound")
                                        if (obj.optBoolean("end", false)) mgr.unlock("the_end")
                                        if (obj.optBoolean("dragon", false)) mgr.unlock("dragonslayer")
                                        if (obj.optBoolean("wither", false)) mgr.unlock("withering")
                                        if (obj.optInt("beacon", 0) >= 4) mgr.unlock("beacon_master")
                                        if (obj.optBoolean("elytra", false)) mgr.unlock("sky_bound")
                                        if (obj.optBoolean("maxHearts", false)) mgr.unlock("heart_of_gold")
                                        if (obj.optInt("attuned", 0) > 0) mgr.unlock("attuned")
                                        if (obj.optInt("attuned", 0) >= 3) mgr.unlock("pantheon")
                                        if (obj.optBoolean("traded", false)) mgr.unlock("first_trade")
                                        if (obj.optBoolean("trader", false)) mgr.unlock("master_trader")
                                        if (obj.optBoolean("sheared", false)) mgr.unlock("first_shear")
                                        if (obj.optBoolean("fished", false)) mgr.unlock("first_catch")
                                        if (obj.optBoolean("brushed", false)) mgr.unlock("first_dig")
                                        if (obj.optBoolean("harvested", false)) mgr.unlock("first_harvest")
                                        if (obj.optBoolean("rested", false)) mgr.unlock("first_rest")
                                        mgr.progress("recipes_50", obj.optInt("recipes", 0))
                                    }
                                } catch (e: JSONException) {
                                    Log.debug(TAG, "Malformed stats JSON", e)
                                }
                            }
                        }
                        delay(150)
                    }
                }

                // Host only: poll for join requests to this world while playing, so the host can let a
                // friend in without quitting to the menu.
                val scope = rememberCoroutineScope()
                var joinRequests by remember { mutableStateOf<List<VoxelsSync.JoinRequest>>(emptyList()) }
                LaunchedEffect(online, netRole) {
                    if (!online || netRole != 1) return@LaunchedEffect
                    while (isActive) {
                        joinRequests = JoinRequests.refresh(this@MainActivity, acceptInvites = false)
                            .filter { it.worldId == sharedWorldId }
                        delay(JoinRequests.POLL_MS)
                    }
                }

                // --- Online multiplayer pump (network/MultiplayerPump.kt): bridges the Rust net
                // queues to the encrypted relay and reports connection state + who is here. ---
                LaunchedEffect(online) {
                    if (!online || !VoxelsNative.isAvailable) return@LaunchedEffect
                    MultiplayerPump.run(
                        context = this@MainActivity,
                        params = MultiplayerPump.Params(sharedWorldId, worldKeyB64, ownerDevice, netRole, worldName),
                        onStatus = { netStatus = it },
                        onPeers = { peersJson = it },
                        onPending = { unsentCount = it },
                    )
                }

                // "Paused" is real: the engine stops simulating and every held control is released,
                // so closing the menu never resumes a walk or a turn that was in progress.
                // The settings sheet also holds the world still while it's open.
                LaunchedEffect(paused, settingsOpen) {
                    VoxelsNative.runSafely("nativeSetPaused") {
                        VoxelsNative.nativeSetPaused(paused || settingsOpen)
                        if (paused) {
                            VoxelsNative.onMoveInput(0f, 0f)
                            VoxelsNative.onLookInput(0f, 0f)
                            VoxelsNative.setJump(false)
                            VoxelsNative.setFlyDown(false)
                        }
                    }
                }

                // Back pops the top-most overlay, or opens the pause menu; it never quits the
                // world. The pause menu is not a destination (it is this screen's own state),
                // so with no overlay up Back still toggles it: open -> resume, closed -> pause.
                // An overlay up while paused (e.g. after onStop) still closes first, as before.
                BackHandler {
                    when (val top = backStack.backStack.lastOrNull()) {
                        is Route.Chest -> closeChest()
                        is Route.Game, null -> if (paused) paused = false else paused = true
                        else -> closeOverlay(top)
                    }
                }

                // The Hub only ever sees the app-level tier: its contract is (gameId, achievementId)
                // with no room for a world.
                GameHubComposeHook("voxels", achievements?.app)

                Box(Modifier.fillMaxSize()) {
                    if (VoxelsNative.isAvailable) {
                        AndroidView(factory = { ctx ->
                            // No opaque background: a SurfaceView shows its Vulkan layer through a
                            // transparent hole in the window. Painting the view black covered that hole.
                            VoxelSurfaceView(ctx)
                        }, modifier = Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize().background(Color(0xFF0E1A0F)).padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.rust_lib_missing_vulkan_unavailable), color = Color.White)
                        }
                    }

                    // Fullscreen world interaction: a drag that starts on the right half looks around
                    // (swipe by default, or the floating stick); tap places a block, hold mines/attacks
                    // (repeating) — on either half of the screen, with any finger, even while looking.
                    if (VoxelsNative.isAvailable) {
                        FloatingLookJoystick(
                            modifier = Modifier.fillMaxSize().onSizeChanged { worldSize = it },
                            onLookRate = { ry, rp ->
                                if (!paused) VoxelsNative.runSafelyQuiet("onLookInput") {
                                    VoxelsNative.onLookInput(ry, if (settings.invertY) -rp else rp)
                                }
                            },
                            // Swipe-look: the camera follows the finger; a swipe across the whole
                            // view width turns 180 degrees (before the sensitivity setting).
                            swipeLook = !settings.stickLook,
                            onLookDelta = { dx, dy ->
                                val w = worldSize.width.coerceAtLeast(1).toFloat()
                                val k = PI.toFloat() / w
                                if (!paused) VoxelsNative.runSafelyQuiet("onLookDelta") {
                                    VoxelsNative.onLookDelta(-dx * k, (if (settings.invertY) -dy else dy) * k)
                                }
                            },
                            // Taps are queued for the engine's next frame (never blocking on its lock);
                            // results come back through the drain loop below.
                            onPlace = { off -> if (!paused) VoxelsNative.runSafely("queueActionPlace") { VoxelsNative.queueAction(ACTION_PLACE, off.x, off.y) } },
                            onBreak = { off -> if (!paused) VoxelsNative.runSafely("queueActionBreak") { VoxelsNative.queueAction(ACTION_ACT, off.x, off.y) } }
                        )
                    }

                    // HUD layer, scaled by the HUD-size setting (a density override scales every dp in it)
                    // and kept inside the safe area, so display cutouts, rounded corners and transient
                    // system bars never cover the stick, buttons, hotbar or readouts. The hard-coded
                    // offsets below are now relative to that safe area.
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(baseDensity.density * settings.hudScale, baseDensity.fontScale)
                    ) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        // Edge swipes over the stick (and over the right-hand look strip below) belong to
                        // the game, not to the system Back gesture.
                        Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 96.dp).systemGestureExclusion()) {
                            Joystick(modifier = Modifier, isLook = false,
                                onMove = { x, y -> if (!paused) VoxelsNative.runSafelyQuiet("onMoveInput") { VoxelsNative.onMoveInput(x, y) } },
                                onLookDelta = { _, _ -> })
                        }

                        // Android honours at most 200 dp of exclusion per edge; spend it where look swipes
                        // start. This Box has no pointer input, so touches still reach the look layer.
                        Box(Modifier.align(Alignment.CenterEnd).width(40.dp).height(200.dp).systemGestureExclusion())

                        // Right-hand action cluster: Fly (creative) over Use, beside two stacked buttons
                        // (walking: Jump / Sneak, flying: Up / Down). It sits above the
                        // hotbar (8 dp slot padding + 52 dp slots + 12 dp offset) so Sneak no longer
                        // covers the last hotbar slots.
                        Row(
                            Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 88.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                // Creative only: flight has its own toggle (it used to hide behind a double-tap on Jump,
                                // which also fired by accident when jumping repeatedly).
                                if (creative) {
                                    HoldButton(
                                        label = stringResource(if (flying) R.string.land else R.string.fly),
                                        onPress = {
                                            VoxelsNative.runSafely("toggleFly") { VoxelsNative.toggleFly() }
                                            flying = !flying
                                            if (flying) {
                                                sneaking = false
                                                VoxelsNative.runSafely("setSneak") { VoxelsNative.setSneak(false) }
                                            }
                                        },
                                    )
                                }
                                // Use/attack whatever is under the crosshair, repeating while held.
                                UseButton(label = stringResource(R.string.use)) {
                                    if (!paused && worldSize.width > 0) VoxelsNative.runSafely("queueActionUse") {
                                        VoxelsNative.queueAction(ACTION_ACT, worldSize.width / 2f, worldSize.height / 2f)
                                    }
                                }
                            }
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                HoldButton(
                                    label = stringResource(if (flying) R.string.up else R.string.jump),
                                    dimmed = !flying && sneaking,
                                    onPress = { VoxelsNative.runSafelyQuiet("setJump") { VoxelsNative.setJump(true) } },
                                    onRelease = { VoxelsNative.runSafelyQuiet("setJump") { VoxelsNative.setJump(false) } },
                                )
                                if (flying) {
                                    HoldButton(
                                        label = stringResource(R.string.down),
                                        onPress = { VoxelsNative.runSafelyQuiet("setFlyDown") { VoxelsNative.setFlyDown(true) } },
                                        onRelease = { VoxelsNative.runSafelyQuiet("setFlyDown") { VoxelsNative.setFlyDown(false) } }
                                    )
                                } else {
                                    HoldButton(
                                        label = stringResource(if (sneaking) R.string.sneaking else R.string.sneak),
                                        dimmed = sneaking,
                                        onPress = {
                                            sneaking = !sneaking
                                            VoxelsNative.runSafelyQuiet("setSneak") { VoxelsNative.setSneak(sneaking) }
                                        }
                                    )
                                }
                            }
                        }

                        // Above the hotbar, centred between the stick and the action buttons: the glide
                        // chip, then effects, then hearts, stacked so they can't overlap each other or
                        // the stick (effect chips used to grow up into it from the bottom-left corner).
                        Column(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp).widthIn(max = 260.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            GlideIndicator(healthJson)
                            HealthOverlay(healthJson)
                        }

                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
                            Hotbar(inventoryJson = inventoryJson,
                                onSelect = { slot -> VoxelsNative.runSafely("selectSlot") { VoxelsNative.selectSlot(slot) } },
                                onOpenInventory = { openOverlay(Route.Inventory(startTab = 0)) })
                        }

                        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = 36.dp, start = 12.dp, end = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    // Dark disc + white glyph so the buttons read over bright snow or sky too.
                                    val hudButton = Modifier.background(Color.Black.copy(alpha = 0.38f), CircleShape)
                                    val pauseDesc = stringResource(R.string.cd_pause_menu)
                                    val settingsDesc = stringResource(R.string.settings)
                                    IconButton(
                                        onClick = { paused = true },
                                        modifier = hudButton.semantics { contentDescription = pauseDesc },
                                    ) { IconMenu(tint = Color.White) }
                                    IconButton(
                                        onClick = { openOverlay(Route.Settings) },
                                        modifier = hudButton.semantics { contentDescription = settingsDesc },
                                    ) { IconSettings(tint = Color.White) }
                                }
                                // Debug readout under the buttons (left), clear of the online chips (right).
                                if (settings.showDebug) { DebugOverlay(debugJson = debugJson, modifier = Modifier.widthIn(max = 280.dp)) }
                            }
                        }

                        // Boss bar and achievement toast share one top-centre column so they stack
                        // instead of drawing over each other.
                        Column(
                            Modifier.align(Alignment.TopCenter).padding(top = 70.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BossBar(healthJson)
                            newAchievement?.let { ach ->
                                AchievementNotification(ach) { achievements?.dismissNotification() }
                            }
                        }

                            // Online HUD: players here, host presence, connection state, join/leave notices,
                        // and for the host, anyone asking to join right now.
                        if (online) {
                            Column(
                                Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 12.dp),
                                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OnlineHud(status = netStatus, peersJson = peersJson, ownerDevice = ownerDevice, isHost = netRole == 1, unsentCount = unsentCount)
                                joinRequests.firstOrNull()?.let { req ->
                                    JoinRequestChip(
                                        player = req.name.ifBlank { req.requesterId.take(8) },
                                        onApprove = {
                                            joinRequests = joinRequests - req
                                            scope.launch { JoinRequests.approve(this@MainActivity, req) }
                                        },
                                        onDeny = {
                                            joinRequests = joinRequests - req
                                            JoinRequests.deny(this@MainActivity, req)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    }

                    // Overlays in stack order over the surface: the last entry draws on top,
                    // as the stacked `if (xOpen)` blocks did. Settings has no engine gate.
                    for (route in backStack.backStack.drop(1)) {
                        when (route) {
                            is Route.Inventory -> if (VoxelsNative.isAvailable) {
                                InventoryOverlay(
                                    inventoryJson = inventoryJson, recipesJson = recipesJson,
                                    blessingsJson = blessingsJson, blessingCatalogJson = blessingCatalogJson,
                                    onClose = { closeOverlay(route) }, startTab = route.startTab, creative = creative,
                                    worldAchievements = achievements?.world,
                                )
                            }
                            is Route.Trade -> if (VoxelsNative.isAvailable) {
                                TradeOverlay(tradesJson = tradesJson, onClose = { closeOverlay(route) })
                            }
                            is Route.Furnace -> if (VoxelsNative.isAvailable) {
                                FurnaceOverlay(
                                    smeltingJson = smeltingJson, smeltJson = smeltJson,
                                    isBlast = route.isBlast, onClose = { closeOverlay(route) }
                                )
                            }
                            is Route.Chest -> if (VoxelsNative.isAvailable) {
                                ChestOverlay(containerJson = containerJson, inventoryJson = inventoryJson,
                                    onClose = { closeChest() })
                            }
                            is Route.Stonecutter -> if (VoxelsNative.isAvailable) {
                                StonecutterOverlay(cutsJson = cutsJson, inventoryJson = inventoryJson,
                                    onClose = { closeOverlay(route) })
                            }
                            is Route.Settings -> SettingsSheet(
                                settings = settings, onChange = { settings = it.sanitized() },
                                onClose = { closeOverlay(route) })
                            else -> Unit
                        }
                    }

                    if (loadPhase != LoadPhase.READY && VoxelsNative.isAvailable) {
                        LoadingOverlay(phase = loadPhase, progress = loadProgress)
                    }

                    if (paused) {
                        Box(
                            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                                .pointerInput(Unit) { detectTapGestures { } } // swallow taps behind the menu
                                .windowInsetsPadding(WindowInsets.safeDrawing),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text(stringResource(R.string.paused), style = MaterialTheme.typography.headlineMedium, color = Color.White)
                                Button(onClick = { paused = false }, modifier = Modifier.width(240.dp)) {
                                    Text(stringResource(R.string.resume), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(onClick = {
                                    // onDestroy() saves the world and tears down the engine; finishing
                                    // returns to MenuActivity (still on the back stack).
                                    activity?.finish()
                                }, modifier = Modifier.width(240.dp)) {
                                    Text(stringResource(R.string.save_quit_to_menu), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Immersive sticky: the game owns the whole screen; a swipe from an edge peeks the bars briefly.
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Dialogs, the shade and app switching bring the bars back; hide them again on return.
        if (hasFocus) hideSystemBars()
    }

    // Music and SFX follow the screen: start/resume when visible, pause on Home,
    // the lock screen or another app (calls are handled by audio focus inside MusicFx).
    override fun onStart() {
        super.onStart()
        MusicFx.onForeground(this)
        SoundFx.onForeground()
    }

    // A backgrounded game can be killed at any moment without onDestroy, so persist on every stop.
    @Suppress("TooGenericExceptionCaught")
    override fun onStop() {
        paused = true
        MusicFx.onBackground()
        SoundFx.onBackground()
        if (VoxelsNative.isAvailable) {
            try {
                VoxelsNative.nativeSave()
            } catch (e: RuntimeException) {
                Log.error(TAG, "nativeSave failed in onStop", e)
                AppMessages.show(getString(R.string.world_save_failed))
            }
        }
        super.onStop()
    }

    override fun onDestroy() {
        MusicFx.stop()
        SoundFx.release()
        VoxelsSync.stopLive()
        VoxelsNative.runSafely("nativeSetRole") { VoxelsNative.nativeSetRole(0) }
        VoxelsNative.runSafely("nativeOnDestroy") { VoxelsNative.nativeOnDestroy() }
        super.onDestroy()
    }

    private companion object {
        const val TAG = "VoxelsMain"
        const val STATE_PAUSED = "voxels_paused"
    }
}
