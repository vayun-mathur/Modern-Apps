package com.vayunmathur.cast.platform

import android.content.Context
import com.vayunmathur.cast.R
import com.vayunmathur.cast.data.CastPrefs
import com.vayunmathur.cast.domain.CastDevice
import com.vayunmathur.cast.domain.ClientFailure
import com.vayunmathur.cast.domain.ClientPhase
import com.vayunmathur.cast.domain.ClientState
import com.vayunmathur.cast.network.ControlSocket
import com.vayunmathur.cast.platform.mirror.MirrorConsentActivity
import com.vayunmathur.cast.protocol.PROTOCOL_VERSION
import com.vayunmathur.cast.protocol.SessionTimeouts
import com.vayunmathur.cast.protocol.backoffDelayMs
import com.vayunmathur.cast.service.CastService
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private const val TAG = "CastController"

/**
 * Open a control channel to [device] and pair with it.
 *
 * Connecting and mirroring are one action because there is nothing else this app does. A paired TV
 * that is not mirroring is a dead state - it is sitting on its idle screen - so a successful pair
 * goes straight on to asking for capture consent.
 *
 * A no-op for the device already connected to; switching TVs tears the old session down first, since
 * a phone holds one session at a time. A [ClientPhase.Failed] session is *not* treated as live, so
 * tapping the same device again retries rather than doing nothing.
 */
fun CastController.connect(
    context: Context,
    device: CastDevice,
    thenMirror: Boolean = true,
) {
    val phase = sessionStateMutable.value.phase
    val live = phase != ClientPhase.Idle && phase != ClientPhase.Failed
    if (deviceMutable.value?.id == device.id && live) return
    val appContext = context.applicationContext
    pendingMirror = thenMirror
    connectJob?.cancel()
    connectJob =
        scope.launch {
            runConnectAttempt(appContext, device, thenMirror)
        }
}

private suspend fun CastController.runConnectAttempt(
    appContext: Context,
    device: CastDevice,
    thenMirror: Boolean,
) {
    teardown()
    deviceMutable.value = device
    isConnectingMutable.value = true
    sessionStateMutable.value = ClientState(phase = ClientPhase.Connecting)

    if (device.protocolVersion != 0 && device.protocolVersion != PROTOCOL_VERSION) {
        // Said before connecting rather than after a failed handshake: the TXT record already
        // told us, and a clear message beats a socket that opens and then gives up.
        fail(appContext, ClientFailure.VersionMismatch)
        return
    }

    val (connectedSocket, lastError) = openSocketWithRetry(device)
    if (connectedSocket == null) {
        if (currentCoroutineContext().isActive) {
            failConnect(appContext, device, lastError ?: IOException("unreachable"))
        }
        return
    }
    socket = connectedSocket
    // Whatever the user last tapped is the tile's target from now on.
    CastPrefs.setTarget(appContext, device)

    val newClient =
        MirrorClient(
            socket = connectedSocket,
            senderId = CastPrefs.senderId(appContext),
            storedDeviceKey = CastPrefs.deviceKey(appContext, device.id),
        )
    client = newClient
    // Started only once a channel is actually open, so a failed connection does not leave a
    // notification behind.
    CastService.start(appContext)

    if (!currentCoroutineContext().isActive) return
    val outcome = mutex.withLock { newClient.begin() }
    // Cancelled while parked in the handshake read: whoever cancelled
    // owns the teardown, so do not publish a failure over their idle.
    if (!currentCoroutineContext().isActive) return
    handleBeginOutcome(appContext, device, newClient, outcome, thenMirror)
}

/**
 * Bounded retries with exponential backoff: a TV that has just woken often refuses the first
 * connect, but hammering it helps nobody. Cancellation closes the socket via teardown and abandons
 * the backoff delay at once.
 */
private suspend fun CastController.openSocketWithRetry(device: CastDevice): Pair<ControlSocket?, Exception?> {
    var lastError: Exception? = null
    for (attempt in 1..SessionTimeouts.CONNECT_ATTEMPTS) {
        if (!currentCoroutineContext().isActive) return null to lastError
        val candidate = ControlSocket(device.host, device.port)
        // Published before connecting so teardown can close it and unblock a connect parked in the kernel.
        socket = candidate
        val error = tryOpenCandidate(candidate)
        if (error == null) return candidate to null
        lastError = error
        runCatching { candidate.close() }
        if (socket === candidate) socket = null
        if (attempt < SessionTimeouts.CONNECT_ATTEMPTS) {
            delay(backoffDelayMs(attempt))
        }
    }
    return null to lastError
}

private fun tryOpenCandidate(candidate: ControlSocket): Exception? =
    try {
        candidate.connect()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        e
    } catch (e: IllegalArgumentException) {
        e
    } catch (e: SecurityException) {
        e
    }

private suspend fun CastController.handleBeginOutcome(
    appContext: Context,
    device: CastDevice,
    newClient: MirrorClient,
    outcome: HandshakeOutcome,
    thenMirror: Boolean,
) {
    when (outcome) {
        is HandshakeOutcome.Paired ->
            onPaired(appContext, device, newClient, outcome.deviceKey, thenMirror)
        is HandshakeOutcome.NeedsCode -> {
            sessionStateMutable.value =
                ClientState(
                    phase = ClientPhase.AwaitingCode,
                    receiverName = newClient.receiverName,
                    attemptsLeft = outcome.attemptsLeft,
                )
            isConnectingMutable.value = false
        }
        is HandshakeOutcome.Failed -> fail(appContext, outcome.reason)
        is HandshakeOutcome.Ready -> Unit // begin() cannot produce this.
    }
}

/**
 * Submit the six digits the user read off the TV.
 *
 * A wrong code is a routine outcome and leaves the session open, so the user can simply try again -
 * which is also why this reports [ClientState.attemptsLeft] rather than just failing.
 */
fun CastController.submitPairCode(
    context: Context,
    code: String,
) {
    val appContext = context.applicationContext
    scope.launch {
        val activeClient = client ?: return@launch
        val device = deviceMutable.value ?: return@launch
        when (val outcome = mutex.withLock { activeClient.enterCode(code) }) {
            is HandshakeOutcome.Paired ->
                onPaired(appContext, device, activeClient, outcome.deviceKey, pendingMirror)
            is HandshakeOutcome.NeedsCode ->
                sessionStateMutable.update {
                    it.copy(
                        phase = ClientPhase.AwaitingCode,
                        // -1 means "that was not even six digits", so the allowance is unchanged.
                        attemptsLeft = if (outcome.attemptsLeft < 0) it.attemptsLeft else outcome.attemptsLeft,
                        codeChanged = outcome.codeChanged,
                    )
                }
            is HandshakeOutcome.Failed -> fail(appContext, outcome.reason)
            is HandshakeOutcome.Ready -> Unit
        }
    }
}

internal suspend fun CastController.onPaired(
    context: Context,
    device: CastDevice,
    activeClient: MirrorClient,
    deviceKey: ByteArray?,
    thenMirror: Boolean,
) {
    // Persisted against the TV's own id rather than the mDNS instance name, so renaming the TV does
    // not make the phone ask for a code again.
    if (deviceKey != null) {
        val receiverId = activeClient.receiverId ?: device.id
        CastPrefs.rememberDeviceKey(context, receiverId, deviceKey)
        // A code pairing is a fresh start with this TV - it has been reset, or reinstalled, or is
        // simply a different box on the same name - so a codec remembered as broken against the old
        // one has nothing to say about this one. It is also the only reset a user can reach, which
        // is why the refusal message tells them to re-pair.
        CastPrefs.clearDemotedCodecs(context, receiverId)
    }
    sessionStateMutable.value =
        ClientState(
            phase = ClientPhase.Paired,
            receiverName = activeClient.receiverName,
        )
    isConnectingMutable.value = false
    // **No watch loop yet.** `awaitEnd` reads the socket, and `configureStream` still has a
    // request/response to do on it - a second reader would consume the STREAM_READY that
    // negotiation is waiting for. The watch starts once the exchange is finished; until then a dead
    // TV surfaces as a failed configureStream, which is just as prompt.
    if (!thenMirror) return
    // Consent is asked for only now: there is no point recording the screen for a TV that was going
    // to reject the code.
    ExternalIntents.launch(context, MirrorConsentActivity.intent(context))
}

/** Say goodbye, close the channel and drop the session. */
fun CastController.disconnect(context: Context) {
    val appContext = context.applicationContext
    connectJob?.cancel()
    connectJob = null
    scope.launch {
        // While connecting, a handshake may hold the mutex parked in a read:
        // teardown closes the socket first, which is what unblocks it.
        // Once paired, say goodbye first so the TV drops to idle at once.
        if (isConnectingMutable.value) {
            teardown()
        } else {
            client?.let { mutex.withLock { it.sayGoodbye("user disconnected") } }
            teardown()
        }
        CastService.stop(appContext)
    }
}

internal suspend fun CastController.fail(
    context: Context,
    reason: ClientFailure,
) {
    sessionStateMutable.value =
        ClientState(
            phase = ClientPhase.Failed,
            receiverName = client?.receiverName,
            failure = reason,
        )
    isConnectingMutable.value = false
    teardown(keepFailure = true)
    CastService.stop(context)
}

private fun CastController.failConnect(
    appContext: Context,
    device: CastDevice,
    e: Exception,
) {
    Log.status(TAG, "could not open a control channel to ${device.host}:${device.port}", e)
    isConnectingMutable.value = false
    deviceMutable.value = null
    sessionStateMutable.value = ClientState()
    AppMessages.show(
        appContext.getString(R.string.cast_connect_failed, device.friendlyName),
    )
}
