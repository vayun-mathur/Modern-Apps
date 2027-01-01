package com.vayunmathur.globalesim.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.vayunmathur.globalesim.domain.ActiveNetworkInfo
import com.vayunmathur.globalesim.domain.CarrierRate
import com.vayunmathur.globalesim.domain.CountryRate
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.library.log.Log
import java.util.Locale

private const val TAG = "ActiveNetworkDetector"
private const val ISO2_LEN = 2
private const val MIN_ICCID_PREFIX_LEN = 18

/** Converts a network [RateDto] into a pure domain [CountryRate]. */
fun RateDto.toCountryRate(): CountryRate =
    CountryRate(
        countryCode = countryCode,
        countryName = countryName,
        pricePerGbUsdCents = pricePerGbUsdCents,
        networks = networks.map { CarrierRate(operator = it.operator, pricePerGbUsdCents = it.pricePerGbUsdCents) },
    )

/**
 * On-device cellular network detector backed by Android's [TelephonyManager]
 * and [SubscriptionManager].
 *
 * - Default data SIM detection requires zero runtime permissions.
 * - When optional `READ_PHONE_STATE` is granted, active subscriptions are
 *   inspected to find the embedded eSIM matching the user's provisioned ICCID
 *   (or Global eSIM carrier / sole embedded SIM) and queried via
 *   [TelephonyManager.createForSubscriptionId].
 * - Never logs ICCIDs or subscription identifiers.
 */
class ActiveNetworkDetector(
    private val context: Context,
    private val localeCountryProvider: () -> String? = { Locale.getDefault().country },
) {
    /** Detect the current cellular network, optionally targeting [provisionedIccid] on multi-SIM devices. */
    fun detect(provisionedIccid: String? = null): ActiveNetworkInfo {
        val fallbackCountry = cleanIso(localeCountryProvider())
        val telephony =
            safeTelephonyCall("getSystemService(TelephonyManager)") {
                context.getSystemService(TelephonyManager::class.java)
            } ?: return ActiveNetworkInfo(fallbackCountryIso = fallbackCountry)

        val hasPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) ==
                PackageManager.PERMISSION_GRANTED
        val activeModems = safeTelephonyCall("activeModemCount") { telephony.activeModemCount } ?: 1
        val defaultDataSubId =
            safeTelephonyCall("getDefaultDataSubscriptionId") {
                SubscriptionManager.getDefaultDataSubscriptionId()
            } ?: SubscriptionManager.INVALID_SUBSCRIPTION_ID

        if (hasPermission) {
            val subscriptionMatch =
                detectFromSubscriptions(
                    telephony = telephony,
                    provisionedIccid = provisionedIccid,
                    defaultDataSubId = defaultDataSubId,
                    activeModems = activeModems,
                    fallbackCountry = fallbackCountry,
                )
            if (subscriptionMatch != null) return subscriptionMatch
        }

        val dataTelephony = resolveDataTelephony(telephony, defaultDataSubId)
        val snapshot = readSnapshot(dataTelephony)
        return ActiveNetworkInfo(
            countryIso = snapshot.countryIso,
            operatorName = snapshot.operatorName,
            mccMnc = snapshot.mccMnc,
            isExactEsimMatch = false,
            isMultiSim = activeModems > 1,
            hasPhoneStatePermission = hasPermission,
            fallbackCountryIso = fallbackCountry,
        )
    }

    @SuppressLint("MissingPermission")
    private fun detectFromSubscriptions(
        telephony: TelephonyManager,
        provisionedIccid: String?,
        defaultDataSubId: Int,
        activeModems: Int,
        fallbackCountry: String?,
    ): ActiveNetworkInfo? {
        val subManager =
            safeTelephonyCall("getSystemService(SubscriptionManager)") {
                context.getSystemService(SubscriptionManager::class.java)
            } ?: return null
        val activeSubs =
            safeTelephonyCall("activeSubscriptionInfoList") {
                subManager.activeSubscriptionInfoList
            }.orEmpty()
        if (activeSubs.isEmpty()) return null

        val isMultiSim = activeSubs.size > 1 || activeModems > 1
        val matchedSub = selectEsimSubscription(activeSubs, provisionedIccid, defaultDataSubId) ?: return null
        val subTelephony =
            safeTelephonyCall("createForSubscriptionId") {
                telephony.createForSubscriptionId(matchedSub.subscriptionId)
            } ?: telephony
        val snapshot = readSnapshot(subTelephony)
        val countryIso = snapshot.countryIso ?: cleanIso(matchedSub.countryIso)
        val operatorName =
            snapshot.operatorName
                ?: matchedSub.carrierName
                    ?.toString()
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
        if (countryIso == null && operatorName == null) return null

        return ActiveNetworkInfo(
            countryIso = countryIso,
            operatorName = operatorName,
            mccMnc = snapshot.mccMnc,
            isExactEsimMatch = true,
            isMultiSim = isMultiSim,
            hasPhoneStatePermission = true,
            fallbackCountryIso = fallbackCountry,
        )
    }

    private fun selectEsimSubscription(
        activeSubs: List<SubscriptionInfo>,
        provisionedIccid: String?,
        defaultDataSubId: Int,
    ): SubscriptionInfo? {
        val targetIccid = normalizeIccid(provisionedIccid)
        if (targetIccid != null) {
            activeSubs.firstOrNull { iccidMatches(targetIccid, normalizeIccid(it.iccId)) }?.let { return it }
        }
        val embedded = activeSubs.filter { it.isEmbedded }
        if (embedded.isEmpty()) return null
        embedded.firstOrNull { isGlobalEsimLabel(it) }?.let { return it }
        if (embedded.size == 1) return embedded.first()
        return embedded.firstOrNull { it.subscriptionId == defaultDataSubId }
    }

    private fun resolveDataTelephony(
        telephony: TelephonyManager,
        defaultDataSubId: Int,
    ): TelephonyManager {
        if (defaultDataSubId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return telephony
        return safeTelephonyCall("createForSubscriptionId(defaultData)") {
            telephony.createForSubscriptionId(defaultDataSubId)
        } ?: telephony
    }

    private fun readSnapshot(telephony: TelephonyManager): TelephonySnapshot {
        val countryIso = cleanIso(safeTelephonyCall("networkCountryIso") { telephony.networkCountryIso })
        val operatorName =
            safeTelephonyCall("networkOperatorName") { telephony.networkOperatorName }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        val mccMnc =
            safeTelephonyCall("networkOperator") { telephony.networkOperator }
                ?.trim()
                ?.takeIf { it.length >= MIN_MCC_MNC_LEN && it.all(Char::isDigit) }
        return TelephonySnapshot(
            countryIso = countryIso,
            operatorName = operatorName,
            mccMnc = mccMnc,
        )
    }

    private inline fun <T> safeTelephonyCall(
        label: String,
        block: () -> T,
    ): T? =
        try {
            block()
        } catch (expected: SecurityException) {
            Log.debug(TAG, "$label denied: ${expected::class.simpleName}")
            null
        } catch (expected: IllegalStateException) {
            Log.debug(TAG, "$label unavailable: ${expected::class.simpleName}")
            null
        }

    private fun cleanIso(raw: String?): String? =
        raw?.trim()?.takeIf { it.length == ISO2_LEN && it.all(Char::isLetter) }?.uppercase(Locale.ROOT)

    private fun normalizeIccid(raw: String?): String? =
        raw?.filter(Char::isDigit)?.takeIf { it.length >= MIN_ICCID_PREFIX_LEN }

    private fun iccidMatches(
        a: String,
        b: String?,
    ): Boolean {
        if (b == null) return false
        if (a == b) return true
        // Some carriers omit the trailing Luhn check digit (19 vs 20 digits).
        return a.startsWith(b) || b.startsWith(a)
    }

    private fun isGlobalEsimLabel(sub: SubscriptionInfo): Boolean {
        val carrier =
            sub.carrierName
                ?.toString()
                .orEmpty()
                .lowercase(Locale.ROOT)
        val display =
            sub.displayName
                ?.toString()
                .orEmpty()
                .lowercase(Locale.ROOT)
        val combined = "$carrier $display"
        return combined.contains("global") || combined.contains("esim")
    }

    private data class TelephonySnapshot(
        val countryIso: String?,
        val operatorName: String?,
        val mccMnc: String?,
    )

    private companion object {
        const val MIN_MCC_MNC_LEN = 5
    }
}
