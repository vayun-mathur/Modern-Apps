package com.vayunmathur.securemail

import com.vayunmathur.securemail.platform.IntentState

import android.content.Intent
import android.net.Uri
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * MainActivity's intent-to-route mapping, which had never run in a test:
 * SENDTO/SEND intents from other apps must land as a seeded composer
 * route, and plain launches must not invent one.
 */
@RunWith(RobolectricTestRunner::class)
class MainActivityIntentTest {

    @BeforeTest fun setUp() = FakeAndroidKeyStore.install()

    @AfterTest fun tearDown() {
        IntentState.navigationRoute = null
    }

    @Test fun `sendto intent becomes a composer route addressed to the recipient`() {
        IntentState.navigationRoute = null
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:ada@example.org")).apply {
            putExtra(Intent.EXTRA_SUBJECT, "Hello Ada")
            putExtra(Intent.EXTRA_TEXT, "Body text")
        }
        Robolectric.buildActivity(MainActivity::class.java, intent).create()
        assertEquals(
            Route.Composer(to = "ada@example.org", subject = "Hello Ada", body = "Body text"),
            IntentState.navigationRoute,
        )
    }

    @Test fun `send intent and plain launch map as documented`() {
        IntentState.navigationRoute = null
        val share = Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_TEXT, "shared words")
            type = "text/plain"
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, share)
        controller.create()
        assertEquals(
            Route.Composer(to = "", subject = "", body = "shared words"),
            IntentState.navigationRoute,
        )

        // A later plain intent replaces the pending route with nothing to do.
        IntentState.navigationRoute = null
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        assertNull(IntentState.navigationRoute)
        controller.destroy()
    }

    @Test fun `mailto query parameters populate cc subject and body`() {
        IntentState.navigationRoute = null
        val intent = Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("mailto:ada@example.org?subject=Hello%20World&body=Hi%20Ada&cc=bob@example.org"),
        )
        Robolectric.buildActivity(MainActivity::class.java, intent).create()
        assertEquals(
            Route.Composer(
                to = "ada@example.org",
                cc = "bob@example.org",
                subject = "Hello World",
                body = "Hi Ada",
            ),
            IntentState.navigationRoute,
        )
    }

    @Test fun `intent contract strips header injection and rejects private file uris`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val injected = Intent(
            Intent.ACTION_SENDTO,
            Uri.parse("mailto:ada@example.org?subject=Hi%0d%0aBcc:evil@x.org&body=ok%00body"),
        ).apply {
            putExtra(Intent.EXTRA_EMAIL, arrayOf("carol@example.org\r\nX-Evil: 1"))
        }
        val parsed = com.vayunmathur.securemail.intents.SecureMailIntentContract.parseMainIntent(injected)
        val composer = parsed as Route.Composer
        assertEquals("ada@example.org, carol@example.org  X-Evil: 1", composer.to)
        assertEquals("Hi  Bcc:evil@x.org", composer.subject)
        assertEquals("okbody", composer.body)

        val badScheme = Intent(Intent.ACTION_SENDTO, Uri.parse("file:///etc/passwd"))
        assertNull(com.vayunmathur.securemail.intents.SecureMailIntentContract.parseMainIntent(badScheme))

        val badWear = Intent(Intent.ACTION_MAIN).apply {
            putExtra(com.vayunmathur.library.wearlink.conduit.OpenOnPhoneContract.EXTRA_ENTITY_ID, "id\nwith\rctrl")
        }
        assertNull(com.vayunmathur.securemail.intents.SecureMailIntentContract.parseMainIntent(badWear))

        val privateFile = Uri.fromFile(java.io.File(ctx.filesDir, "secret.bin"))
        val ownProvider = Uri.parse("content://${ctx.packageName}.fileprovider/attachments/a.txt")
        val externalContent = Uri.parse("content://com.example.provider/doc/1")
        assertEquals(
            false,
            com.vayunmathur.securemail.intents.SecureMailIntentContract.isSafeExternalUri(ctx, privateFile),
        )
        assertEquals(
            false,
            com.vayunmathur.securemail.intents.SecureMailIntentContract.isSafeExternalUri(ctx, ownProvider),
        )
        assertEquals(
            true,
            com.vayunmathur.securemail.intents.SecureMailIntentContract.isSafeExternalUri(ctx, externalContent),
        )
    }
}
