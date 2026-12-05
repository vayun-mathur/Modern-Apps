package com.vayunmathur.sdk.openassistant

import android.os.Bundle
import android.os.Handler
import android.os.ResultReceiver

/**
 * Thin [ResultReceiver] that forwards results to a lambda.
 *
 * Lives in this SDK (rather than `:library`) so the SDK does not depend on
 * the whole base library for one 14-line class (#884).
 *
 * Never put this class itself into a cross-app intent: the receiving app
 * does not ship it, so unmarshalling dies with ClassNotFoundException.
 * [OpenAssistant] sends only the plain framework [ResultReceiver] produced
 * by a parcel round-trip, whose binder forwards back to an instance here.
 */
class SecureResultReceiver(
    handler: Handler?,
    private val onResult: (resultCode: Int, resultData: Bundle?) -> Unit
) : ResultReceiver(handler) {
    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
        onResult(resultCode, resultData)
    }
}
