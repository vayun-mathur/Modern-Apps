package org.schabi.newpipe.extractor.services.youtube

import javax.annotation.Nonnull

/**
 * A session-bound proof-of-origin token and the visitor data it is bound to.
 */
class YoutubeSessionPoToken @JvmOverloads constructor(
    @field:Nonnull
    val visitorData: String,
    @field:Nonnull
    private val poToken: String,
    val clientVersion: String? = null
) {
    init {
        requireNotNull(visitorData)
        requireNotNull(poToken)
    }

    @Nonnull
    fun getPoToken(): String = poToken
}
