package com.vayunmathur.appstore.data

/**
 * The Watch Faces source's visibility rule.
 *
 * The faces themselves are ordinary catalogue rows from the Watch Faces
 * repository ([DefaultRepos.WATCH_FACES]); what is special is where they
 * may appear. A face installs only on a watch, so the source — the
 * Sources option and every listing alike — exists only while a watch is
 * connected. The switch is a separate question: the source is on by
 * default like the other first-party sources, and the user may turn it
 * off, but neither state shows anything without a connected watch.
 */
object WatchFaces {
    /** Category the Watch Faces repo publishes every face under. */
    const val CATEGORY = "Watch Faces"

    /**
     * Whether face listings may show anywhere: the source is switched on
     * *and* a watch is connected.
     */
    fun visible(
        enabled: Set<AppSource>,
        watchConnected: Boolean,
    ): Boolean = watchConnected && AppSource.WATCH_FACES in enabled
}
