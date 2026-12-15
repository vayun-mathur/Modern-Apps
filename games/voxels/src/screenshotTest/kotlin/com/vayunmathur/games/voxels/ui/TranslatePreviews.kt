package com.vayunmathur.games.voxels.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Devices.PHONE
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.games.voxels.R
import com.vayunmathur.games.voxels.data.GameSettings
import com.vayunmathur.games.voxels.data.WorldInfo
import com.vayunmathur.games.voxels.data.WorldMeta
import com.vayunmathur.games.voxels.data.WorldMode
import com.vayunmathur.games.voxels.domain.NetFailure
import com.vayunmathur.games.voxels.domain.NetStatus
import com.vayunmathur.games.voxels.network.VoxelsRoles
import com.vayunmathur.games.voxels.network.VoxelsSync
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconMenu
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.PreviewStringCapture
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

private val HOSTED_WORLD = WorldInfo(
    id = "w_hosted",
    dir = "/tmp/w_hosted",
    meta = WorldMeta(
        name = "Sky Citadel",
        seed = 101,
        created = 1_700_000_000_000L,
        lastPlayed = 1_795_617_660_000L,
        online = true,
        worldId = "world-101",
        ownerDeviceId = "dev-alpha-1234",
        role = VoxelsRoles.OWNER,
    ),
)

private val SHARED_WORLD = WorldInfo(
    id = "w_shared",
    dir = "/tmp/w_shared",
    meta = WorldMeta(
        name = "River Outpost",
        seed = 202,
        created = 1_700_000_000_000L,
        lastPlayed = 1_795_617_660_000L,
        online = true,
        worldId = "world-202",
        ownerDeviceId = "dev-beta-5678",
        role = VoxelsRoles.EDITOR,
    ),
)

private const val SMELT_RECIPES_FIXTURE =
    """[{"in":1,"inN":1,"out":3,"outN":1,"secs":1.0},{"in":4,"inN":1,"out":6,"outN":1,"secs":1.0,"blast":true}]"""

class TranslatePreviews {

    @PreviewTest
    @Preview(name = "90-menu-empty-offline", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90MenuEmptyOffline() {
        DynamicTheme(darkTheme = true) {
            MenuScreen(
                worlds = emptyList(),
                onlineWorlds = listOf(HOSTED_WORLD, SHARED_WORLD),
                deviceId = "dev-alpha-1234",
                isOnline = false,
                onPlay = {},
                onDelete = {},
                onCreate = {},
                onHostOnline = {},
                onRefresh = {},
                onCopyDeviceId = {},
                onShare = {},
                requests = listOf(
                    VoxelsSync.JoinRequest(
                        worldId = "world-101",
                        requesterId = "dev-guest-9f8e",
                        name = "Alex",
                    ),
                ),
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-delete-world-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DeleteWorldDialog() {
        DynamicTheme(darkTheme = true) {
            ConfirmDialog(
                title = stringResource(R.string.delete_world_title, HOSTED_WORLD.meta.name),
                message = stringResource(R.string.delete_world_message),
                confirmLabel = stringResource(R.string.delete),
                dismissLabel = stringResource(R.string.cancel),
                destructive = true,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-share-online-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92ShareOnlineDialog() {
        DynamicTheme(darkTheme = true) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ShareOnlineDialogContent(
                    world = HOSTED_WORLD,
                    onDismiss = {},
                    onSend = {},
                )
            }
        }
    }

    @PreviewTest
    @Preview(name = "93-create-world-survival", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93CreateWorldSurvival() {
        DynamicTheme(darkTheme = true) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    WorldCreatorScreen(
                        onBack = {},
                        onCreate = { _, _, _ -> },
                        initialMode = WorldMode.SURVIVAL,
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        stringResource(R.string.leave_blank_for_random),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "94-inventory-outfit-blessings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94InventoryOutfitBlessings() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(Modifier.fillMaxSize().background(Color(0xFF0E1A0F))) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        InventoryOverlay(
                            inventoryJson = """{"selected":0,"slots":[],"armor":[]}""",
                            recipesJson = "[]",
                            blessingsJson = "{}",
                            blessingCatalogJson = "[]",
                            onClose = {},
                            startTab = 1,
                            creative = false,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        InventoryOverlay(
                            inventoryJson = "{}",
                            recipesJson = "[]",
                            blessingsJson = """{"slots":[{"id":0}]}""",
                            blessingCatalogJson = "[]",
                            onClose = {},
                            startTab = 3,
                            creative = false,
                        )
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "95-inventory-crafting-awards", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95InventoryCraftingAwards() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF0E1A0F))
                        .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.weight(0.55f).fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp)).background(Color(0xF01A1E1A)).padding(12.dp),
                    ) {
                        CraftingTable(
                            recipesJson = """[{"in":10,"inN":2,"out":1055,"outN":4,"cat":"block","known":false,"requires":10}]""",
                        )
                    }
                    Box(Modifier.weight(0.20f).fillMaxWidth()) {
                        InventoryOverlay(
                            inventoryJson = "{}",
                            recipesJson = "[]",
                            blessingsJson = "{}",
                            blessingCatalogJson = "[]",
                            onClose = {},
                            startTab = 4,
                            creative = false,
                            worldAchievements = null,
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Color(0xF01A1E1A)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            pluralStringResource(R.plurals.achievements_earned, 3, 3, 12),
                            color = Color.White.copy(0.85f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val chips = listOf(
                                R.string.recipe_cat_blocks,
                                R.string.recipe_cat_tools,
                                R.string.recipe_cat_armor,
                                R.string.recipe_cat_materials,
                                R.string.recipe_cat_food,
                                R.string.recipes_show_locked,
                                R.string.armor_helmet,
                                R.string.armor_chestplate,
                                R.string.armor_leggings,
                                R.string.armor_boots,
                            )
                            chips.forEach { res ->
                                Box(
                                    Modifier.clip(RoundedCornerShape(6.dp))
                                        .background(Color.White.copy(0.10f))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(stringResource(res), color = Color.White, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "96-furnace-blast-busy", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96FurnaceBlastAndBusy() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(Modifier.fillMaxSize().background(Color(0xFF0E1A0F))) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        FurnaceOverlay(
                            smeltingJson = SMELT_RECIPES_FIXTURE,
                            smeltJson = """{"active":false,"recipe":0,"progress":0.0,"fuel":0.0}""",
                            isBlast = true,
                            onClose = {},
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        FurnaceOverlay(
                            smeltingJson = SMELT_RECIPES_FIXTURE,
                            smeltJson = """{"active":true,"recipe":1,"progress":0.4,"fuel":0.6}""",
                            isBlast = false,
                            onClose = {},
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "97-stonecutter-empty-trade", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97StonecutterEmptyAndTrade() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(Modifier.fillMaxSize().background(Color(0xFF0E1A0F))) {
                    Box(Modifier.weight(0.42f).fillMaxWidth()) {
                        StonecutterOverlay(
                            cutsJson = """[{"in":1,"out":102,"outN":2}]""",
                            inventoryJson = "{}",
                            onClose = {},
                        )
                    }
                    Box(Modifier.weight(0.58f).fillMaxWidth()) {
                        TradeOverlay(
                            tradesJson = """{"prof":"","level":1,"maxLevel":3,"done":1,"nextAt":4,"trades":[{"cost":1026,"costN":2,"give":1027,"giveN":1,"level":1}]}""",
                            onClose = {},
                        )
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "98-hud-controls-loading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview98HudControlsAndLoading() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF0E1A0F))
                        .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val pauseDesc = stringResource(R.string.cd_pause_menu)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = {},
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.38f), CircleShape)
                                .semantics { contentDescription = pauseDesc },
                        ) { IconMenu(tint = Color.White) }
                        Text(stringResource(R.string.rust_lib_missing_vulkan_unavailable), color = Color.White, fontSize = 12.sp)
                    }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.6f)).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(stringResource(R.string.paused), style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {}) { Text(stringResource(R.string.resume)) }
                            Button(onClick = {}) { Text(stringResource(R.string.save_quit_to_menu), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HoldButton(label = stringResource(R.string.fly))
                        HoldButton(label = stringResource(R.string.land))
                        UseButton(label = stringResource(R.string.use), onUse = {})
                        HoldButton(label = stringResource(R.string.jump))
                        HoldButton(label = stringResource(R.string.up))
                        HoldButton(label = stringResource(R.string.down))
                        HoldButton(label = stringResource(R.string.sneak))
                        HoldButton(label = stringResource(R.string.sneaking), dimmed = true)
                    }
                    Hotbar(
                        inventoryJson = """{"selected":1,"slots":[{"id":0,"count":0},{"id":1059,"count":40},{"id":1,"count":16}]}""",
                        onSelect = {},
                        onOpenInventory = {},
                    )
                    Box(Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(10.dp))) {
                        LoadingOverlay(phase = LoadPhase.GENERATING, progress = 0f)
                    }
                    Box(Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(10.dp))) {
                        LoadingOverlay(phase = LoadPhase.MESHING, progress = 0.6f)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "99-boss-health-effects", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99BossHealthAndEffects() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF0E1A0F))
                        .windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BossBar("""{"boss":0.8,"bossName":"Ender Dragon"}""")
                    BossBar("""{"boss":0.5,"bossName":"The Wither"}""")
                    BossBar("""{"boss":0.3,"bossName":"Ancient Guardian"}""")
                    GlideIndicator("""{"elytra":true,"gliding":true}""")
                    GlideIndicator("""{"elytra":true,"gliding":false}""")
                    HealthOverlay(
                        """{"hp":15,"max":20,"absorb":4,"estus":3,"effects":[{"k":"regen","amp":0,"t":18},{"k":"speed","amp":1,"t":45}]}""",
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val effects = listOf(
                            R.string.effect_regen to Color(0xFFE573B5),
                            R.string.effect_poison to Color(0xFF6DA33A),
                            R.string.effect_resist to Color(0xFF9E9E9E),
                            R.string.effect_strength to Color(0xFF932423),
                            R.string.effect_speed to Color(0xFF7CAFC6),
                            R.string.effect_haste to Color(0xFFD9C043),
                            R.string.effect_absorb to Color(0xFFF2C15A),
                            R.string.effect_fireres to Color(0xFFE0913A),
                            R.string.effect_night to Color(0xFF3B3BA0),
                            R.string.effect_jump to Color(0xFF34A02C),
                            R.string.effect_slow to Color(0xFF5A6472),
                        )
                        effects.forEach { (res, bg) ->
                            Box(
                                Modifier.clip(RoundedCornerShape(4.dp))
                                    .background(bg.copy(alpha = 0.85f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(stringResource(res), style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99a-online-hud-requests", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99aOnlineHudAndRequests() {
        PreviewStringCapture {
            VoxelsTheme {
                Column(
                    Modifier.fillMaxSize().background(Color(0xFF0E1A0F))
                        .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OnlineHud(
                                status = NetStatus.Connecting,
                                peersJson = "[]",
                                ownerDevice = "dev-host-1111",
                                isHost = true,
                            )
                            OnlineHud(
                                status = NetStatus.Reconnecting,
                                peersJson = """[{"device":"dev-host-1111"}]""",
                                ownerDevice = "dev-host-1111",
                                isHost = false,
                                unsentCount = 3,
                            )
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OnlineHud(
                                status = NetStatus.Connected,
                                peersJson = """[{"device":"dev-host-1111"}]""",
                                ownerDevice = "dev-host-1111",
                                isHost = false,
                            )
                            OnlineHud(
                                status = NetStatus.Connected,
                                peersJson = "[]",
                                ownerDevice = "dev-host-1111",
                                isHost = false,
                            )
                        }
                    }
                    OnlineHud(
                        status = NetStatus.Failed(NetFailure.SERVER_UNREACHABLE),
                        peersJson = "[]",
                        ownerDevice = "dev-host-1111",
                        isHost = false,
                    )
                    OnlineHud(
                        status = NetStatus.Failed(NetFailure.BAD_INVITE),
                        peersJson = "[]",
                        ownerDevice = "dev-host-1111",
                        isHost = false,
                    )
                    OnlineHud(
                        status = NetStatus.Failed(NetFailure.HOST_UNVERIFIED),
                        peersJson = "[]",
                        ownerDevice = "dev-host-1111",
                        isHost = false,
                    )
                    val playerLabel = stringResource(R.string.player_name, "a1b2")
                    JoinRequestChip(player = "Alex", onApprove = {}, onDeny = {})
                    listOf(
                        playerLabel,
                        stringResource(R.string.player_joined, "Alex"),
                        stringResource(R.string.player_left, "Alex"),
                    ).forEach { msg ->
                        Text(
                            msg,
                            color = Color.White,
                            modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99b-status-snackbars", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99bStatusSnackbars() {
        DynamicTheme(darkTheme = true) {
            Column(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val messages = listOf(
                    R.string.invite_sent,
                    R.string.invite_failed,
                    R.string.requesting_access,
                    R.string.join_request_sent,
                    R.string.world_create_failed,
                    R.string.world_delete_failed,
                    R.string.world_save_failed,
                    R.string.world_load_failed,
                    R.string.launch_game_failed,
                )
                messages.forEach { res ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(4.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        tonalElevation = 6.dp,
                    ) {
                        Text(
                            stringResource(res),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }

    @PreviewTest
    @Preview(name = "99c-settings-portrait", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99cSettingsPortrait() {
        PreviewStringCapture {
            VoxelsTheme {
                SettingsSheet(settings = GameSettings(), onChange = {}, onClose = {})
            }
        }
    }

    @PreviewTest
    @Preview(name = "99d-catalog-natural", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99dCatalogNatural() {
        CatalogSheet(titleRes = R.string.catalog_natural, ids = catalogNatural.take(36))
    }

    @PreviewTest
    @Preview(name = "99e-catalog-ores-ocean", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99eCatalogOresOcean() {
        CatalogSheet(
            titleRes = R.string.catalog_ores,
            secondTitleRes = R.string.catalog_ocean,
            ids = catalogNatural.drop(36) + listOf(12, 83) + catalogOres + catalogOcean,
        )
    }

    @PreviewTest
    @Preview(name = "99f-catalog-items-1", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99fCatalogItems1() {
        CatalogSheet(titleRes = R.string.catalog_items, ids = catalogItems.take(36))
    }

    @PreviewTest
    @Preview(name = "99g-catalog-items-2-music", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99gCatalogItems2Music() {
        CatalogSheet(
            titleRes = R.string.catalog_items,
            secondTitleRes = R.string.catalog_music,
            ids = catalogItems.drop(36) + catalogMusic,
        )
    }

    @PreviewTest
    @Preview(name = "99h-catalog-blessings", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99hCatalogBlessings() {
        CatalogSheet(titleRes = R.string.blessings, ids = catalogBlessings)
    }

    @PreviewTest
    @Preview(name = "99i-catalog-gear", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99iCatalogGear() {
        CatalogSheet(titleRes = R.string.catalog_gear, ids = catalogGear)
    }

    @PreviewTest
    @Preview(name = "99j-catalog-building-1", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99jCatalogBuilding1() {
        CatalogSheet(titleRes = R.string.catalog_build, ids = catalogBuilding.take(36))
    }

    @PreviewTest
    @Preview(name = "99k-catalog-building-2", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview99kCatalogBuilding2() {
        CatalogSheet(titleRes = R.string.catalog_build, ids = catalogBuilding.drop(36))
    }
}

@Composable
private fun CatalogSheet(titleRes: Int, ids: List<Int>, secondTitleRes: Int? = null) {
    PreviewStringCapture {
        VoxelsTheme {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF0E1A0F))
                    .windowInsetsPadding(WindowInsets.safeDrawing).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF3A6B3A))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(stringResource(titleRes), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (secondTitleRes != null) {
                        Box(
                            Modifier.clip(RoundedCornerShape(6.dp)).background(Color.White.copy(0.12f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(stringResource(secondTitleRes), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                ids.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { id ->
                            val icon = rememberBlockIcon(id)
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(6.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (icon != null) {
                                    Image(
                                        bitmap = icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        filterQuality = FilterQuality.None,
                                    )
                                } else {
                                    Box(Modifier.width(18.dp).height(18.dp))
                                }
                                Text(
                                    blockName(id) ?: "",
                                    color = Color.White.copy(0.95f),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (pair.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
