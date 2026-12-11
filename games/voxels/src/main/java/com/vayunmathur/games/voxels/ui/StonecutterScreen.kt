package com.vayunmathur.games.voxels.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.games.voxels.R
import com.vayunmathur.games.voxels.util.VoxelsNative
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.R as UiR
import com.vayunmathur.library.ui.Text
import kotlinx.serialization.SerializationException
import org.json.JSONException

private const val STONECUTTER_TAG = "StonecutterScreen"

/** One stonecutter conversion, addressed by its index in the engine's table. */
data class CutRecipe(val index: Int, val inId: Int, val outId: Int, val outN: Int)

fun parseCuts(json: String): List<CutRecipe> = try {
    val arr = org.json.JSONArray(json)
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        CutRecipe(i, o.getInt("in"), o.getInt("out"), o.optInt("outN", 1))
    }
} catch (e: JSONException) {
    if (json.isNotBlank()) Log.debug(STONECUTTER_TAG, "Malformed stonecutter cuts JSON", e)
    emptyList()
}

/**
 * Stonecutter: pick a block you are carrying on the left, then a shape to cut it into on the right.
 * Unlike the furnace this is instant and costs no fuel — it only reshapes.
 */
@Composable
fun StonecutterOverlay(cutsJson: String, inventoryJson: String, onClose: () -> Unit) {
    val cuts = remember(cutsJson) { parseCuts(cutsJson) }
    val inv = remember(inventoryJson) {
        try {
            voxelsJson
                .decodeFromString<InventoryState>(inventoryJson)
        } catch (e: SerializationException) {
            if (inventoryJson.isNotBlank() && inventoryJson != "{}") {
                Log.debug(STONECUTTER_TAG, "Malformed stonecutter inventory JSON", e)
            }
            InventoryState()
        } catch (e: IllegalArgumentException) {
            Log.debug(STONECUTTER_TAG, "Invalid stonecutter inventory JSON", e)
            InventoryState()
        }
    }
    // Only offer materials the player actually has, so the list stays short and honest.
    val held = remember(inv, cuts) {
        cuts.map { it.inId }.distinct().filter { id -> inv.slots.any { it.id == id && it.count > 0 } }
    }
    var savedMaterial by rememberSaveable { mutableIntStateOf(0) }
    val material = if (savedMaterial in held) savedMaterial else (held.firstOrNull() ?: 0)
    val options = remember(material, cuts) { cuts.filter { it.inId == material } }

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
                    stringResource(R.string.stonecutter),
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

            if (held.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.stonecutter_empty), color = Color.White.copy(0.6f), fontSize = 13.sp)
                }
                return@Column
            }

            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                // Materials on hand.
                Column(
                    Modifier.weight(0.4f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(stringResource(R.string.material), color = Color.White.copy(0.6f), fontSize = 12.sp)
                    held.forEach { id ->
                        val icon = rememberBlockIcon(id)
                        val isSelected = id == material
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                                .background(if (isSelected) Color(0xFF3A6B3A) else Color.White.copy(alpha = 0.08f))
                                .semantics { selected = isSelected }
                                .clickable(role = Role.Button) { savedMaterial = id }.padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(26.dp), filterQuality = FilterQuality.None)
                            Text(
                                blockName(id) ?: "",
                                color = Color.White.copy(0.95f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                // Shapes that material can become.
                Column(
                    Modifier.weight(0.6f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(stringResource(R.string.cut_into), color = Color.White.copy(0.6f), fontSize = 12.sp)
                    options.forEach { c ->
                        val icon = rememberBlockIcon(c.outId)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .clickable(role = Role.Button) {
                                    VoxelsNative.runSafely("cut") { VoxelsNative.cut(c.index) }
                                }
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                                if (icon != null) Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(28.dp), filterQuality = FilterQuality.None)
                            }
                            Text(
                                blockName(c.outId) ?: "",
                                color = Color.White.copy(0.95f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("×${c.outN}", color = Color.White.copy(0.7f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
