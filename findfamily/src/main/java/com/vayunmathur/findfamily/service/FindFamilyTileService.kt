package com.vayunmathur.findfamily.service

import android.content.Context
import com.vayunmathur.findfamily.data.WearFindFamilyStore
import com.vayunmathur.findfamily.domain.wearFormatDistance
import com.vayunmathur.findfamily.domain.wearStaleLabel
import com.vayunmathur.findfamily.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.findfamily.WearFindFamilySnapshot
import com.vayunmathur.library.wearlink.findfamily.wearDistanceMeters
import com.vayunmathur.library.weartiles.MaTileService
import com.vayunmathur.library.weartiles.TileSnapshot

/** Wear Tile for FindFamily: the nearest person's distance, from the wear snapshot. */
class FindFamilyTileService : MaTileService() {
    override val launchActivityName: String = LAUNCH_ACTIVITY_NAME

    override fun onCreate() {
        super.onCreate()
        WearLinkBridge.get(this)
    }

    override fun loadSnapshot(context: Context): TileSnapshot {
        WearLinkBridge.get(context)
        return findFamilyTileSnapshot(
            WearFindFamilyStore.get(context).snapshot.value,
            System.currentTimeMillis(),
        )
    }

    override fun previewSnapshot(): TileSnapshot =
        TileSnapshot(appName = "FindFamily", primary = "Alex · 400 m", secondary = "Home")

    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.findfamily.MainActivity"
    }
}

/** Pure nearest-person mapping: distance from self when a self fix exists, else freshest family member. */
fun findFamilyTileSnapshot(
    snapshot: WearFindFamilySnapshot,
    nowMillis: Long,
): TileSnapshot {
    if (snapshot.generatedAtMillis == 0L) return TileSnapshot.empty("FindFamily")
    val located = snapshot.people.filter { it.latE7 != null && it.lonE7 != null }
    val self = located.firstOrNull { it.isSelf }
    val others = located.filter { !it.isSelf }
    if (others.isEmpty()) {
        return TileSnapshot(appName = "FindFamily", primary = "No family", secondary = "No locations yet")
    }
    if (self != null) {
        val nearest = others.minByOrNull {
            wearDistanceMeters(self.latE7!!, self.lonE7!!, it.latE7!!, it.lonE7!!)
        }!!
        val metres = wearDistanceMeters(self.latE7!!, self.lonE7!!, nearest.latE7!!, nearest.lonE7!!)
        val distance = wearFormatDistance(metres)
        val stale = wearStaleLabel(nearest, nowMillis).ifEmpty {
            if (self.updatedAtMillis > 0L) wearStaleLabel(self, nowMillis) else ""
        }
        val secondary = listOf(nearest.placeLabel, stale).filter { it.isNotBlank() }.joinToString(" · ")
        return TileSnapshot(
            appName = "FindFamily",
            primary = "${nearest.name} · $distance",
            secondary = secondary,
        )
    }
    val freshest = others.maxByOrNull { it.updatedAtMillis }!!
    val stale = wearStaleLabel(freshest, nowMillis)
    val secondary = listOf(freshest.placeLabel, stale).filter { it.isNotBlank() }.joinToString(" · ")
    return TileSnapshot(appName = "FindFamily", primary = freshest.name, secondary = secondary)
}
