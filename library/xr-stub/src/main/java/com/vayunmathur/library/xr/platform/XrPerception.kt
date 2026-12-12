package com.vayunmathur.library.xr.platform

import android.content.Context
import com.vayunmathur.library.xr.domain.XrHitSnapshot
import com.vayunmathur.library.xr.domain.XrPerceptionSnapshot
import com.vayunmathur.library.xr.domain.XrVec3

/**
 * Non-spatial stub: this build carries no XR runtime, so no perception
 * session can ever be created and callers fall back to their flat path.
 */
class XrPerception private constructor() {

    fun snapshot(): XrPerceptionSnapshot = XrPerceptionSnapshot.None

    fun centreHit(): XrHitSnapshot? = null

    @Suppress("UNUSED_PARAMETER")
    fun createAnchor(position: XrVec3): Boolean = false

    companion object {
        @Suppress("UNUSED_PARAMETER")
        suspend fun create(context: Context): XrPerception? = null
    }
}
