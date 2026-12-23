package org.schabi.newpipe.extractor.services.youtube.sabrng.exception

/**
 * Thrown when YouTube asks the SABR player to reload (UMP `RELOAD_PLAYER_RESPONSE`) and either no
 * [org.schabi.newpipe.extractor.services.youtube.sabrng.SabrInfoReloader] is installed or the
 * reload attempt failed. Carries the reload token returned by the server when present.
 */
class SabrReloadException : SabrProtocolException {
    val reloadToken: String?

    @JvmOverloads
    constructor(message: String, reloadToken: String? = null) : super(message) {
        this.reloadToken = reloadToken
    }

    constructor(message: String, reloadToken: String?, cause: Throwable) : super(message, cause) {
        this.reloadToken = reloadToken
    }
}
