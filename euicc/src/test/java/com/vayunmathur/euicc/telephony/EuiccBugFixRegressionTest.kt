package com.vayunmathur.euicc.telephony

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.euicc.EuiccNative
import com.vayunmathur.euicc.platform.AddEsimActivity
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.UiccCardInfoBuilder
import org.robolectric.shadows.UiccPortInfoBuilder
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [FakeEuiccTelephonyShadow::class])
class EuiccBugFixRegressionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @BeforeTest
    fun setUp() {
        FakeEuiccTelephonyShadow.reset()
        EuiccNative.activeChannel = null
        val port = UiccPortInfoBuilder.newBuilder().setPortIndex(0).setLogicalSlotIndex(0).setIsActive(true).build()
        val card = UiccCardInfoBuilder.newBuilder()
            .setIsEuicc(true).setCardId(1).setEid("89044000001234567890123456789012")
            .setSlotIndex(0).setPhysicalSlotIndex(0).setPorts(listOf(port)).build()
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        Shadows.shadowOf(tm).setUiccCardsInfo(listOf(card))
    }

    @Test
    fun `AddEsimActivity does not crash on non-lpa opaque URI`() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("mailto:user@example.com"))
        val activity = Robolectric.buildActivity(AddEsimActivity::class.java, intent).create().get()
        assertNotNull(activity)
    }

    @Test
    fun `transmit aborts on malformed hex status word instead of NumberFormatException`() {
        FakeEuiccTelephonyShadow.responses.add("ZZZZ")
        val mgr = EuiccChannelManager(ctx)
        assertFailsWith<EuiccException> {
            mgr.withIsdrChannel {
                EuiccNative.transmitApdu(byteArrayOf(0x80.toByte(), 0xE2.toByte(), 0x91.toByte(), 0x00, 0x00))
            }
        }
    }

    @Test
    fun `transmit caps infinite 6Cxx Le retry loop`() {
        FakeEuiccTelephonyShadow.defaultResponse = "6C10"
        val mgr = EuiccChannelManager(ctx)
        assertFailsWith<EuiccException> {
            mgr.withIsdrChannel {
                EuiccNative.transmitApdu(byteArrayOf(0x80.toByte(), 0xE2.toByte(), 0x91.toByte(), 0x00, 0x00))
            }
        }
    }
}
