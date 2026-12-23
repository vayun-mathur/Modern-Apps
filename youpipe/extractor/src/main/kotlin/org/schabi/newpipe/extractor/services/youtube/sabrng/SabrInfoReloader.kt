package org.schabi.newpipe.extractor.services.youtube.sabrng

import org.schabi.newpipe.extractor.exceptions.ExtractionException
import java.io.IOException

/**
 * Fetches a fresh [YoutubeSabrInfo] when YouTube asks an active SABR session to reload
 * (UMP `RELOAD_PLAYER_RESPONSE` or an expired streaming URL HTTP 403/410 response).
 */
fun interface SabrInfoReloader {
    /**
     * Returns a fresh [YoutubeSabrInfo] for [videoId] using [reloadToken] (empty when the server
     * did not supply one), or `null` if reloading failed.
     */
    @Throws(IOException::class, ExtractionException::class)
    fun reload(videoId: String, reloadToken: String): YoutubeSabrInfo?
}
