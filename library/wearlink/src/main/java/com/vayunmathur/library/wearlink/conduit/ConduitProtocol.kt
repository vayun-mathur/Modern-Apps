package com.vayunmathur.library.wearlink.conduit

/**
 * Messenger wire contract for the Watch conduit (Stage A).
 *
 * The Watch apps (`watch/` phone, `watch-wear/` watch, both
 * `applicationId com.vayunmathur.watch`) are the sole holders of the
 * Bluetooth permissions and the sole owners of a real
 * [com.vayunmathur.library.wearlink.WearLinkNode] (appId
 * [CONDUIT_APP_ID]). Every other app talks to its local conduit over a
 * signature-permission Messenger bound service instead of opening its
 * own RFCOMM link. This object is the shared contract: both the conduit
 * services and [WearLinkClientNode] depend on `:library:wearlink`, so
 * the codes live here exactly once (the FamilyLocationService precedent
 * duplicated them per app because no shared module fit; here one does).
 *
 * Routing key: the first path segment (`/clock/...` -> `clock`) names
 * the owning appId. A client may only register for, and send on, paths
 * under its own appId.
 */
object ConduitProtocol {
    /** WearLink handshake appId used by the two conduit services. */
    const val CONDUIT_APP_ID = "watch_conduit"

    /** Package / applicationId of both Watch apps. */
    const val WATCH_PACKAGE = "com.vayunmathur.watch"

    /**
     * Bind action. Clients bind implicitly (this action + [WATCH_PACKAGE]),
     * never by explicit component: the phone and wear Watch apps implement
     * the service in different classes, and only the action resolves in
     * both manifests.
     */
    const val ACTION = "com.vayunmathur.watch.action.CONDUIT"

    /** Signature permission guarding the bound service, declared in both Watch manifests. */
    const val PERMISSION = "com.vayunmathur.watch.permissions.CONDUIT"

    // client -> conduit

    /** Register [KEY_APP_ID]; `replyTo` is the client's callback Messenger. */
    const val MSG_REGISTER = 1

    /** Unregister the sender's previously registered appId. */
    const val MSG_UNREGISTER = 2

    /** Send a message: [KEY_PATH], [KEY_BODY], optional [KEY_REQUIRE_ACK]. */
    const val MSG_SEND_MESSAGE = 3

    /** Publish a data item: [KEY_PATH], [KEY_BODY]. */
    const val MSG_PUT_DATA = 4

    /** Open an outbound stream: [KEY_STREAM_ID], [KEY_PATH], [KEY_TOTAL_SIZE], [KEY_SHA256]. */
    const val MSG_STREAM_OPEN = 5

    /** One outbound stream chunk: [KEY_STREAM_ID], [KEY_BODY]. */
    const val MSG_STREAM_CHUNK = 6

    /** Close an outbound stream: [KEY_STREAM_ID]. */
    const val MSG_STREAM_CLOSE = 7

    // conduit -> client

    /** Inbound message: [KEY_PATH], [KEY_BODY]. */
    const val MSG_ON_MESSAGE = 101

    /** Inbound (or replayed) data item: [KEY_PATH], [KEY_BODY]. */
    const val MSG_ON_DATA = 102

    /** Link status fan-out: [KEY_STATE], optional [KEY_REASON] / [KEY_PEER_LABEL]. */
    const val MSG_ON_STATUS = 103

    /** Inbound stream opening: [KEY_STREAM_ID], [KEY_PATH], [KEY_TOTAL_SIZE], [KEY_SHA256]. */
    const val MSG_ON_STREAM_OPEN = 104

    /** Inbound stream chunk: [KEY_STREAM_ID], [KEY_BODY]. */
    const val MSG_ON_STREAM_CHUNK = 105

    /** Inbound stream closed: [KEY_STREAM_ID], [KEY_VERIFIED]. */
    const val MSG_ON_STREAM_CLOSE = 106

    // Bundle keys
    const val KEY_APP_ID = "appId"
    const val KEY_CALLER_PACKAGE = "callerPackage"
    const val KEY_PATH = "path"
    const val KEY_BODY = "body"
    const val KEY_BODY_FD = "bodyFd"
    const val KEY_BODY_SHMEM = "bodyShmem"
    const val KEY_BODY_SIZE = "bodySize"
    const val KEY_REQUIRE_ACK = "requireAck"
    const val KEY_STREAM_ID = "streamId"
    const val KEY_TOTAL_SIZE = "totalSize"
    const val KEY_SHA256 = "sha256"
    const val KEY_STATE = "state"
    const val KEY_REASON = "reason"
    const val KEY_PEER_LABEL = "peerLabel"
    const val KEY_VERIFIED = "verified"

    /**
     * Payloads larger than this cross process boundaries via [SharedMemory]
     * / [android.os.ParcelFileDescriptor] instead of inline Binder byte arrays
     * so bursts and >256 KiB snapshots never exhaust the ~508 KiB async Binder
     * buffer.
     */
    const val INLINE_IPC_LIMIT_BYTES = 64 * 1024

    // Status values carried by KEY_STATE (mirror WearLinkState names).
    const val STATUS_STOPPED = "Stopped"
    const val STATUS_PERMISSION_MISSING = "PermissionMissing"
    const val STATUS_BLUETOOTH_OFF = "BluetoothOff"
    const val STATUS_NO_BONDED_PEER = "NoBondedPeer"
    const val STATUS_CONNECTING = "Connecting"
    const val STATUS_CONNECTED = "Connected"
    const val STATUS_FAILED = "Failed"
    const val STATUS_NOT_INSTALLED = "NotInstalled"
    const val STATUS_UNAVAILABLE = "Unavailable"

    /** First path segment: `/clock/snapshot` -> `clock`; `clock/x` -> `clock`. */
    fun routeKey(path: String): String = path.trimStart('/').substringBefore('/')

    /** True when [path] is namespaced under [appId]. */
    fun owns(
        appId: String,
        path: String,
    ): Boolean = appId.isNotEmpty() && routeKey(path) == appId
}
