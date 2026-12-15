@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
// Game menu bootstrap: UI wiring lives here rather than ui/ for legacy reasons;
// same rationale as MainActivity's file-level suppressions above.
@file:Suppress("MagicNumber", "MaxLineLength", "LongMethod", "CyclomaticComplexMethod", "TooGenericExceptionCaught")

package com.vayunmathur.games.voxels.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.games.voxels.MainActivity
import com.vayunmathur.games.voxels.R
import com.vayunmathur.games.voxels.Route
import com.vayunmathur.games.voxels.data.WorldInfo
import com.vayunmathur.games.voxels.data.WorldManager
import com.vayunmathur.games.voxels.domain.playerSuffix
import com.vayunmathur.games.voxels.network.JoinRequests
import com.vayunmathur.games.voxels.network.VoxelsRoles
import com.vayunmathur.games.voxels.network.VoxelsSync
import com.vayunmathur.games.voxels.ui.MenuScreen
import com.vayunmathur.games.voxels.ui.ShareOnlineDialog
import com.vayunmathur.games.voxels.ui.VoxelsLoadingScreen
import com.vayunmathur.games.voxels.ui.WorldCreatorScreen
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.installRageShakeOverlay
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.util.LoadingPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberIsOnline
import com.vayunmathur.library.util.rememberLoadingNavBackStack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlin.random.Random

// Launcher screen: lists saved worlds and hosts the world creator. Playing a world starts
// MainActivity (the game) with the world's save directory + seed passed as intent extras. Online
// worlds add the shared world id + AES key + role so the game can start VoxelsSync in host/client mode.
/** Launcher menu for Voxels: lists saved worlds and hosts world creation and join links. */
class MenuActivity : ComponentActivity() {
    // Bumped on each onResume so the world list reloads when returning from the game
    // (keeps last-played ordering fresh).
    private var resumeTick by mutableIntStateOf(0)
    // True while the menu is in the foreground; drives the inbox poll.
    private var menuResumed by mutableStateOf(false)

    /**
     * Pending `voxels://join/<worldId>?owner=<id>` link (worldId to ownerId), set on cold start and
     * via [onNewIntent] for warm starts, consumed by a Compose effect that sends the join request.
     */
    private val pendingJoinLink = mutableStateOf<Pair<String, String>?>(null)

    override fun onResume() {
        super.onResume()
        resumeTick++
        menuResumed = true
    }

    override fun onPause() {
        menuResumed = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTop: warm-start join links land here rather than a fresh onCreate.
        setIntent(intent)
        parseJoinLink(intent)?.let { pendingJoinLink.value = it }
    }

    /** Parses `voxels://join/<worldId>?owner=<ownerDeviceId>`; null for any other or malformed intent. */
    private fun parseJoinLink(intent: Intent?): Pair<String, String>? {
        val data = intent?.data ?: return null
        if (data.scheme != "voxels" || data.host != "join") return null
        val worldId = data.lastPathSegment?.takeIf { SAFE_JOIN_ID.matches(it) } ?: return null
        val ownerId = data.getQueryParameter("owner")?.takeIf { SAFE_JOIN_ID.matches(it) } ?: return null
        return worldId to ownerId
    }

    private fun loadWorldLists(): Pair<List<WorldInfo>, List<WorldInfo>> {
        val (shared, local) = WorldManager.listWorlds(this).partition { it.meta.online }
        return local to shared
    }

    private suspend fun <T> runIoSafe(op: String, fallback: T, isError: Boolean = true, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isError) Log.error(TAG, "$op failed", e) else Log.status(TAG, "$op failed", e)
                fallback
            }
        }

    private suspend fun runSafe(op: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "$op failed", e)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            NetworkClient.init(applicationContext, TrustBundle.FIRST_PARTY)
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Failed to initialize FIRST_PARTY trust bundle", e)
        }
        // Cold start: a tapped voxels://join link arrives as this activity's launch intent.
        // singleTop only routes warm starts to onNewIntent, so without this the link is
        // silently dropped and no join request is ever sent.
        parseJoinLink(intent)?.let { pendingJoinLink.value = it }
        enableEdgeToEdge()
        installRageShakeOverlay()
        setContent {
            // Standard app theme (Material You / system colors), matching the other apps — the menu
            // isn't part of the in-game world so it shouldn't use the green Voxels palette.
            DynamicTheme {
                val scope = rememberCoroutineScope()
                val online by rememberIsOnline()
                var worlds by remember { mutableStateOf<List<WorldInfo>>(emptyList()) }
                var onlineWorlds by remember { mutableStateOf<List<WorldInfo>>(emptyList()) }
                var hasLoadedWorlds by remember { mutableStateOf(false) }
                // Which menu screen is showing is a destination, not a flag: startup holds on
                // Route.Loading until saved worlds finish loading from disk, then resolves to
                // Route.Worlds; the creator is pushed over the world list, so Back pops back.
                // Playing a world still starts MainActivity by Intent.
                val backStack = rememberLoadingNavBackStack<Route>(
                    loading = Route.Loading,
                    ready = hasLoadedWorlds,
                    target = { Route.Worlds },
                )
                var deviceId by remember { mutableStateOf("") }
                var shareTargetId by rememberSaveable { mutableStateOf<String?>(null) }
                val shareTarget = onlineWorlds.firstOrNull { it.id == shareTargetId }
                var requests by remember { mutableStateOf<List<VoxelsSync.JoinRequest>>(emptyList()) }

                val ctx = this@MenuActivity
                fun reload() {
                    val (local, shared) = loadWorldLists()
                    worlds = local
                    onlineWorlds = shared
                }
                val hostOnlineWorld: () -> Unit = {
                    scope.launch {
                        val ok = runIoSafe("VoxelsSync.init (host)", false) { VoxelsSync.init(this@MenuActivity) }
                        if (!ok) { toast(getString(R.string.invite_failed)); return@launch }
                        deviceId = VoxelsSync.deviceId
                        val world = runIoSafe("createOnlineWorld", null) {
                            val worldId = VoxelsSync.newWorldId()
                            val keyB64 = Base64.encode(VoxelsSync.newWorldKey())
                            WorldManager.createOnlineWorld(
                                this@MenuActivity, getString(R.string.host_online_world),
                                Random.nextInt(), worldId, keyB64, deviceId, System.currentTimeMillis(),
                            )
                        }
                        if (world == null) { toast(getString(R.string.world_create_failed)); return@launch }
                        val (local, shared) = withContext(Dispatchers.IO) { loadWorldLists() }
                        worlds = local
                        onlineWorlds = shared
                        play(world)
                    }
                }

                // Pulls the inbox (from 0): folds invites into the shared-world list and surfaces
                // join requests for worlds this device owns (minus already-approved/denied ones).
                val refreshInbox: suspend () -> Unit = {
                    requests = JoinRequests.refresh(ctx, acceptInvites = true)
                    val (local, shared) = withContext(Dispatchers.IO) { loadWorldLists() }
                    worlds = local
                    onlineWorlds = shared
                }
                // Keep pulling while the menu is on screen, so new invites and join requests show up
                // without pressing Refresh.
                LaunchedEffect(menuResumed, online) {
                    while (menuResumed && online) {
                        delay(JoinRequests.POLL_MS)
                        runSafe("Periodic inbox poll") { refreshInbox() }
                    }
                }

                LaunchedEffect(resumeTick) {
                    try {
                        val (local, shared) = withContext(Dispatchers.IO) { loadWorldLists() }
                        worlds = local
                        onlineWorlds = shared
                    } finally {
                        hasLoadedWorlds = true
                    }
                }
                // Provision the sync identity in the background so the device id shows and invites
                // can be received even before hosting anything.
                LaunchedEffect(Unit) {
                    runIoSafe("Background VoxelsSync.init", false, isError = false) {
                        VoxelsSync.init(this@MenuActivity)
                    }
                    deviceId = VoxelsSync.deviceId
                    runSafe("Initial inbox refresh") { refreshInbox() }
                }
                // A tapped voxels://join link sends a sealed join request to the host.
                LaunchedEffect(pendingJoinLink.value) {
                    val link = pendingJoinLink.value ?: return@LaunchedEffect
                    pendingJoinLink.value = null
                    val (worldId, ownerId) = link
                    toast(getString(R.string.requesting_access))
                    val ok = runIoSafe("sendJoinRequest($worldId)", false) {
                        VoxelsSync.init(ctx)
                        val myName = getString(R.string.player_name, playerSuffix(VoxelsSync.deviceId))
                        VoxelsSync.sendJoinRequest(ownerId, worldId, VoxelsSync.deviceId, myName)
                    }
                    if (deviceId.isEmpty()) deviceId = VoxelsSync.deviceId
                    toast(getString(if (ok) R.string.join_request_sent else R.string.invite_failed))
                }

                Box(Modifier.fillMaxSize()) {
                    MainNavigation(backStack) {
                        entry<Route.Loading>(metadata = LoadingPage()) {
                            VoxelsLoadingScreen(
                                isOnline = online,
                                onCreate = { backStack.add(Route.CreateWorld) },
                                onHostOnline = hostOnlineWorld,
                            )
                        }
                        entry<Route.CreateWorld> {
                            WorldCreatorScreen(
                                onBack = { backStack.pop() },
                                onCreate = { name, seedText, mode ->
                                    try {
                                        val seed = WorldManager.resolveSeed(seedText)
                                        val world = WorldManager.createWorld(
                                            this@MenuActivity, name, seed, System.currentTimeMillis(), mode,
                                        )
                                        reload()
                                        backStack.pop()
                                        play(world)
                                    } catch (e: IOException) {
                                        Log.error(TAG, "Failed to create world", e)
                                        toast(getString(R.string.world_create_failed))
                                    }
                                }
                            )
                        }
                        entry<Route.Worlds> {
                            MenuScreen(
                                worlds = worlds,
                                onlineWorlds = onlineWorlds,
                                deviceId = deviceId,
                                isOnline = online,
                                onPlay = { play(it) },
                                onDelete = { world ->
                                    scope.launch {
                                        val deleted = runIoSafe("deleteWorld(${world.id})", false) {
                                            WorldManager.deleteWorld(this@MenuActivity, world.id)
                                            true
                                        }
                                        if (!deleted) toast(getString(R.string.world_delete_failed))
                                        val (local, shared) = withContext(Dispatchers.IO) { loadWorldLists() }
                                        worlds = local
                                        onlineWorlds = shared
                                    }
                                },
                                onCreate = { backStack.add(Route.CreateWorld) },
                                onHostOnline = hostOnlineWorld,
                                onRefresh = {
                                    scope.launch { runSafe("Manual inbox refresh") { refreshInbox() } }
                                },
                                onCopyDeviceId = { copyToClipboard(deviceId) },
                                onShare = { shareTargetId = it.id },
                                requests = requests,
                                onApprove = { req ->
                                    scope.launch {
                                        val ok = JoinRequests.approve(ctx, req)
                                        requests = requests.filterNot { it.worldId == req.worldId && it.requesterId == req.requesterId }
                                        toast(getString(if (ok) R.string.invite_sent else R.string.invite_failed))
                                    }
                                },
                                onDeny = { req ->
                                    scope.launch {
                                        withContext(Dispatchers.IO) { JoinRequests.deny(ctx, req) }
                                    }
                                    requests = requests.filterNot { it.worldId == req.worldId && it.requesterId == req.requesterId }
                                },
                            )
                        }
                    }

                    shareTarget?.let { world ->
                        ShareOnlineDialog(
                            world = world,
                            onDismiss = { shareTargetId = null },
                            onSend = { recipient ->
                                shareTargetId = null
                                scope.launch {
                                    val ok = runIoSafe("sendInvite(${world.meta.worldId})", false) {
                                        VoxelsSync.init(this@MenuActivity)
                                        val key = Base64.decode(world.meta.keyB64)
                                        val sent = VoxelsSync.sendInvite(
                                            recipient, world.meta.worldId, key,
                                            world.meta.name, world.meta.seed, VoxelsRoles.EDITOR,
                                            Base64.encode(VoxelsSync.publicBundle), deviceId,
                                        )
                                        // Publish the owner-signed roster so the host can gate edits.
                                        if (sent) {
                                            VoxelsSync.recordMembers(
                                                world.meta.worldId, key,
                                                listOf(
                                                    VoxelsSync.Member(deviceId, "", VoxelsRoles.OWNER),
                                                    VoxelsSync.Member(recipient, "", VoxelsRoles.EDITOR),
                                                ),
                                            )
                                        }
                                        sent
                                    }
                                    toast(getString(if (ok) R.string.invite_sent else R.string.invite_failed))
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    private fun toast(msg: String) = AppMessages.show(msg)

    private fun copyToClipboard(text: String) {
        if (text.isEmpty()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("device id", text))
    }

    private fun play(world: WorldInfo) {
        val now = System.currentTimeMillis()
        val appCtx = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            WorldManager.touch(appCtx, world.id, now)
        }
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            putExtra("world_dir", world.dir)
            putExtra("world_seed", world.meta.seed)
            putExtra("world_name", world.meta.name)
            putExtra("world_mode", world.meta.mode)
            if (world.meta.online) {
                putExtra("online", true)
                putExtra("world_id", world.meta.worldId)
                putExtra("world_key", world.meta.keyB64)
                putExtra("owner_device", world.meta.ownerDeviceId)
                // Owner hosts (authority = 1); everyone else joins as a client (2).
                putExtra("net_role", if (world.meta.role == VoxelsRoles.OWNER) 1 else 2)
            }
        }
        try {
            startActivity(launchIntent)
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "MainActivity not found when launching world ${world.id}", e)
            toast(getString(R.string.launch_game_failed))
        } catch (e: SecurityException) {
            Log.error(TAG, "Permission error when launching world ${world.id}", e)
            toast(getString(R.string.launch_game_failed))
        }
    }

    private companion object {
        const val TAG = "MenuActivity"
        val SAFE_JOIN_ID = Regex("^[A-Za-z0-9._:-]{1,128}$")
    }
}
