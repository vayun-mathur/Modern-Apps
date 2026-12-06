package com.vayunmathur.library.weartiles

/**
 * One immutable glanceable snapshot a Wear Tile renders from.
 *
 * Tiles render from the latest locally persisted wear snapshot only
 * (conduit-synced, app-private storage) — never from the network, exactly
 * as phone Glance widgets render from cache alone. An app maps its wear
 * store to this shape; [MaTileService] owns layout/timeline/resources.
 *
 * @property appName short app label shown at the top of the tile.
 * @property primary the one big glanceable value (temperature, next alarm…).
 * @property secondary supporting line (condition, event time, task title…).
 * @property iconResId drawable shown above the text; 0 renders text-only.
 * @property freshnessMillis how long the timeline entry stays fresh before
 * the system re-asks the service (periodic freshness per Tiles conventions).
 */
data class TileSnapshot(
    val appName: String,
    val primary: String,
    val secondary: String = "",
    val iconResId: Int = 0,
    val freshnessMillis: Long = DEFAULT_FRESHNESS_MILLIS,
) {
    companion object {
        /** Default periodic freshness: tiles re-render at least every 15 min. */
        const val DEFAULT_FRESHNESS_MILLIS: Long = 15 * 60_000L

        /** Honest empty state used before the first conduit snapshot lands. */
        fun empty(appName: String): TileSnapshot = TileSnapshot(appName, "—", "Open app to sync")
    }
}
