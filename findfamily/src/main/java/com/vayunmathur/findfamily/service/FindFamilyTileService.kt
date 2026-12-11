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

    /** Constants for [FindFamilyTileService]. */
    companion object {
        const val LAUNCH_ACTIVITY_NAME: String = "com.vayunmathur.findfamily.MainActivity"
    }
}

private data class LocatedWearPerson(
    val person: com.vayunmathur.library.wearlink.findfamily.WearPerson,
    val latE7: Int,
    val lonE7: Int,
)

/** Pure nearest-person mapping: distance from self when a self fix exists, else freshest family member. */
fun findFamilyTileSnapshot(
    snapshot: WearFindFamilySnapshot,
    nowMillis: Long,
): TileSnapshot {
    if (snapshot.generatedAtMillis == 0L) return TileSnapshot.empty("FindFamily")
    val located = snapshot.people.mapNotNull { person ->
        val lat = person.latE7 ?: return@mapNotNull null
        val lon = person.lonE7 ?: return@mapNotNull null
        LocatedWearPerson(person, lat, lon)
    }
    val self = located.firstOrNull { it.person.isSelf }
    val others = located.filter { !it.person.isSelf }
    if (others.isEmpty()) {
        return TileSnapshot(appName = "FindFamily", primary = "No family", secondary = "No locations yet")
    }
    if (self != null) {
        val nearest = others.minByOrNull {
            wearDistanceMeters(self.latE7, self.lonE7, it.latE7, it.lonE7)
        } ?: return TileSnapshot(appName = "FindFamily", primary = "No family", secondary = "No locations yet")
        val metres = wearDistanceMeters(self.latE7, self.lonE7, nearest.latE7, nearest.lonE7)
        val distance = wearFormatDistance(metres)
        val stale = wearStaleLabel(nearest.person, nowMillis).ifEmpty {
            if (self.person.updatedAtMillis > 0L) wearStaleLabel(self.person, nowMillis) else ""
        }
        val secondary = listOf(nearest.person.placeLabel, stale).filter { it.isNotBlank() }.joinToString(" · ")
        return TileSnapshot(
            appName = "FindFamily",
            primary = "${nearest.person.name} · $distance",
            secondary = secondary,
        )
    }
    val freshest = others.maxByOrNull { it.person.updatedAtMillis }?.person
        ?: return TileSnapshot(appName = "FindFamily", primary = "No family", secondary = "No locations yet")
    val stale = wearStaleLabel(freshest, nowMillis)
    val secondary = listOf(freshest.placeLabel, stale).filter { it.isNotBlank() }.joinToString(" · ")
    return TileSnapshot(appName = "FindFamily", primary = freshest.name, secondary = secondary)
}
