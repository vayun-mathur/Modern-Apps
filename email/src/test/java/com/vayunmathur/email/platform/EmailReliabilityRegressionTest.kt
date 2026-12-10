package com.vayunmathur.email.platform

// FIXTURE RELATIVE-TIME EXCEPTION: OutlookOAuth token expiry checks compare against System.currentTimeMillis().

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.net.toUri
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.vayunmathur.email.MainActivity
import com.vayunmathur.email.Route
import com.vayunmathur.email.data.Attachment
import com.vayunmathur.email.data.CredentialCrypto
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailDatabase
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.OutlookOAuth
import com.vayunmathur.email.data.PROVIDER_OUTLOOK
import com.vayunmathur.email.data.detectUnsubscribe
import com.vayunmathur.email.imap.FakeImapServer
import com.vayunmathur.email.ui.MessageThreadScreen
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** Regression tests for OAuth refresh races, remote-image tracking leak, unified-inbox downloads, notifications, and mailto parsing. */
@RunWith(RobolectricTestRunner::class)
class EmailReliabilityRegressionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var db: EmailDatabase

    @BeforeTest
    fun setUp() {
        FakeAndroidKeyStore.install()
        FakeAndroidKeyStore.clear()
        try {
            WorkManager.initialize(context, Configuration.Builder().build())
        } catch (_: IllegalStateException) {
        }
        db = Room.inMemoryDatabaseBuilder(context, EmailDatabase::class.java)
            .allowMainThreadQueries().build()
        resetRepositorySingleton()
        com.vayunmathur.library.util.databases[EmailDatabase::class] = db
        IntentState.navigationRoute = null
    }

    @AfterTest
    fun tearDown() {
        OutlookOAuth.tokenEndpointOverride = null
        IntentState.navigationRoute = null
        com.vayunmathur.library.util.databases.remove(EmailDatabase::class)
        resetRepositorySingleton()
        db.close()
    }

    private fun resetRepositorySingleton() {
        val field = EmailRepository::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    @Test
    fun `freshAccessToken serializes concurrent refreshes and avoids stale-snapshot races`() = runBlocking {
        val hitCount = AtomicInteger(0)
        val serverSocket = ServerSocket(0)
        val serverThread = thread(isDaemon = true) {
            try {
                while (!serverSocket.isClosed) {
                    serverSocket.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        var contentLen = 0
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.lowercase().startsWith("content-length:")) {
                                contentLen = line.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) reader.read(CharArray(contentLen))
                        val n = hitCount.incrementAndGet()
                        Thread.sleep(80)
                        val body = """{"access_token":"fresh-$n","refresh_token":"rot-$n","expires_in":3600}"""
                        val out = socket.getOutputStream()
                        out.write(
                            ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray(),
                        )
                        out.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }
        try {
            OutlookOAuth.tokenEndpointOverride = "http://127.0.0.1:${serverSocket.localPort}/token"
            val staleAccount = EmailAccount(
                email = "race@outlook.com",
                provider = PROVIDER_OUTLOOK,
                authType = "oauth2",
                accessToken = "old",
                refreshToken = "r0",
                expiresAt = 1L,
            )
            db.accountDao().insertAccount(staleAccount)

            val tokens = (1..4).map {
                async { OutlookOAuth.freshAccessToken(context, staleAccount) }
            }.awaitAll()
            assertEquals(1, hitCount.get(), "concurrent refreshes must coalesce into one token exchange")
            assertEquals(listOf("fresh-1", "fresh-1", "fresh-1", "fresh-1"), tokens)

            // A later caller still holding the original stale snapshot must reuse Room's fresh token.
            assertEquals("fresh-1", OutlookOAuth.freshAccessToken(context, staleAccount))
            assertEquals(1, hitCount.get())
        } finally {
            serverSocket.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun `html message with cid reference still blocks remote images until user opts in`() {
        val msg = EmailMessage(
            accountEmail = "me@x.com",
            folderName = "INBOX",
            id = 99L,
            subject = "Tracker with cid",
            from = "Tracker <t@x.com>",
            date = "Wed Nov 27 10:00",
            body = "<html><body><img src=\"cid:logo\"><img src=\"https://evil.example/pixel.gif\"></body></html>",
            isHtml = true,
            isRead = true,
        )
        val noop = object : MessageThreadActions {}
        composeRule.setContent { MessageThreadScreen(messages = listOf(msg), actions = noop) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Remote images blocked", substring = true).assertExists()

        val webViews = mutableListOf<WebView>()
        composeRule.runOnUiThread {
            val q = ArrayDeque<View>()
            q.add(composeRule.activity.findViewById(android.R.id.content))
            while (q.isNotEmpty()) {
                val v = q.removeFirst()
                if (v is WebView) webViews.add(v)
                if (v is ViewGroup) for (i in 0 until v.childCount) q.add(v.getChildAt(i))
            }
        }
        assertTrue(webViews.isNotEmpty())
        assertTrue(webViews.all { it.settings.blockNetworkImage }, "cid: must not disable remote image blocking")
    }

    @Test
    fun `downloadAttachment resolves account from attachment in unified inbox`() {
        val server = FakeImapServer()
        server.start()
        try {
            val (cipher, iv) = CredentialCrypto.encrypt("secret")
            runBlocking {
                db.accountDao().insertAccount(
                    EmailAccount(
                        email = "unified@x.com",
                        provider = "custom",
                        authType = "password",
                        passwordEncrypted = cipher,
                        passwordIv = iv,
                        imapHost = "127.0.0.1",
                        imapPort = server.port,
                        imapUseSsl = false,
                        smtpHost = "127.0.0.1",
                        smtpPort = 465,
                        smtpUseSsl = false,
                    ),
                )
            }
            val vm = EmailViewModel(context)
            // Switch to Unified Inbox (selectedAccountEmail == null).
            vm.selectAccount("")
            var done = false
            var errMsg: String? = null
            vm.downloadAttachment(
                Attachment("unified@x.com", "INBOX", 101L, "1", "a.bin", "application/octet-stream", 9L),
                onSuccess = { done = true },
                onError = { errMsg = it; done = true },
            )
            val deadline = System.currentTimeMillis() + 5_000L
            while (!done && System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                Thread.sleep(15)
            }
            assertTrue(done, "downloadAttachment never completed")
            assertTrue(
                errMsg?.contains("No account") != true,
                "unified inbox download must not fail with No account: $errMsg",
            )
            assertTrue(server.receivedCommands.any { it.contains("FETCH") }, server.receivedCommands.toString())
        } finally {
            server.close()
        }
    }

    @Test
    fun `notifications use distinct PendingIntents for same uid across accounts and strip html`() {
        val msgA = EmailMessage(
            accountEmail = "a@x.com",
            folderName = "INBOX",
            id = 42L,
            subject = "From A",
            from = "Alice <alice@x.com>",
            date = "d",
            dateMillis = 1_700_000_001_000L,
            body = "<html><head><style>body{color:red}</style></head><body><p>Hello A</p></body></html>",
            isHtml = true,
            threadId = "tA",
        )
        val msgB = msgA.copy(accountEmail = "b@x.com", subject = "From B", threadId = "tB")
        EmailNotifications.postForNewMessages(context, "a@x.com", listOf(msgA))
        EmailNotifications.postForNewMessages(context, "b@x.com", listOf(msgB))

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val children = Shadows.shadowOf(nm).allNotifications.filter {
            (it.flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0
        }
        assertEquals(2, children.size)
        val accounts = children.map { Shadows.shadowOf(it.contentIntent).savedIntent.getStringExtra("accountEmail") }
        assertEquals(setOf("a@x.com", "b@x.com"), accounts.toSet())
        assertNotEquals(
            Shadows.shadowOf(children[0].contentIntent).requestCode,
            Shadows.shadowOf(children[1].contentIntent).requestCode,
        )
        val bigText = children.first().extras.getCharSequence("android.bigText")?.toString() ?: ""
        assertTrue(!bigText.contains("<style>") && !bigText.contains("<html>"), bigText)
        assertTrue(bigText.contains("Hello A"), bigText)
    }

    @Test
    fun `mailto uri query parameters populate draft to subject and body`() {
        runBlocking { db.accountDao().insertAccount(EmailAccount(email = "me@x.com")) }
        val intent = Intent(
            Intent.ACTION_SENDTO,
            "mailto:alice@example.com?subject=Project%20Update&body=See%20notes".toUri(),
        ).apply {
            setClass(context, MainActivity::class.java)
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent)
        controller.create()
        val route = runBlocking {
            withTimeoutOrNull(5_000) {
                while (IntentState.navigationRoute == null) {
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    delay(20)
                }
                IntentState.navigationRoute
            }
        }
        val composer = route as? Route.Composer
        assertNotNull(composer?.draftId)
        val draft = runBlocking { db.outboxDao().getDraft(composer!!.draftId!!) }
        assertNotNull(draft)
        assertEquals("alice@example.com", draft.to)
        assertEquals("Project Update", draft.subject)
        assertEquals("See notes", draft.body)
        controller.destroy()
    }

    @Test
    fun `detectUnsubscribe rejects pseudo-http schemes`() {
        val msg = EmailMessage(
            accountEmail = "me@x.com",
            folderName = "INBOX",
            id = 1L,
            subject = "News",
            from = "n@x.com",
            date = "d",
            listUnsubscribe = "<httpfoo:evil>",
        )
        assertNull(msg.detectUnsubscribe())
    }
}
