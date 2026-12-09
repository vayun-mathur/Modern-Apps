package com.vayunmathur.contacts.sync

import android.content.Context
import com.vayunmathur.contacts.data.WearSnapshot
import com.vayunmathur.library.wearlink.contacts.WearContactsProtocol
import com.vayunmathur.library.wearlink.contacts.WearDeleteContactRequest
import com.vayunmathur.library.wearlink.contacts.WearHandoffRequest
import com.vayunmathur.library.wearlink.contacts.WearWatchState
import com.vayunmathur.library.log.Log
import kotlinx.serialization.encodeToString

/** Watch -> phone transport over the conduit client: received-state data item + messages. */
object WearWatchStatePublisher {

    private const val TAG = "WearWatchState"

    /** Publish how many contacts this watch holds, so the phone status is truthful. */
    suspend fun publish(context: Context, snapshot: WearSnapshot) {
        val state = WearWatchState(
            contactCount = snapshot.contacts.size,
            generation = snapshot.manifest?.generation ?: 0L,
            receivedAtMillis = System.currentTimeMillis(),
        )
        val sent = WearLinkBridge.get(context).putData(
            WearContactsProtocol.WATCH_STATE_PATH,
            WearContactsProtocol.json.encodeToString(state).encodeToByteArray(),
        )
        if (!sent) Log.status(TAG, "watch-state publish not delivered (conduit link not connected)")
    }

    /** Ask the phone to republish the snapshot (e.g. first launch with an empty book). */
    suspend fun requestSnapshot(context: Context): Boolean =
        sendToPhone(context, WearContactsProtocol.REQUEST_SNAPSHOT_PATH, byteArrayOf())

    /** Ask the phone to delete this contact (the phone owns the provider book). */
    suspend fun requestDelete(context: Context, contactId: Long): Boolean =
        sendToPhone(
            context,
            WearContactsProtocol.DELETE_PATH,
            WearContactsProtocol.json.encodeToString(WearDeleteContactRequest(contactId))
                .encodeToByteArray(),
        )

    /** Ask the phone to start a call/message this watch cannot start itself. */
    suspend fun requestHandoff(context: Context, request: WearHandoffRequest): Boolean {
        val stamped = if (request.requestedAtMillis == 0L) {
            request.copy(requestedAtMillis = System.currentTimeMillis())
        } else {
            request
        }
        return sendToPhone(
            context,
            WearContactsProtocol.HANDOFF_PATH,
            WearContactsProtocol.json.encodeToString(stamped).encodeToByteArray(),
        )
    }

    private suspend fun sendToPhone(context: Context, path: String, payload: ByteArray): Boolean {
        val sent = WearLinkBridge.get(context).sendMessage(path, payload)
        if (!sent) Log.status(TAG, "message $path not delivered (conduit link not connected)")
        return sent
    }
}
