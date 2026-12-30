package com.vayunmathur.communicate.data

import android.Manifest
import android.app.Application
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSubscriptionManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice-4 coverage for SIM enumeration ([SimManager]).
 *
 * Robolectric (permission grant/deny + subscription shadow): pins the
 * no-permission empty fallback, the single/multi-SIM line choices, the
 * display-name/carrier/fallback label chain, and the subscription lookup —
 * the logic that decides which SIM line a message or call goes out on.
 */
@RunWith(RobolectricTestRunner::class)
class SimManagerSlice4Test {
    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun grantPhoneState() {
        shadowOf(context).grantPermissions(Manifest.permission.READ_PHONE_STATE)
    }

    private fun denyPhoneState() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_PHONE_STATE)
    }

    private fun subManager(): SubscriptionManager = context.getSystemService(SubscriptionManager::class.java)!!

    private fun setSubs(vararg infos: SubscriptionInfo) {
        shadowOf(subManager()).setActiveSubscriptionInfoList(infos.toList())
    }

    private fun info(
        subId: Int,
        slot: Int,
        display: String?,
        carrier: String?,
        number: String? = null,
        iccId: String? = null,
        opportunistic: Boolean = false,
    ): SubscriptionInfo =
        ShadowSubscriptionManager.SubscriptionInfoBuilder
            .newBuilder()
            .setId(subId)
            .setSimSlotIndex(slot)
            .apply { display?.let { setDisplayName(it) } }
            .apply { carrier?.let { setCarrierName(it) } }
            .apply { number?.let { setNumber(it) } }
            .apply { iccId?.let { setIccId(it) } }
            .setIsOpportunistic(opportunistic)
            .buildSubscriptionInfo()

    @Test
    fun `no permission yields no sims and default line choice`() {
        denyPhoneState()
        assertTrue(SimManager.activeSims(context).isEmpty())
        val choices = SimManager.simLineChoices(context)
        assertEquals(1, choices.size)
        assertEquals(SimManager.defaultSmsSubscriptionId(), choices.single().subscriptionId)
        assertNull(SimManager.labelForSubscription(context, 1))
        assertNull(SimManager.labelForSubscription(context, null))
    }

    @Test
    fun `empty subscription list falls back to the default line`() {
        grantPhoneState()
        setSubs()
        assertTrue(SimManager.activeSims(context).isEmpty())
        assertEquals(1, SimManager.simLineChoices(context).size)
    }

    @Test
    fun `single sim keeps its name`() {
        grantPhoneState()
        setSubs(info(subId = 7, slot = 0, display = "Personal", carrier = "Carrier"))
        val sims = SimManager.activeSims(context)
        assertEquals(listOf(CommunicateSim(7, 0, "Personal")), sims)
        val choices = SimManager.simLineChoices(context)
        assertEquals(1, choices.size)
        assertEquals(LineChoice.Sim(7, "Personal"), choices.single())
        assertEquals("Personal", SimManager.labelForSubscription(context, 7))
    }

    @Test
    fun `blank display falls back to carrier then slot label`() {
        grantPhoneState()
        setSubs(
            info(subId = 1, slot = 0, display = "  ", carrier = "CarrierA"),
            info(subId = 2, slot = 1, display = null, carrier = ""),
        )
        val sims = SimManager.activeSims(context)
        assertEquals("CarrierA", sims[0].displayName)
        assertEquals("SIM 2", sims[1].displayName)
        // Multiple SIMs: one choice each.
        assertEquals(2, SimManager.simLineChoices(context).size)
        assertEquals("CarrierA", SimManager.labelForSubscription(context, 1))
        assertNull(SimManager.labelForSubscription(context, 999))
    }

    @Test
    fun `default sms id never throws`() {
        grantPhoneState()
        SimManager.defaultSmsSubscriptionId()
    }

    @Test
    fun `data-only no-number sim is hidden from line choices while kept for history labels`() {
        grantPhoneState()
        shadowOf(subManager()).setReadPhoneNumbersPermission(true)
        shadowOf(subManager()).setPhoneNumber(1, "+14155550199")
        shadowOf(subManager()).setPhoneNumber(2, "")
        setSubs(
            info(subId = 1, slot = 0, display = "Mint", carrier = "Mint", number = "+14155550199"),
            info(subId = 2, slot = 1, display = "MA Project", carrier = "MA Project", number = ""),
        )

        val sims = SimManager.activeSims(context)
        assertEquals(2, sims.size)
        assertEquals("+14155550199", sims[0].phoneNumber)
        assertNull(sims[1].phoneNumber)

        // Outgoing line choices omit the data-only / no-number eSIM.
        val choices = SimManager.simLineChoices(context)
        assertEquals(listOf(LineChoice.Sim(1, "Mint")), choices)

        // Historical call/message labeling still resolves both active SIMs.
        assertEquals("Mint", SimManager.labelForSubscription(context, 1))
        assertEquals("MA Project", SimManager.labelForSubscription(context, 2))
    }

    @Test
    fun `opportunistic data eSIM is filtered out when a regular SIM exists`() {
        grantPhoneState()
        shadowOf(subManager()).setReadPhoneNumbersPermission(true)
        shadowOf(subManager()).setPhoneNumber(1, "+14155550199")
        shadowOf(subManager()).setPhoneNumber(2, "+14155550200")
        setSubs(
            info(subId = 1, slot = 0, display = "Mint", carrier = "Mint", number = "+14155550199"),
            info(
                subId = 2,
                slot = 1,
                display = "Data eSIM",
                carrier = "Data",
                number = "+14155550200",
                opportunistic = true,
            ),
        )

        val choices = SimManager.simLineChoices(context)
        assertEquals(listOf(LineChoice.Sim(1, "Mint")), choices)
    }

    @Test
    fun `filterSelectableSims falls back when carrier leaves EF_MSISDN blank on all SIMs`() {
        val blankSim1 = CommunicateSim(1, 0, "CarrierA", phoneNumber = null, isOpportunistic = false)
        val blankSim2 = CommunicateSim(2, 1, "CarrierB", phoneNumber = "  ", isOpportunistic = false)
        val oppSim = CommunicateSim(3, 2, "Data eSIM", phoneNumber = null, isOpportunistic = true)

        assertEquals(emptyList(), SimManager.filterSelectableSims(emptyList()))
        // Blank numbers on all regular SIMs: keep regular SIMs, still drop opportunistic eSIM.
        assertEquals(
            listOf(blankSim1, blankSim2),
            SimManager.filterSelectableSims(listOf(blankSim1, blankSim2, oppSim)),
        )
        // Only opportunistic SIMs exist: never drop calling completely.
        assertEquals(listOf(oppSim), SimManager.filterSelectableSims(listOf(oppSim)))
        // Both numbered voice SIMs stay selectable.
        val numbered1 = blankSim1.copy(phoneNumber = "+14155550101")
        val numbered2 = blankSim2.copy(phoneNumber = "+14155550102")
        assertEquals(
            listOf(numbered1, numbered2),
            SimManager.filterSelectableSims(listOf(numbered1, numbered2, oppSim)),
        )
    }

    @Test
    fun `missing phone-number permission degrades safely and keeps active SIMs`() {
        grantPhoneState()
        shadowOf(subManager()).setReadPhoneNumbersPermission(false)
        setSubs(
            info(subId = 1, slot = 0, display = "Mint", carrier = "Mint", number = null),
        )

        val choices = SimManager.simLineChoices(context)
        assertEquals(listOf(LineChoice.Sim(1, "Mint")), choices)
    }
}
