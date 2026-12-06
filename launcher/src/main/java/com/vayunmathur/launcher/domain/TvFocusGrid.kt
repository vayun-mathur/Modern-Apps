package com.vayunmathur.launcher.domain

/**
 * Pure D-pad focus math for the TV banner rows: no Android, no Compose.
 *
 * Rules the sofa can predict:
 * - Left/Right stay inside the current row: pressing Left on the first tile
 *   does nothing instead of wrapping to the previous row's last tile.
 * - Up/Down keep the column: moving between rows lands on the same column,
 *   clamped to the last tile when the destination row is shorter.
 * - Up from the first row and Down from the last row are no-ops here; the
 *   surrounding rows (header, Inputs, More) take focus by geometry because
 *   they share the same column grid.
 */
object TvFocusGrid {

    /** Index to focus after moving [rowDelta]/[colDelta] from [current], or [current] when clamped. */
    fun target(
        current: Int,
        rowDelta: Int,
        colDelta: Int,
        count: Int,
        perRow: Int = TvRowOrder.PER_ROW,
    ): Int {
        if (current !in 0 until count || perRow <= 0) return current
        val rowCount = (count + perRow - 1) / perRow
        val row = (current / perRow + rowDelta).coerceIn(0, rowCount - 1)
        val rowStart = row * perRow
        val rowSize = minOf(perRow, count - rowStart)
        val col = (current % perRow + colDelta).coerceIn(0, rowSize - 1)
        return rowStart + col
    }

    /** Rows of package names, chunked at [TvRowOrder.PER_ROW]; empty input gives no rows. */
    fun rows(packages: List<String>, perRow: Int = TvRowOrder.PER_ROW): List<List<String>> =
        if (perRow <= 0) listOf(packages) else packages.chunked(perRow)

    /** Index of [packageName] to restore focus to, or 0 (first tile) when it is gone. */
    fun restoreIndex(packages: List<String>, lastFocused: String?): Int {
        if (packages.isEmpty()) return -1
        val index = packages.indexOf(lastFocused)
        return if (index >= 0) index else 0
    }
}
