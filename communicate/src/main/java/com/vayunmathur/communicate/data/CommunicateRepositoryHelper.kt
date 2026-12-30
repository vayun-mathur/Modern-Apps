package com.vayunmathur.communicate.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents

fun CommunicateRepository.placeCall(context: Context, number: String) {
    placeCall(context, choice = null, number = number)
}

/**
 * Place a call from a chosen line. Google Voice routes through the self-managed account; a SIM
 * choice places via that SIM's [PhoneAccountHandle]; null uses the default outgoing account.
 */
@SuppressLint("MissingPermission")
fun CommunicateRepository.placeCall(context: Context, choice: LineChoice?, number: String) {
    if (number.isBlank()) return
    if (choice is LineChoice.GoogleVoice) {
        com.vayunmathur.communicate.telephony.GoogleVoiceTelecom.placeOutgoing(context, number)
        return
    }
    val uri = Uri.fromParts("tel", number, null)
    if (context.hasPermission(Manifest.permission.CALL_PHONE)) {
        try {
            val telecomManager = context.getSystemService(TelecomManager::class.java)
            if (telecomManager != null) {
                val extras = Bundle()
                val handle =
                    (choice as? LineChoice.Sim)?.let { phoneAccountHandleForSub(context, it.subscriptionId) }
                        ?: runCatching {
                            telecomManager.getDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL)
                        }.getOrNull()
                handle?.let { extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
                telecomManager.placeCall(uri, extras)
                return
            }
        } catch (error: SecurityException) {
            // CALL_PHONE was revoked between the check above and the call:
            // fall through to ACTION_DIAL below.
            Log.status("CommunicateRepository", "Telecom placeCall denied; falling back to ACTION_DIAL", error)
        } catch (expected: Exception) {
            // Fall through to ACTION_DIAL below.
            Log.status("CommunicateRepository", "Telecom placeCall failed; falling back to ACTION_DIAL", expected)
        }
    }
    ExternalIntents.launch(context, Intent(Intent.ACTION_DIAL, uri))
}

/**
 * Resolves the Telecom [PhoneAccountHandle] for a SIM [subscriptionId].
 *
 * On AOSP Telephony (Pixel/GrapheneOS), `PhoneAccountHandle.id` is typically the SIM ICCID rather
 * than `subscriptionId.toString()`. Resolves first via Android 12+'s
 * `TelephonyManager.createForSubscriptionId(subId).phoneAccountHandle` (preferring the matching
 * entry in `callCapablePhoneAccounts`), then falls back to matching `callCapablePhoneAccounts` by
 * active subscription ICCID, subscription id string, or normalized phone number digits.
 */
internal fun CommunicateRepository.phoneAccountHandleForSub(
    context: Context,
    subscriptionId: Int,
): PhoneAccountHandle? {
    if (subscriptionId < 0) return null
    if (!context.hasPermission(Manifest.permission.READ_PHONE_STATE)) return null

    val telecomManager = runCatching { context.getSystemService(TelecomManager::class.java) }.getOrNull()
    val callCapable = readCallCapablePhoneAccounts(telecomManager)

    val direct = readTelephonyPhoneAccountHandle(context, subscriptionId)
    if (direct != null) {
        return callCapable.firstOrNull { it == direct } ?: direct
    }

    if (telecomManager == null || callCapable.isEmpty()) return null

    val subscriptionManager = runCatching { context.getSystemService(SubscriptionManager::class.java) }.getOrNull()
    val info = readActiveSubscriptionInfo(subscriptionManager, subscriptionId)
    val subNumber =
        if (subscriptionManager != null && info != null) {
            SimManager.subscriptionPhoneNumber(subscriptionManager, info)
        } else {
            null
        }
    return matchCallCapableHandle(
        telecomManager = telecomManager,
        callCapable = callCapable,
        subscriptionId = subscriptionId,
        iccId = info?.iccId,
        phoneNumber = subNumber,
    )
}

@SuppressLint("MissingPermission")
private fun readCallCapablePhoneAccounts(telecomManager: TelecomManager?): List<PhoneAccountHandle> {
    if (telecomManager == null) return emptyList()
    return try {
        telecomManager.callCapablePhoneAccounts.orEmpty()
    } catch (error: SecurityException) {
        Log.status("CommunicateRepository", "Cannot read callCapablePhoneAccounts", error)
        emptyList()
    } catch (expected: Exception) {
        Log.status("CommunicateRepository", "Failed reading callCapablePhoneAccounts", expected)
        emptyList()
    }
}

private fun readTelephonyPhoneAccountHandle(
    context: Context,
    subscriptionId: Int,
): PhoneAccountHandle? {
    val telephonyManager =
        runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
            ?: return null
    return try {
        val scoped: TelephonyManager? = telephonyManager.createForSubscriptionId(subscriptionId)
        scoped?.phoneAccountHandle
    } catch (error: SecurityException) {
        Log.status("CommunicateRepository", "Cannot read phoneAccountHandle for sub $subscriptionId", error)
        null
    } catch (expected: Exception) {
        Log.status("CommunicateRepository", "Failed reading phoneAccountHandle for sub $subscriptionId", expected)
        null
    }
}

@SuppressLint("MissingPermission")
private fun readActiveSubscriptionInfo(
    subscriptionManager: SubscriptionManager?,
    subscriptionId: Int,
): SubscriptionInfo? {
    if (subscriptionManager == null) return null
    return try {
        subscriptionManager.getActiveSubscriptionInfo(subscriptionId)
    } catch (error: SecurityException) {
        Log.status("CommunicateRepository", "Cannot read active subscription info for sub $subscriptionId", error)
        null
    } catch (expected: Exception) {
        Log.status("CommunicateRepository", "Failed reading active subscription info for sub $subscriptionId", expected)
        null
    }
}

private fun matchCallCapableHandle(
    telecomManager: TelecomManager,
    callCapable: List<PhoneAccountHandle>,
    subscriptionId: Int,
    iccId: String?,
    phoneNumber: String?,
): PhoneAccountHandle? {
    val normalizedIccId = iccId?.trim()?.takeIf { it.isNotEmpty() }
    if (normalizedIccId != null) {
        callCapable
            .firstOrNull {
                it.id.trim().equals(normalizedIccId, ignoreCase = true)
            }?.let { return it }
    }

    val subIdText = subscriptionId.toString()
    callCapable.firstOrNull { it.id.trim() == subIdText }?.let { return it }

    val targetDigits = normalizePhoneDigits(phoneNumber) ?: return null
    return callCapable.firstOrNull { handle ->
        val accountAddress =
            try {
                telecomManager.getPhoneAccount(handle)?.address?.schemeSpecificPart
            } catch (error: SecurityException) {
                Log.status("CommunicateRepository", "Cannot read PhoneAccount for handle", error)
                null
            } catch (expected: Exception) {
                Log.status("CommunicateRepository", "Failed reading PhoneAccount for handle", expected)
                null
            }
        val handleDigits = normalizePhoneDigits(accountAddress)
        handleDigits != null && phoneDigitsMatch(handleDigits, targetDigits)
    }
}

private fun normalizePhoneDigits(raw: String?): String? {
    val digits = raw.orEmpty().filter { it.isDigit() }
    return digits.takeIf { it.isNotEmpty() }
}

private fun phoneDigitsMatch(
    a: String,
    b: String,
): Boolean {
    if (a == b) return true
    if (a.length >= PHONE_MATCH_SUFFIX_DIGITS && b.length >= PHONE_MATCH_SUFFIX_DIGITS) {
        return a.takeLast(PHONE_MATCH_SUFFIX_DIGITS) == b.takeLast(PHONE_MATCH_SUFFIX_DIGITS)
    }
    return false
}

private const val PHONE_MATCH_SUFFIX_DIGITS = 10

/** Virtual (network-backed) lines that don't map to a physical SIM subscription. */
val CommunicateRepository.isVirtualLine get() = setOf(
    CommunicateLine.GoogleVoice,
    CommunicateLine.WhatsApp,
    CommunicateLine.Signal,
    CommunicateLine.Rcs)

/**
 * Place a voice call on [line] for a conversation.
 *
 * SIM and Google Voice go through Telecom; WhatsApp and Signal are in-app WebRTC calls addressed by
 * conversation id. Returns false when the line cannot place the call, so the caller can say so rather
 * than appear to succeed.
 */
suspend fun CommunicateRepository.placeCallForLine(
    context: Context,
    line: CommunicateLine,
    address: String,
    remoteId: String?,
    video: Boolean = false,
): Boolean = when (line) {
    CommunicateLine.Sim -> {
        placeCall(context, choice = null, number = address)
        true
    }
    CommunicateLine.GoogleVoice -> {
        placeCall(context, choice = LineChoice.GoogleVoice, number = address)
        true
    }
    CommunicateLine.WhatsApp -> {
        val target = remoteId ?: address
        if (target.isBlank()) false else { whatsAppPlaceCall(target, video); true }
    }
    CommunicateLine.Signal -> placeSignalCallForLine(context, address, remoteId, video)
    // RCS is messaging-only in v1: no telephony or WebRTC call path.
    CommunicateLine.Rcs -> false
}

/** Whether [line] can place a call at all, so the UI can hide the affordance instead of failing. */
fun CommunicateRepository.canPlaceCall(line: CommunicateLine): Boolean = when (line) {
    CommunicateLine.Sim -> true
    CommunicateLine.GoogleVoice -> true
    CommunicateLine.WhatsApp -> com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled
    CommunicateLine.Signal -> com.vayunmathur.communicate.data.signal.SignalFeature.enabled
    // RCS is messaging-only in v1.
    CommunicateLine.Rcs -> false
}

/**
 * Whether [line] can place a **video** call. Only the in-app WebRTC lines can; SIM and Google Voice hand
 * the call to Telecom, which carries audio only.
 */
fun CommunicateRepository.canPlaceVideoCall(line: CommunicateLine): Boolean = when (line) {
    CommunicateLine.WhatsApp -> com.vayunmathur.communicate.data.whatsapp.WhatsAppFeature.enabled
    CommunicateLine.Signal -> com.vayunmathur.communicate.data.signal.SignalFeature.enabled
    else -> false
}

/** Only Signal has group calling; it routes through the SFU rather than to individual peers. */
fun CommunicateRepository.canPlaceGroupCall(line: CommunicateLine): Boolean =
    line == CommunicateLine.Signal && com.vayunmathur.communicate.data.signal.SignalFeature.enabled
