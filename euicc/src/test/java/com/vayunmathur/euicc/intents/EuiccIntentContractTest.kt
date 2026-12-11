package com.vayunmathur.euicc.intents

import android.content.Intent
import android.net.Uri
import com.vayunmathur.euicc.Route
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class EuiccIntentContractTest {
    @Test fun `accepts canonical https universal link with valid activation code`() {
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse(
                    "https://esimsetup.android.com/esim_qrcode_provisioning" +
                        "?carddata=LPA:1\$smdp.example.com\$MATCH-123",
                ),
            )
        assertEquals(
            EuiccIntentContract.AddEsimRequest.Download("LPA:1\$smdp.example.com\$MATCH-123"),
            EuiccIntentContract.parseAddEsimIntent(intent),
        )
    }

    @Test fun `accepts valid lpa opaque deep link with optional port and cc flag`() {
        val intent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("lpa:1\$smdp.example.com:8443\$MATCH-1\$\$1"),
            )
        assertEquals(
            EuiccIntentContract.AddEsimRequest.Download("1\$smdp.example.com:8443\$MATCH-1\$\$1"),
            EuiccIntentContract.parseAddEsimIntent(intent),
        )
    }

    @Test fun `rejects foreign host wrong path and non-https universal links`() {
        val cases =
            listOf(
                "https://evil.example.com/esim_qrcode_provisioning?carddata=LPA:1\$smdp.example.com\$MATCH-1",
                "https://esimsetup.android.com/other?carddata=LPA:1\$smdp.example.com\$MATCH-1",
                "http://esimsetup.android.com/esim_qrcode_provisioning?carddata=LPA:1\$smdp.example.com\$MATCH-1",
                "mailto:user@example.com",
            )
        for (url in cases) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            assertEquals(EuiccIntentContract.AddEsimRequest.OpenChooser, EuiccIntentContract.parseAddEsimIntent(intent))
        }
    }

    @Test fun `rejects non-view action missing data and malformed activation codes`() {
        assertEquals(EuiccIntentContract.AddEsimRequest.OpenChooser, EuiccIntentContract.parseAddEsimIntent(null))
        assertEquals(EuiccIntentContract.AddEsimRequest.OpenChooser, EuiccIntentContract.parseAddEsimIntent(Intent()))
        val wrongAction =
            Intent(
                Intent.ACTION_MAIN,
                Uri.parse("lpa:1\$smdp.example.com\$MATCH-1"),
            )
        assertEquals(
            EuiccIntentContract.AddEsimRequest.OpenChooser,
            EuiccIntentContract.parseAddEsimIntent(wrongAction),
        )

        val badLpaUris =
            listOf(
                "lpa:garbage",
                "lpa:2\$smdp.example.com\$MATCH-1",
                "lpa:1\$localhost\$MATCH-1",
                "lpa:1\$smdp.example.com:0\$MATCH-1",
                "lpa:1\$smdp.example.com:99999\$MATCH-1",
                "lpa:1\$smdp..example.com\$MATCH-1",
                "lpa:1\$smdp.example.com\$BAD_ID!",
                "lpa:1\$smdp.example.com\$MATCH-1\$\$2",
            )
        for (raw in badLpaUris) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            assertEquals(
                EuiccIntentContract.AddEsimRequest.OpenChooser,
                EuiccIntentContract.parseAddEsimIntent(intent),
                "expected rejection for $raw",
            )
        }
    }

    @Test fun `rejects oversized and control-character activation codes`() {
        val huge = "LPA:1\$smdp.example.com\$" + "A".repeat(EuiccIntentContract.MAX_ACTIVATION_CODE_LENGTH)
        assertNull(EuiccIntentContract.sanitizeActivationCode(huge))
        assertFalse(EuiccIntentContract.isValidExternalActivationCode(huge))

        val withNewline = "LPA:1\$smdp.example.com\$MATCH\n1"
        assertNull(EuiccIntentContract.sanitizeActivationCode(withNewline))
        assertFalse(EuiccIntentContract.isValidExternalActivationCode(withNewline))
    }

    @Test fun `lui intent parser always lands safely on home`() {
        assertEquals(Route.Home, EuiccIntentContract.parseLuiIntent(null))
        assertEquals(
            Route.Home,
            EuiccIntentContract.parseLuiIntent(Intent("android.service.euicc.action.MANAGE_EMBEDDED_SUBSCRIPTIONS")),
        )
        assertEquals(
            Route.Home,
            EuiccIntentContract.parseLuiIntent(Intent("android.service.euicc.action.PROVISION_EMBEDDED_SUBSCRIPTION")),
        )
        assertEquals(Route.Home, EuiccIntentContract.parseLuiIntent(Intent("com.example.UNKNOWN")))
    }

    @Test fun `iccid and nickname sanitizers enforce bounds and characters`() {
        assertEquals("8901000001AB", EuiccIntentContract.sanitizeIccid("  8901000001AB  "))
        assertNull(EuiccIntentContract.sanitizeIccid(""))
        assertNull(EuiccIntentContract.sanitizeIccid("   "))
        assertNull(EuiccIntentContract.sanitizeIccid("8901-BAD!"))
        assertNull(EuiccIntentContract.sanitizeIccid("0".repeat(EuiccIntentContract.MAX_ICCID_LENGTH + 1)))

        assertEquals("Work SIM", EuiccIntentContract.sanitizeNickname("  Work\n SIM\u0000 "))
        val longName = "X".repeat(EuiccIntentContract.MAX_NICKNAME_LENGTH + 20)
        assertEquals(EuiccIntentContract.MAX_NICKNAME_LENGTH, EuiccIntentContract.sanitizeNickname(longName).length)
        assertTrue(EuiccIntentContract.sanitizeNickname(null).isEmpty())
    }
}
