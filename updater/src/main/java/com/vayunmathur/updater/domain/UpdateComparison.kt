package com.vayunmathur.updater.domain

/**
 * Whether a fetched [UpdateMetadata] is actually newer than what is running.
 *
 * Compares BUILD DATE, not the build string. The build id is a date-derived number and sorts
 * correctly today, but it is the publisher's identifier and nothing guarantees it stays
 * numerically ordered. `ro.build.date.utc` is a real timestamp and is what the system itself
 * uses to reason about update ordering, so it is the honest comparison.
 *
 * Strictly greater-than, so re-publishing the same build is not offered as an update.
 *
 * The running build itself is not an update either, whatever the candidate date says: a
 * metadata line that names the build already installed (republished or rebuilt under the
 * same build id, with a later timestamp) would otherwise be offered as an update to
 * itself — shown on screen as an available build identical to the current one, then
 * downloaded in full and rebooted into with nothing changed. Build identity is checked
 * first, so among distinct builds the ordering stays the date comparison above.
 */
object UpdateComparison {

    fun isNewer(current: CurrentBuild, candidate: UpdateMetadata): Boolean =
        candidate.build != current.build &&
            candidate.buildDateUtcSeconds > current.buildDateUtcSeconds

    /**
     * The already-installed build, read from system properties.
     *
     * Kept as a value type rather than read inline so the comparison is unit-testable without a
     * device — [UpdateComparison] is the only logic here worth getting wrong.
     */
    data class CurrentBuild(
        val build: String,
        val buildDateUtcSeconds: Long,
    )
}
