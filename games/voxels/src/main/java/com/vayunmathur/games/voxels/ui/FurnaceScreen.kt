package com.vayunmathur.games.voxels.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.games.voxels.R
import com.vayunmathur.games.voxels.util.VoxelsNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import kotlinx.serialization.SerializationException
import org.json.JSONException
import kotlin.math.roundToInt

private const val FURNACE_TAG = "FurnaceScreen"

/** One furnace recipe: inputs, output, smelt time, and whether it needs a blast furnace. */
data class SmeltRecipe(
    val inId: Int, val inN: Int, val in2Id: Int, val in2N: Int,
    val outId: Int, val outN: Int, val secs: Float, val blast: Boolean
)

/** Live furnace state: active recipe, progress, and remaining fuel. */
data class SmeltState(val active: Boolean, val recipe: Int, val progress: Float, val fuel: Float)

fun parseSmeltRecipes(json: String): List<SmeltRecipe> = try {
    val arr = org.json.JSONArray(json)
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        SmeltRecipe(
            o.getInt("in"), o.getInt("inN"), o.optInt("in2", 0), o.optInt("in2N", 0),
            o.getInt("out"), o.getInt("outN"), o.getDouble("secs").toFloat(), o.optBoolean("blast", false)
        )
    }
} catch (e: JSONException) {
    if (json.isNotBlank()) Log.debug(FURNACE_TAG, "Malformed smelt recipes JSON", e)
    emptyList()
}

fun parseSmeltState(json: String): SmeltState = try {
    val o = org.json.JSONObject(json)
    SmeltState(
        o.optBoolean("active", false), o.optInt("recipe", 0),
        o.optDouble("progress", 0.0).toFloat(), o.optDouble("fuel", 0.0).toFloat()
    )
} catch (e: JSONException) {
    if (json.isNotBlank() && json != "{}") Log.debug(FURNACE_TAG, "Malformed smelt state JSON", e)
    SmeltState(false, 0, 0f, 0f)
}

/**
 * Furnace screen. A Blast Furnace additionally unlocks the alloy recipes, which are hidden on a
 * plain furnace so the upgrade is visible rather than just implied.
 */
@Composable
fun FurnaceOverlay(smeltingJson: String, smeltJson: String, isBlast: Boolean, onClose: () -> Unit) {
    val all = remember(smeltingJson) { parseSmeltRecipes(smeltingJson) }
    // Keep the original indices: startSmelt() addresses recipes by their position in the table.
    val visible = remember(all, isBlast) { all.withIndex().filter { isBlast || !it.value.blast } }
    val state = remember(smeltJson) { parseSmeltState(smeltJson) }
    var savedSel by rememberSaveable(isBlast) { mutableIntStateOf(-1) }
    val sel = if (visible.any { it.index == savedSel }) savedSel else (visible.firstOrNull()?.index ?: 0)
    val recipe = all.getOrNull(sel)

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            Modifier.align(Alignment.Center)
                .widthIn(max = 760.dp)
                .heightIn(max = 560.dp)
                .fillMaxWidth(0.9f)
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(14.dp)).background(Color(0xF01A1E1A))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(if (isBlast) R.string.blast_furnace else R.string.furnace),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(0.10f))
                        .clickable(role = Role.Button) { onClose() }.padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(UiR.string.close), color = Color.White, fontSize = 14.sp) }
            }

            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(
                    Modifier.width(190.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    visible.forEach { (idx, rec) ->
                        val icon = rememberBlockIcon(rec.outId)
                        val isSelected = idx == sel
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) Color(0xFF6B4A2A) else Color.White.copy(alpha = 0.08f))
                                .semantics { selected = isSelected }
                                .clickable(role = Role.Button) { savedSel = idx }.padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(26.dp), filterQuality = FilterQuality.None)
                            Text(
                                blockName(rec.outId) ?: "",
                                color = Color.White.copy(0.95f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SmeltCell(recipe?.inId ?: 0, recipe?.inN ?: 0)
                            if (recipe != null && recipe.in2Id != 0) SmeltCell(recipe.in2Id, recipe.in2N)
                        }
                        Text("→", color = Color.White.copy(0.8f), fontSize = 24.sp)
                        SmeltCell(recipe?.outId ?: 0, recipe?.outN ?: 0)
                    }

                    val running = state.active && state.recipe == sel
                    // The engine refuses to switch a job mid-burn, so say so rather than offering a
                    // button that would do nothing.
                    val busyElsewhere = state.active && state.recipe != sel
                    MeterBar(stringResource(R.string.smelting_progress), if (running) state.progress else 0f, Color(0xFFE08A3C))
                    MeterBar(stringResource(R.string.fuel), if (state.active) state.fuel else 0f, Color(0xFF3C9AE0))
                    Text(
                        stringResource(if (busyElsewhere) R.string.furnace_busy else R.string.furnace_fuel_hint),
                        color = Color.White.copy(0.55f), fontSize = 11.sp
                    )

                    Box(
                        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    running -> Color(0xFF7A3A3A)
                                    busyElsewhere -> Color.White.copy(0.10f)
                                    else -> Color(0xFF3A6B3A)
                                }
                            )
                            .clickable(enabled = !busyElsewhere, role = Role.Button) {
                                VoxelsNative.runSafely(if (running) "stopSmelt" else "startSmelt") {
                                    if (running) VoxelsNative.stopSmelt() else VoxelsNative.startSmelt(sel, isBlast)
                                }
                            }
                            .padding(horizontal = 26.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(
                                when {
                                    running -> UiR.string.stop
                                    busyElsewhere -> R.string.busy
                                    else -> R.string.smelt
                                }
                            ),
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmeltCell(id: Int, count: Int) {
    val icon = if (id != 0) rememberBlockIcon(id) else null
    Box(
        Modifier.size(50.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.4f))
            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(34.dp), filterQuality = FilterQuality.None)
        if (count > 1) Box(Modifier.align(Alignment.BottomEnd).padding(1.dp)) { Text("$count", color = Color.White, fontSize = 11.sp) }
    }
}

@Composable
private fun MeterBar(label: String, frac: Float, color: Color) {
    val clamped = frac.coerceIn(0f, 1f)
    Column(
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label, ${(clamped * 100).roundToInt()}%"
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, color = Color.White.copy(0.6f), fontSize = 11.sp)
        Box(Modifier.width(190.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(0.55f))) {
            Box(Modifier.fillMaxWidth(clamped).fillMaxHeight().background(color))
        }
    }
}

/**
 * Chest screen: tap a chest slot to take the stack, tap an inventory slot to store it.
 */
@Composable
fun ChestOverlay(containerJson: String, inventoryJson: String, onClose: () -> Unit) {
    val chest = remember(containerJson) {
        try {
            val arr = org.json.JSONObject(containerJson).getJSONArray("slots")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                InvSlot(o.getInt("id"), o.getInt("count"))
            }
        } catch (e: JSONException) {
            if (containerJson.isNotBlank() && containerJson != "{}") {
                Log.debug(FURNACE_TAG, "Malformed chest container JSON", e)
            }
            emptyList()
        }
    }
    val inv = remember(inventoryJson) {
        try {
            voxelsJson
                .decodeFromString<InventoryState>(inventoryJson)
        } catch (e: SerializationException) {
            if (inventoryJson.isNotBlank() && inventoryJson != "{}") {
                Log.debug(FURNACE_TAG, "Malformed chest inventory JSON", e)
            }
            InventoryState()
        } catch (e: IllegalArgumentException) {
            Log.debug(FURNACE_TAG, "Invalid chest inventory JSON", e)
            InventoryState()
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(Unit) { detectTapGestures { onClose() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // ~490 dp of slots don't fit a ~400 dp landscape screen: the panel is capped to the screen
        // (minus a margin) and its slot grids scroll under a fixed title row.
        Column(
            Modifier.align(Alignment.Center)
                .padding(vertical = 8.dp)
                .widthIn(max = 640.dp)
                .heightIn(max = 620.dp)
                .fillMaxWidth(0.88f)
                .clip(RoundedCornerShape(14.dp)).background(Color(0xF01A1E1A))
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.chest),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(0.10f))
                        .clickable(role = Role.Button) { onClose() }.padding(horizontal = 18.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(stringResource(UiR.string.close), color = Color.White, fontSize = 14.sp) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false), contentAlignment = Alignment.TopCenter) {
            val slotSize = inventorySlotSize(maxWidth).coerceAtMost(46.dp)
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            Text(stringResource(R.string.chest_tap_hint), color = Color.White.copy(0.55f), fontSize = 11.sp)

            for (row in 0 until 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (col in 0 until 9) {
                        val i = row * 9 + col
                        TapSlot(chest.getOrNull(i) ?: InvSlot(0, 0), slotSize) {
                            VoxelsNative.runSafely("containerTake") { VoxelsNative.containerTake(i) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.inventory), color = Color.White.copy(0.6f), fontSize = 12.sp)
            for (row in 0 until 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (col in 0 until 9) {
                        val i = 9 + row * 9 + col
                        TapSlot(inv.slots.getOrNull(i) ?: InvSlot(0, 0), slotSize) {
                            VoxelsNative.runSafely("containerPut") { VoxelsNative.containerPut(i) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (col in 0 until 9) {
                    TapSlot(inv.slots.getOrNull(col) ?: InvSlot(0, 0), slotSize) {
                        VoxelsNative.runSafely("containerPut") { VoxelsNative.containerPut(col) }
                    }
                }
            }
            }
            }
        }
    }
}

@Composable
private fun TapSlot(slot: InvSlot, slotSize: Dp, onTap: () -> Unit) {
    val icon = rememberBlockIcon(slot.id)
    val label = if (slot.id != 0) blockName(slot.id) else null
    Box(
        Modifier.size(slotSize).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.45f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .semantics { if (label != null) contentDescription = label }
            .clickable(enabled = slot.id != 0, role = Role.Button) { onTap() },
        contentAlignment = Alignment.Center
    ) {
        if (slot.id != 0) {
            if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(slotSize * 0.67f), filterQuality = FilterQuality.None)
            else Text(label?.take(2) ?: "", color = Color.White, fontSize = 10.sp)
            if (slot.count > 1 && !isDurabilityItem(slot.id)) {
                Box(Modifier.align(Alignment.BottomEnd)) { Text("${slot.count}", color = Color.White, fontSize = 10.sp) }
            }
            if (isDurabilityItem(slot.id)) DurabilityBar(slot.id, slot.count, Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp))
        }
    }
}
