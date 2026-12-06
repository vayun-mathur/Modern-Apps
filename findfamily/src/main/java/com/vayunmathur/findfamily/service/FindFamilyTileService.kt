package com.vayunmathur.findfamily.service

import android.content.Context
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters
import kotlin.math.roundToInt

/** Wear Tile for FindFamily: the nearest person's distance, from the wear snapshot. */
class FindFamilyTileService : MaTileService() {
    override val launchActivityName: String = "com.vayunmathur.findfamily.ui.WearMainActivity"

    override fun loadSnapshot(context: Context): TileSnapshot =
        findFamilyTileSnapshot(WearFindFamilyStore.get(context).snapshot.value)

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "FindFamily", primary = "Alex · 400 m", secondary = "Home")
}

/** Pure nearest-person mapping: distance from self when a self fix exists, else freshest person. */
fun findFamilyTileSnapshot(snapshot: WearFindFamilySnapshot): TileSnapshot {
    val people = snapshot.people.filter { it.latE7 != null && it.lonE7 != null }
    if (people.isEmpty()) return TileSnapshot(appName = "FindFamily", primary = "—", secondary = "Open app to sync")
    val self = people.firstOrNull { it.isSelf }
    val others = people.filter { !it.isSelf }
    if (self != null && others.isNotEmpty()) {
        val nearest = others.minByOrNull {
            wearDistanceMeters(self.latE7!!, self.lonE7!!, it.latE7!!, it.lonE7!!)
        }!!
        val metres = wearDistanceMeters(self.latE7!!, self.lonE7!!, nearest.latE7!!, nearest.lonE7!!)
        val distance = if (metres < 1_000) "${metres.roundToInt()} m" else "${(metres / 1_000.0 * 10).roundToInt() / 10.0} km"
        return TileSnapshot(
            appName = "FindFamily",
            primary = "${nearest.name} · $distance",
            secondary = nearest.placeLabel,
        )
    }
    val freshest = people.maxByOrNull { it.updatedAtMillis } ?: people.first()
    return TileSnapshot(appName = "FindFamily", primary = freshest.name, secondary = freshest.placeLabel)
}
