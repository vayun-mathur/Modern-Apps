package com.vayunmathur.communicate.data

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.ShadowTelephonyManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * TelephonyManager shadow adding Android 12's `getPhoneAccountHandle()` so
 * `phoneAccountHandleForSub`'s primary resolution path can be asserted directly.
 */
@Implements(TelephonyManager::class)
class HandleAwareTelephonyManagerShadow : ShadowTelephonyManager() {
    private var configuredHandle: PhoneAccountHandle? = null

    fun setConfiguredPhoneAccountHandle(handle: PhoneAccountHandle?) {
        configuredHandle = handle
    }

    @Implementation
    fun getPhoneAccountHandle(): PhoneAccountHandle? = configuredHandle
}

/**
 * Unit tests for [phoneAccountHandleForSub] and SIM-line selection in [placeCall] (issue #1052).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [HandleAwareTelephonyManagerShadow::class])
class PhoneAccountHandleResolutionTest {
    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    private val pstnComponent =
        ComponentName(
            "com.android.phone",
            "com.android.services.telephony.TelephonyConnectionService",
        )

    @BeforeTest
    fun setUp() {
        shadowOf(context).grantPermissions(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
        )
    }

    @AfterTest
    fun tearDown() {
        val tm = context.getSystemService(TelephonyManager::class.java)!!
        val shadow = Shadow.extract<HandleAwareTelephonyManagerShadow>(tm)
        shadow.setConfiguredPhoneAccountHandle(null)
    }

    private fun handle(id: String): PhoneAccountHandle = PhoneAccountHandle(pstnComponent, id)

    private fun registerCallCapable(
        handle: PhoneAccountHandle,
        label: String,
        address: String? = null,
    ) {
        val telecom = context.getSystemService(TelecomManager::class.java)!!
        val builder =
            PhoneAccount
                .builder(handle, label)
                .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER or PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION)
                .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
        if (address != null) {
            builder.setAddress(Uri.fromParts(PhoneAccount.SCHEME_TEL, address, null))
        }
        telecom.registerPhoneAccount(builder.build())
        shadowOf(telecom).enablePhoneAccount(handle, true)
    }

    private fun subInfo(
        subId: Int,
        slot: Int,
        display: String,
        iccId: String? = null,
        number: String? = null,
    ): SubscriptionInfo =
        ShadowSubscriptionManager.SubscriptionInfoBuilder
            .newBuilder()
            .setId(subId)
            .setSimSlotIndex(slot)
            .setDisplayName(display)
            .apply { iccId?.let { setIccId(it) } }
            .apply { number?.let { setNumber(it) } }
            .buildSubscriptionInfo()

    @Test
    fun `resolves via TelephonyManager createForSubscriptionId phoneAccountHandle first`() {
        val maHandle = handle("8901111111111111111F")
        val mintHandle = handle("8901222222222222222F")
        registerCallCapable(maHandle, "MA Project")
        registerCallCapable(mintHandle, "Mint")

        val baseTm = context.getSystemService(TelephonyManager::class.java)!!
        val scopedMintTm = Shadow.newInstanceOf(TelephonyManager::class.java)
        val scopedShadow = Shadow.extract<HandleAwareTelephonyManagerShadow>(scopedMintTm)
        scopedShadow.setConfiguredPhoneAccountHandle(mintHandle)
        shadowOf(baseTm).setTelephonyManagerForSubscriptionId(2, scopedMintTm)

        val resolved = with(CommunicateRepository) { phoneAccountHandleForSub(context, 2) }
        assertEquals(mintHandle, resolved)
    }

    @Test
    fun `returns direct TelephonyManager handle even when callCapablePhoneAccounts is empty`() {
        val mintHandle = handle("8901222222222222222F")
        val baseTm = context.getSystemService(TelephonyManager::class.java)!!
        val scopedMintTm = Shadow.newInstanceOf(TelephonyManager::class.java)
        val scopedShadow = Shadow.extract<HandleAwareTelephonyManagerShadow>(scopedMintTm)
        scopedShadow.setConfiguredPhoneAccountHandle(mintHandle)
        shadowOf(baseTm).setTelephonyManagerForSubscriptionId(5, scopedMintTm)

        val resolved = with(CommunicateRepository) { phoneAccountHandleForSub(context, 5) }
        assertEquals(mintHandle, resolved)
    }

    @Test
    fun `falls back to ICCID match when TelephonyManager returns no handle`() {
        val maHandle = handle("8901111111111111111f")
        val mintHandle = handle("8901222222222222222F")
        registerCallCapable(maHandle, "MA Project")
        registerCallCapable(mintHandle, "Mint")

        val sm = context.getSystemService(SubscriptionManager::class.java)!!
        shadowOf(sm).setActiveSubscriptionInfoList(
            listOf(
                subInfo(subId = 1, slot = 0, display = "MA Project", iccId = "8901111111111111111F"),
                subInfo(subId = 2, slot = 1, display = "Mint", iccId = "  8901222222222222222f  "),
            ),
        )

        assertEquals(maHandle, with(CommunicateRepository) { phoneAccountHandleForSub(context, 1) })
        assertEquals(mintHandle, with(CommunicateRepository) { phoneAccountHandleForSub(context, 2) })
    }

    @Test
    fun `falls back to subscriptionId string match when ICCID is absent`() {
        val handleSub7 = handle("7")
        val handleSub8 = handle("8")
        registerCallCapable(handleSub7, "SIM 1")
        registerCallCapable(handleSub8, "SIM 2")

        val sm = context.getSystemService(SubscriptionManager::class.java)!!
        shadowOf(sm).setActiveSubscriptionInfoList(
            listOf(
                subInfo(subId = 7, slot = 0, display = "SIM 1"),
                subInfo(subId = 8, slot = 1, display = "SIM 2"),
            ),
        )

        assertEquals(handleSub8, with(CommunicateRepository) { phoneAccountHandleForSub(context, 8) })
    }

    @Test
    fun `falls back to normalized phone number digits match on PhoneAccount address`() {
        val opaqueHandle1 = handle("opaque-slot-a")
        val opaqueHandle2 = handle("opaque-slot-b")
        registerCallCapable(opaqueHandle1, "Work", address = "+1 (212) 555-0100")
        registerCallCapable(opaqueHandle2, "Mint", address = "415-555-0199")

        val sm = context.getSystemService(SubscriptionManager::class.java)!!
        shadowOf(sm).setReadPhoneNumbersPermission(true)
        shadowOf(sm).setPhoneNumber(2, "+14155550199")
        shadowOf(sm).setActiveSubscriptionInfoList(
            listOf(
                subInfo(subId = 1, slot = 0, display = "Work", number = "+12125550100"),
                subInfo(subId = 2, slot = 1, display = "Mint", number = "+14155550199"),
            ),
        )

        assertEquals(opaqueHandle2, with(CommunicateRepository) { phoneAccountHandleForSub(context, 2) })
    }

    @Test
    fun `returns null on invalid subscription id, missing permission, or unmatched sub`() {
        val someHandle = handle("8901999999999999999F")
        registerCallCapable(someHandle, "Other")

        assertNull(with(CommunicateRepository) { phoneAccountHandleForSub(context, -1) })
        assertNull(with(CommunicateRepository) { phoneAccountHandleForSub(context, 99) })

        shadowOf(context).denyPermissions(Manifest.permission.READ_PHONE_STATE)
        assertNull(with(CommunicateRepository) { phoneAccountHandleForSub(context, 1) })
    }

    @Test
    fun `placeCall passes selected SIM PhoneAccountHandle instead of default outgoing account`() {
        val maHandle = handle("8901111111111111111F")
        val mintHandle = handle("8901222222222222222F")
        registerCallCapable(maHandle, "MA Project")
        registerCallCapable(mintHandle, "Mint")

        val telecom = context.getSystemService(TelecomManager::class.java)!!
        shadowOf(telecom).setDefaultOutgoingPhoneAccount(PhoneAccount.SCHEME_TEL, maHandle)

        val sm = context.getSystemService(SubscriptionManager::class.java)!!
        shadowOf(sm).setActiveSubscriptionInfoList(
            listOf(
                subInfo(subId = 1, slot = 0, display = "MA Project", iccId = "8901111111111111111F"),
                subInfo(subId = 2, slot = 1, display = "Mint", iccId = "8901222222222222222F"),
            ),
        )

        CommunicateRepository.placeCall(context, LineChoice.Sim(2, "Mint"), "+14155550102")

        val outgoing = shadowOf(telecom).allOutgoingCalls
        assertEquals(1, outgoing.size)
        val placedHandle =
            outgoing.single().extras.getParcelable(
                TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE,
                PhoneAccountHandle::class.java,
            )
        assertEquals(mintHandle, placedHandle)
        assertEquals(mintHandle, outgoing.single().phoneAccount)
    }
}
