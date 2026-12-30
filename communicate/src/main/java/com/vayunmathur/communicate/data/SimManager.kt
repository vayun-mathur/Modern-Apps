package com.vayunmathur.communicate.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log

/** A physical SIM subscription available for texting/calling. */
data class CommunicateSim(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayName: String,
    val phoneNumber: String? = null,
    val isOpportunistic: Boolean = false,
)

/**
 * Enumerates the device's active SIM subscriptions so the app can offer per-SIM texting/calling
 * (like the system dialer/messages) and label call/message history by SIM.
 *
 * Reads require READ_PHONE_STATE; when it isn't granted we fall back to a single default SIM
 * choice so the app still works on the primary line.
 */
object SimManager {
    fun activeSims(context: Context): List<CommunicateSim> {
        if (!context.hasPhoneStatePermission()) return emptyList()
        // The service lookup itself can throw where no telephony stack exists
        // (Layoutlib screenshot renders have no subscription service) — treat
        // that like zero SIMs rather than crashing composition.
        val sm =
            runCatching { context.getSystemService(SubscriptionManager::class.java) }
                .getOrNull() ?: return emptyList()
        return try {
            sm.activeSubscriptionInfoList
                ?.map { info ->
                    CommunicateSim(
                        subscriptionId = info.subscriptionId,
                        slotIndex = info.simSlotIndex,
                        displayName =
                            info.displayName?.toString()?.takeIf { it.isNotBlank() }
                                ?: info.carrierName?.toString()?.takeIf { it.isNotBlank() }
                                ?: "SIM ${info.simSlotIndex + 1}",
                        phoneNumber = subscriptionPhoneNumber(sm, info),
                        isOpportunistic = runCatching { info.isOpportunistic }.getOrDefault(false),
                    )
                }.orEmpty()
        } catch (error: SecurityException) {
            Log.status("SimManager", "Missing permission for active SIM enumeration", error)
            emptyList()
        } catch (expected: Exception) {
            Log.status("SimManager", "Failed to enumerate active SIMs", expected)
            emptyList()
        }
    }

    /**
     * Reads [info]'s phone number via [SubscriptionManager.getPhoneNumber] on API 33+ (covering
     * UICC, carrier, and IMS sources) with fallback to [SubscriptionInfo.getNumber]. Returns null
     * when blank or when the caller lacks permission to read phone numbers.
     */
    @SuppressLint("MissingPermission")
    internal fun subscriptionPhoneNumber(
        sm: SubscriptionManager,
        info: SubscriptionInfo,
    ): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val fromApi33 =
                try {
                    sm.getPhoneNumber(info.subscriptionId)
                } catch (error: SecurityException) {
                    Log.status("SimManager", "Cannot read phone number for sub ${info.subscriptionId}", error)
                    null
                } catch (expected: Exception) {
                    Log.status("SimManager", "Failed reading phone number for sub ${info.subscriptionId}", expected)
                    null
                }?.trim()?.takeIf { it.isNotEmpty() }
            if (fromApi33 != null) return fromApi33
        }
        @Suppress("DEPRECATION")
        return runCatching { info.number }
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * Filters [sims] to non-opportunistic subscriptions that report a phone number so data-only
     * eSIMs are hidden from outgoing line selection. Falls back to non-opportunistic SIMs (and
     * finally all [sims]) when no SIM reports a number (e.g. carriers that leave EF_MSISDN blank)
     * so calling is never lost.
     */
    internal fun filterSelectableSims(sims: List<CommunicateSim>): List<CommunicateSim> {
        if (sims.isEmpty()) return emptyList()
        val numbered = sims.filter { !it.isOpportunistic && !it.phoneNumber.isNullOrBlank() }
        if (numbered.isNotEmpty()) return numbered
        val nonOpportunistic = sims.filter { !it.isOpportunistic }
        if (nonOpportunistic.isNotEmpty()) return nonOpportunistic
        return sims
    }

    /** Selectable SIM lines. Falls back to a single default SIM when none can be enumerated. */
    fun simLineChoices(context: Context): List<LineChoice.Sim> {
        val sims = filterSelectableSims(activeSims(context))
        if (sims.isNotEmpty()) {
            return sims.map { sim -> LineChoice.Sim(sim.subscriptionId, sim.displayName) }
        }
        val defaultSub = defaultSmsSubscriptionId()
        return listOf(LineChoice.Sim(defaultSub, "SIM"))
    }

    fun labelForSubscription(
        context: Context,
        subscriptionId: Int?,
    ): String? {
        if (subscriptionId == null) return null
        return activeSims(context).firstOrNull { it.subscriptionId == subscriptionId }?.displayName
    }

    fun defaultSmsSubscriptionId(): Int =
        runCatching {
            SubscriptionManager.getDefaultSmsSubscriptionId()
        }.getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)

    private fun Context.hasPhoneStatePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
}
