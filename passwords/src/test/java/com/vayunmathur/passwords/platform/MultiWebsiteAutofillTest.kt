package com.vayunmathur.passwords.platform

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.ViewStructure
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.room3.Room
import com.vayunmathur.library.biometric.BiometricDatabaseHelper
import com.vayunmathur.library.util.DatabaseHelper
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordDatabase
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.ui.AutofillAuthActivity
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * End-to-end multi-website autofill coverage backed by a real in-memory Room [PasswordDatabase],
 * [PasswordRepository], [VaultSession], [PasswordAutofillService], and [AutofillAuthActivity].
 *
 * Exercises 25+ real-world website login form patterns (GitHub, Google, Amazon, Reddit, HN,
 * Netflix, Disney+, Wikipedia, Proton, Fastmail, Stripe, Cloudflare, Apple, Microsoft, Discord,
 * X, LinkedIn, Stack Overflow, NYTimes, numeric bank PIN, SPA placeholder-only, unnamed preceding
 * text input, multi-form disambiguation, search-bar exclusion) plus the full locked -> biometric
 * unlock -> decrypted fill / cancel / multi-account / locked-save lifecycle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MultiWebsiteAutofillTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var db: PasswordDatabase
    private lateinit var repo: PasswordRepository
    private lateinit var service: PasswordAutofillService

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        AutofillPendingSaveStore.clearForTest()
        AutofillAuthActivity.testBiometricUnlocker = null
        PasswordRepository.resetTestInstance()
        db =
            Room
                .inMemoryDatabaseBuilder(app, PasswordDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        repo = PasswordRepository.createForTest(app, db)
        PasswordRepository.setTestInstance(repo)
        service = Robolectric.buildService(PasswordAutofillService::class.java).create().get()
    }

    @After fun tearDown() {
        AutofillAuthActivity.testBiometricUnlocker = null
        AutofillPendingSaveStore.clearForTest()
        PasswordRepository.resetTestInstance()
        VaultSession.resetForTest()
        db.close()
    }

    // ---- Reflective AssistStructure / HTML ViewNode assembly ----

    private fun <T> construct(
        className: String,
        types: List<Class<*>>,
        args: List<Any?>,
    ): T {
        val ctor = Class.forName(className).getDeclaredConstructor(*types.toTypedArray())
        ctor.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return ctor.newInstance(*args.toTypedArray()) as T
    }

    private fun setField(
        target: Any,
        name: String,
        value: Any?,
    ) {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private fun getField(
        target: Any,
        name: String,
    ): Any? {
        val field = target.javaClass.getDeclaredField(name)
        field.isAccessible = true
        return field.get(target)
    }

    private fun autofillId(id: Int): AutofillId =
        construct(
            "android.view.autofill.AutofillId",
            listOf(Integer.TYPE),
            listOf(id),
        )

    private fun htmlInfo(
        tag: String,
        vararg attrs: Pair<String, String>,
    ): ViewStructure.HtmlInfo =
        object : ViewStructure.HtmlInfo() {
            override fun getTag(): String = tag

            override fun getAttributes(): List<android.util.Pair<String, String>> =
                attrs.map { (k, v) -> android.util.Pair(k, v) }
        }

    private fun viewNode(
        id: Int,
        htmlTag: String? = null,
        htmlAttrs: List<Pair<String, String>> = emptyList(),
        hints: Array<String>? = null,
        idEntry: String? = null,
        hint: String? = null,
        inputType: Int = 0,
        text: String? = null,
        webDomain: String? = null,
        webScheme: String? = null,
        focused: Boolean = false,
        children: List<Any> = emptyList(),
    ): Any {
        val node: Any = construct("android.app.assist.AssistStructure\$ViewNode", emptyList(), emptyList())
        setField(node, "mAutofillId", autofillId(id))
        if (htmlTag != null) setField(node, "mHtmlInfo", htmlInfo(htmlTag, *htmlAttrs.toTypedArray()))
        if (hints != null) setField(node, "mAutofillHints", hints)
        if (idEntry != null) setField(node, "mIdEntry", idEntry)
        if (hint != null) setField(node, "mHint", hint)
        setField(node, "mInputType", inputType)
        if (text != null) setField(node, "mAutofillValue", AutofillValue.forText(text))
        if (webDomain != null) setField(node, "mWebDomain", webDomain)
        if (webScheme != null) setField(node, "mWebScheme", webScheme)
        if (focused) {
            val focusedFlag =
                node.javaClass
                    .getDeclaredField(
                        "FLAGS_FOCUSED",
                    ).apply { isAccessible = true }
                    .getInt(null)
            setField(node, "mFlags", focusedFlag)
            assertTrue((node as AssistStructure.ViewNode).isFocused, "ViewNode.isFocused flag must be active")
        }
        val nodeArray =
            java.lang.reflect.Array
                .newInstance(node.javaClass, children.size)
        children.forEachIndexed { i, child ->
            java.lang.reflect.Array
                .set(nodeArray, i, child)
        }
        setField(node, "mChildren", nodeArray)
        return node
    }

    private fun htmlInput(
        id: Int,
        vararg attrs: Pair<String, String>,
        hints: Array<String>? = null,
        inputType: Int = 0,
        text: String? = null,
        focused: Boolean = false,
    ): Any =
        viewNode(
            id = id,
            htmlTag = "input",
            htmlAttrs = attrs.toList(),
            hints = hints,
            inputType = inputType,
            text = text,
            focused = focused,
        )

    private fun webPageContext(
        domain: String,
        children: List<Any>,
        browserPkg: String = "com.vayunmathur.web",
    ): FillContext {
        val root =
            viewNode(
                id = 1,
                htmlTag = "html",
                webDomain = domain,
                webScheme = "https",
                children = children,
            )
        val window: Any = construct("android.app.assist.AssistStructure\$WindowNode", emptyList(), emptyList())
        setField(window, "mRoot", root)
        val structure: AssistStructure = construct("android.app.assist.AssistStructure", emptyList(), emptyList())
        setField(structure, "mWindowNodes", arrayListOf(window))
        setField(structure, "mActivityComponent", ComponentName(browserPkg, "MainActivity"))
        return construct(
            "android.service.autofill.FillContext",
            listOf(Integer.TYPE, AssistStructure::class.java, AutofillId::class.java),
            listOf(1, structure, autofillId(1)),
        )
    }

    private class CallbackLog {
        val calls = mutableListOf<Pair<String, Any?>>()

        fun proxy(interfaceName: String): Any {
            val iface = Class.forName(interfaceName)
            return Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, args ->
                calls += method.name to args?.firstOrNull()
                null
            }
        }
    }

    private fun fillCallback(log: CallbackLog): FillCallback =
        construct(
            "android.service.autofill.FillCallback",
            listOf(Class.forName("android.service.autofill.IFillCallback"), Integer.TYPE),
            listOf(log.proxy("android.service.autofill.IFillCallback"), 1),
        )

    private fun saveCallback(log: CallbackLog): SaveCallback =
        construct(
            "android.service.autofill.SaveCallback",
            listOf(Class.forName("android.service.autofill.ISaveCallback")),
            listOf(log.proxy("android.service.autofill.ISaveCallback")),
        )

    private fun fillRequest(contexts: List<FillContext>): FillRequest =
        construct(
            "android.service.autofill.FillRequest",
            listOf(
                Integer.TYPE,
                List::class.java,
                List::class.java,
                Bundle::class.java,
                Integer.TYPE,
                Class.forName("android.view.inputmethod.InlineSuggestionsRequest"),
                IntentSender::class.java,
            ),
            listOf(1, contexts, emptyList<String>(), Bundle(), 0, null, null),
        )

    private fun saveRequest(contexts: List<FillContext>): SaveRequest =
        construct(
            "android.service.autofill.SaveRequest",
            listOf(ArrayList::class.java, Bundle::class.java, ArrayList::class.java),
            listOf(ArrayList(contexts), null, null),
        )

    private fun requestFill(context: FillContext): FillResponse? {
        val log = CallbackLog()
        service.onFillRequest(fillRequest(listOf(context)), CancellationSignal(), fillCallback(log))
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && log.calls.isEmpty()) {
            Thread.sleep(10)
        }
        assertEquals(1, log.calls.size, "Expected single FillCallback invocation, got ${log.calls}")
        assertEquals("onSuccess", log.calls.single().first)
        return log.calls.single().second as FillResponse?
    }

    @Suppress("UNCHECKED_CAST")
    private fun datasetsOf(response: FillResponse): List<Dataset> {
        val method = FillResponse::class.java.getDeclaredMethod("getDatasets")
        method.isAccessible = true
        return (method.invoke(response) as? List<Dataset>).orEmpty()
    }

    @Suppress("UNCHECKED_CAST")
    private fun datasetValues(dataset: Dataset): Map<AutofillId, String> {
        val ids = (getField(dataset, "mFieldIds") as? List<AutofillId>).orEmpty()
        val vals = (getField(dataset, "mFieldValues") as? List<AutofillValue?>).orEmpty()
        return ids.zip(vals).associate { (id, v) -> id to (v?.textValue?.toString().orEmpty()) }
    }

    private fun seedCredential(
        name: String,
        site: String,
        username: String = "",
        email: String = "",
        password: String,
        syncId: String,
    ) = runBlocking {
        repo.upsertPasswordRaw(
            Password(
                name = name,
                username = username,
                email = email,
                password = password,
                websites = listOf(site),
                syncId = syncId,
                updatedAt = 1_700_000_000_000L,
            ),
        )
    }

    private fun configureBiometricKeyForTest() {
        // Seed BiometricDatabaseHelper's metadata marker (db_auth_key + IV) in FakeAndroidKeyStore.
        val bio = BiometricDatabaseHelper(app)
        bio.generateKey()
        app
            .getSharedPreferences("secure_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("passphrase_iv", "AAAAAAAAAAAAAAAA")
            .putString("encrypted_passphrase", "BBBBBBBBBBBBBBBBBBBBBBBB")
            .commit()
        assertTrue(VaultSession.isBiometricKeyConfigured(app))
        // Crucially, the legacy non-auth mirror MUST stay absent.
        assertFalse(DatabaseHelper(app).isKeyGenerated())
    }

    private fun launchAuthActivityAndAwait(intent: Intent): AutofillAuthActivity {
        val controller = Robolectric.buildActivity(AutofillAuthActivity::class.java, intent)
        controller.create()
        val activity = controller.get()
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !activity.isFinishing) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(activity.isFinishing, "AutofillAuthActivity should finish after completing flow")
        return activity
    }

    // ---- 20+ Real-World Websites Matrix ----

    private data class SiteCase(
        val label: String,
        val storedSite: String,
        val pageDomain: String,
        val username: String,
        val email: String,
        val password: String,
        val expectedUserId: Int?,
        val expectedPassId: Int?,
        val formChildren: List<Any>,
    )

    @Test fun autofillMatchesAndFillsTwentyTwoRealWorldWebsitesWhenUnlocked() {
        VaultSession.unlockFromPassphrase("multi-site-passphrase")

        val cases =
            listOf(
                SiteCase(
                    label = "GitHub",
                    storedSite = "github.com",
                    pageDomain = "github.com",
                    username = "octocat",
                    email = "",
                    password = "gh-pw-01",
                    expectedUserId = 101,
                    expectedPassId = 102,
                    formChildren =
                        listOf(
                            htmlInput(
                                101,
                                "type" to "text",
                                "name" to "login",
                                "id" to "login_field",
                                "autocomplete" to "username",
                            ),
                            htmlInput(
                                102,
                                "type" to "password",
                                "name" to "password",
                                "id" to "password",
                                "autocomplete" to "current-password",
                            ),
                        ),
                ),
                SiteCase(
                    label = "Google Step 1 (email only)",
                    storedSite = "google.com",
                    pageDomain = "accounts.google.com",
                    username = "",
                    email = "alice@gmail.com",
                    password = "goog-pw-02",
                    expectedUserId = 201,
                    expectedPassId = null,
                    formChildren =
                        listOf(
                            htmlInput(201, "type" to "email", "name" to "identifier", "id" to "identifierId"),
                        ),
                ),
                SiteCase(
                    label = "Google Step 2 (password only)",
                    storedSite = "google.com",
                    pageDomain = "accounts.google.com",
                    username = "",
                    email = "alice@gmail.com",
                    password = "goog-pw-02",
                    expectedUserId = null,
                    expectedPassId = 202,
                    formChildren =
                        listOf(
                            htmlInput(202, "type" to "password", "name" to "Passwd"),
                        ),
                ),
                SiteCase(
                    label = "Amazon Step 1",
                    storedSite = "amazon.com",
                    pageDomain = "signin.amazon.com",
                    username = "",
                    email = "shopper@example.com",
                    password = "amz-pw-04",
                    expectedUserId = 301,
                    expectedPassId = null,
                    formChildren =
                        listOf(
                            htmlInput(301, "type" to "email", "id" to "ap_email"),
                        ),
                ),
                SiteCase(
                    label = "Amazon Step 2",
                    storedSite = "amazon.com",
                    pageDomain = "signin.amazon.com",
                    username = "",
                    email = "shopper@example.com",
                    password = "amz-pw-04",
                    expectedUserId = null,
                    expectedPassId = 302,
                    formChildren =
                        listOf(
                            htmlInput(302, "type" to "password", "id" to "ap_password"),
                        ),
                ),
                SiteCase(
                    label = "Reddit",
                    storedSite = "reddit.com",
                    pageDomain = "www.reddit.com",
                    username = "spez_fan",
                    email = "",
                    password = "red-pw-05",
                    expectedUserId = 401,
                    expectedPassId = 402,
                    formChildren =
                        listOf(
                            htmlInput(401, "type" to "text", "name" to "username", "id" to "login-username"),
                            htmlInput(402, "type" to "password", "name" to "password", "id" to "login-password"),
                        ),
                ),
                SiteCase(
                    label = "Hacker News",
                    storedSite = "news.ycombinator.com",
                    pageDomain = "news.ycombinator.com",
                    username = "pg_reader",
                    email = "",
                    password = "hn-pw-06",
                    expectedUserId = 501,
                    expectedPassId = 502,
                    formChildren =
                        listOf(
                            htmlInput(501, "type" to "text", "name" to "acct"),
                            htmlInput(502, "type" to "password", "name" to "pw"),
                        ),
                ),
                SiteCase(
                    label = "Netflix",
                    storedSite = "netflix.com",
                    pageDomain = "www.netflix.com",
                    username = "",
                    email = "viewer@example.com",
                    password = "nf-pw-07",
                    expectedUserId = 601,
                    expectedPassId = 602,
                    formChildren =
                        listOf(
                            htmlInput(601, "type" to "text", "name" to "userLoginId", "id" to "id_userLoginId"),
                            htmlInput(602, "type" to "password", "name" to "password", "id" to "id_password"),
                        ),
                ),
                SiteCase(
                    label = "Disney+ Step 1 (aria-label email)",
                    storedSite = "disneyplus.com",
                    pageDomain = "www.disneyplus.com",
                    username = "",
                    email = "mickey@example.com",
                    password = "dp-pw-08",
                    expectedUserId = 701,
                    expectedPassId = null,
                    formChildren =
                        listOf(
                            htmlInput(701, "type" to "text", "aria-label" to "Email"),
                        ),
                ),
                SiteCase(
                    label = "Disney+ Step 2 (aria-label password)",
                    storedSite = "disneyplus.com",
                    pageDomain = "www.disneyplus.com",
                    username = "",
                    email = "mickey@example.com",
                    password = "dp-pw-08",
                    expectedUserId = null,
                    expectedPassId = 702,
                    formChildren =
                        listOf(
                            htmlInput(702, "type" to "text", "aria-label" to "Password"),
                        ),
                ),
                SiteCase(
                    label = "Wikipedia",
                    storedSite = "wikipedia.org",
                    pageDomain = "en.wikipedia.org",
                    username = "WikiEditor",
                    email = "",
                    password = "wp-pw-09",
                    expectedUserId = 801,
                    expectedPassId = 802,
                    formChildren =
                        listOf(
                            htmlInput(801, "type" to "text", "name" to "wpName", "id" to "wpName1"),
                            htmlInput(802, "type" to "password", "name" to "wpPassword", "id" to "wpPassword1"),
                        ),
                ),
                SiteCase(
                    label = "Proton",
                    storedSite = "proton.me",
                    pageDomain = "account.proton.me",
                    username = "alice.proton",
                    email = "",
                    password = "pr-pw-10",
                    expectedUserId = 901,
                    expectedPassId = 902,
                    formChildren =
                        listOf(
                            htmlInput(901, "type" to "text", "id" to "username", "autocomplete" to "username"),
                            htmlInput(
                                902,
                                "type" to "password",
                                "id" to "password",
                                "autocomplete" to "current-password",
                            ),
                        ),
                ),
                SiteCase(
                    label = "Fastmail",
                    storedSite = "fastmail.com",
                    pageDomain = "app.fastmail.com",
                    username = "",
                    email = "alice@fastmail.com",
                    password = "fm-pw-11",
                    expectedUserId = 1001,
                    expectedPassId = 1002,
                    formChildren =
                        listOf(
                            htmlInput(1001, "type" to "text", "autocomplete" to "section-login username"),
                            htmlInput(1002, "type" to "password", "autocomplete" to "section-login current-password"),
                        ),
                ),
                SiteCase(
                    label = "Stripe",
                    storedSite = "stripe.com",
                    pageDomain = "dashboard.stripe.com",
                    username = "",
                    email = "billing@company.example",
                    password = "st-pw-12",
                    expectedUserId = 1101,
                    expectedPassId = 1102,
                    formChildren =
                        listOf(
                            htmlInput(1101, "type" to "email", "name" to "email"),
                            htmlInput(1102, "type" to "password", "name" to "password"),
                        ),
                ),
                SiteCase(
                    label = "Cloudflare",
                    storedSite = "cloudflare.com",
                    pageDomain = "dash.cloudflare.com",
                    username = "",
                    email = "ops@company.example",
                    password = "cf-pw-13",
                    expectedUserId = 1201,
                    expectedPassId = 1202,
                    formChildren =
                        listOf(
                            htmlInput(1201, "type" to "text", "name" to "email", "placeholder" to "Email"),
                            htmlInput(1202, "type" to "password", "name" to "password"),
                        ),
                ),
                SiteCase(
                    label = "Apple",
                    storedSite = "apple.com",
                    pageDomain = "idmsa.apple.com",
                    username = "",
                    email = "user@icloud.example",
                    password = "ap-pw-14",
                    expectedUserId = 1301,
                    expectedPassId = 1302,
                    formChildren =
                        listOf(
                            htmlInput(1301, "type" to "text", "id" to "account_name_text_field"),
                            htmlInput(1302, "type" to "password", "id" to "password_text_field"),
                        ),
                ),
                SiteCase(
                    label = "Microsoft",
                    storedSite = "live.com",
                    pageDomain = "login.live.com",
                    username = "",
                    email = "msuser@outlook.example",
                    password = "ms-pw-15",
                    expectedUserId = 1401,
                    expectedPassId = 1402,
                    formChildren =
                        listOf(
                            htmlInput(1401, "type" to "email", "name" to "loginfmt"),
                            htmlInput(1402, "type" to "password", "name" to "passwd"),
                        ),
                ),
                SiteCase(
                    label = "Discord",
                    storedSite = "discord.com",
                    pageDomain = "discord.com",
                    username = "",
                    email = "gamer@example.com",
                    password = "dc-pw-16",
                    expectedUserId = 1501,
                    expectedPassId = 1502,
                    formChildren =
                        listOf(
                            htmlInput(
                                1501,
                                "type" to "text",
                                "name" to "email",
                                "aria-label" to "Email or Phone Number",
                            ),
                            htmlInput(1502, "type" to "password", "name" to "password"),
                        ),
                ),
                SiteCase(
                    label = "X/Twitter",
                    storedSite = "x.com",
                    pageDomain = "x.com",
                    username = "@handle",
                    email = "",
                    password = "xt-pw-17",
                    expectedUserId = 1601,
                    expectedPassId = 1602,
                    formChildren =
                        listOf(
                            htmlInput(1601, "type" to "text", "name" to "text", "autocomplete" to "username"),
                            htmlInput(
                                1602,
                                "type" to "password",
                                "name" to "password",
                                "autocomplete" to "current-password",
                            ),
                        ),
                ),
                SiteCase(
                    label = "LinkedIn",
                    storedSite = "linkedin.com",
                    pageDomain = "www.linkedin.com",
                    username = "",
                    email = "pro@example.com",
                    password = "li-pw-18",
                    expectedUserId = 1701,
                    expectedPassId = 1702,
                    formChildren =
                        listOf(
                            htmlInput(1701, "type" to "text", "name" to "session_key", "id" to "username"),
                            htmlInput(1702, "type" to "password", "name" to "session_password", "id" to "password"),
                        ),
                ),
                SiteCase(
                    label = "Stack Overflow",
                    storedSite = "stackoverflow.com",
                    pageDomain = "stackoverflow.com",
                    username = "",
                    email = "dev@example.com",
                    password = "so-pw-19",
                    expectedUserId = 1801,
                    expectedPassId = 1802,
                    formChildren =
                        listOf(
                            htmlInput(1801, "type" to "email", "id" to "email", "name" to "email"),
                            htmlInput(1802, "type" to "password", "id" to "password", "name" to "password"),
                        ),
                ),
                SiteCase(
                    label = "NYTimes",
                    storedSite = "nytimes.com",
                    pageDomain = "myaccount.nytimes.com",
                    username = "",
                    email = "reader@example.com",
                    password = "ny-pw-20",
                    expectedUserId = 1901,
                    expectedPassId = 1902,
                    formChildren =
                        listOf(
                            htmlInput(1901, "type" to "text", "name" to "email"),
                            htmlInput(1902, "type" to "password", "name" to "password"),
                        ),
                ),
                SiteCase(
                    label = "Bank Numeric PIN",
                    storedSite = "secure.mybank.example",
                    pageDomain = "secure.mybank.example",
                    username = "99887766",
                    email = "",
                    password = "432198",
                    expectedUserId = 2001,
                    expectedPassId = 2002,
                    formChildren =
                        listOf(
                            htmlInput(2001, "type" to "text", "name" to "member_id"),
                            htmlInput(
                                2002,
                                "type" to "password",
                                "inputmode" to "numeric",
                                "name" to "pin",
                                inputType = 0x12,
                            ),
                        ),
                ),
                SiteCase(
                    label = "SPA Placeholder-Only",
                    storedSite = "spa-app.example",
                    pageDomain = "spa-app.example",
                    username = "spa_user",
                    email = "",
                    password = "spa-pw-22",
                    expectedUserId = 2101,
                    expectedPassId = 2102,
                    formChildren =
                        listOf(
                            htmlInput(2101, "type" to "text", "placeholder" to "Username"),
                            htmlInput(2102, "type" to "password", "placeholder" to "Password"),
                        ),
                ),
                SiteCase(
                    label = "Unnamed preceding text input",
                    storedSite = "legacy-portal.example",
                    pageDomain = "legacy-portal.example",
                    username = "legacy_acct",
                    email = "",
                    password = "leg-pw-23",
                    expectedUserId = 2201,
                    expectedPassId = 2202,
                    formChildren =
                        listOf(
                            htmlInput(2201, "type" to "text"),
                            htmlInput(2202, "type" to "password"),
                        ),
                ),
            )

        // Seed unique stored sites once so multi-step domains share one credential row.
        val seededSites = mutableSetOf<String>()
        cases.forEachIndexed { idx, c ->
            if (seededSites.add(c.storedSite)) {
                seedCredential(
                    name = c.label,
                    site = c.storedSite,
                    username = c.username,
                    email = c.email,
                    password = c.password,
                    syncId = "sync-site-$idx",
                )
            }
        }

        for (c in cases) {
            val ctx = webPageContext(c.pageDomain, c.formChildren)
            val response = requestFill(ctx)
            assertNotNull(response, "${c.label}: expected FillResponse")
            val datasets = datasetsOf(response)
            assertEquals(1, datasets.size, "${c.label}: expected 1 dataset")
            val values = datasetValues(datasets.single())
            val expectedIdentity = c.username.ifBlank { c.email }
            if (c.expectedUserId != null) {
                assertEquals(
                    expectedIdentity,
                    values[autofillId(c.expectedUserId)],
                    "${c.label}: username mismatch",
                )
            }
            if (c.expectedPassId != null) {
                assertEquals(
                    c.password,
                    values[autofillId(c.expectedPassId)],
                    "${c.label}: password mismatch",
                )
            }
        }
    }

    @Test fun multiFormPageDisambiguatesFocusedLoginFormOverSearchAndNewsletter() {
        VaultSession.unlockFromPassphrase("multi-form-passphrase")
        seedCredential(
            name = "Portal",
            site = "portal.example",
            username = "real_login_user",
            password = "real_login_pw",
            syncId = "sync-portal",
        )

        val searchInput = htmlInput(301, "type" to "search", "name" to "q", "placeholder" to "Search site")
        val newsletterForm =
            viewNode(
                id = 310,
                htmlTag = "form",
                htmlAttrs = listOf("id" to "newsletter"),
                children =
                    listOf(
                        htmlInput(
                            311,
                            "type" to "email",
                            "name" to "email",
                            "placeholder" to "Subscribe to newsletter",
                        ),
                    ),
            )
        val loginForm =
            viewNode(
                id = 320,
                htmlTag = "form",
                htmlAttrs = listOf("id" to "login"),
                children =
                    listOf(
                        htmlInput(321, "type" to "text", "name" to "user"),
                        htmlInput(322, "type" to "password", "name" to "pass", focused = true),
                    ),
            )
        val page = webPageContext("portal.example", listOf(searchInput, newsletterForm, loginForm))
        val response = requestFill(page)
        assertNotNull(response)
        val values = datasetValues(datasetsOf(response).single())
        assertNull(values[autofillId(301)], "Search bar must never be filled")
        assertNull(values[autofillId(311)], "Newsletter box must never be filled")
        assertEquals("real_login_user", values[autofillId(321)])
        assertEquals("real_login_pw", values[autofillId(322)])
    }

    @Test fun pureSearchBarPageReturnsNullWithNoSpuriousAutofill() {
        VaultSession.unlockFromPassphrase("search-only-passphrase")
        seedCredential(
            name = "Example",
            site = "example.com",
            username = "alice",
            password = "pw",
            syncId = "sync-ex",
        )

        val page =
            webPageContext(
                "example.com",
                listOf(
                    htmlInput(401, "type" to "search", "name" to "q", "placeholder" to "Search"),
                    htmlInput(402, "type" to "hidden", "name" to "csrf"),
                    htmlInput(403, "type" to "submit", "value" to "Go"),
                ),
            )
        assertNull(requestFill(page))
    }

    private fun githubLoginPage(
        userId: Int,
        passId: Int,
    ): FillContext =
        webPageContext(
            "github.com",
            listOf(
                htmlInput(userId, "type" to "text", "name" to "login", "autocomplete" to "username"),
                htmlInput(passId, "type" to "password", "name" to "password", "autocomplete" to "current-password"),
            ),
        )

    private fun captureLaunchedAuthIntent(authSender: IntentSender): Intent {
        authSender.sendIntent(app, 0, null, null, null)
        val launchedIntent = shadowOf(app).nextStartedActivity
        assertNotNull(launchedIntent)
        assertEquals(AutofillAuthActivity::class.java.name, launchedIntent.component?.className)
        assertEquals(AutofillAuthActivity.FLOW_FILL, launchedIntent.getStringExtra(AutofillAuthActivity.EXTRA_FLOW))
        return launchedIntent
    }

    private fun assertBiometricFailureKeepsVaultLocked(
        launchedIntent: Intent,
        failureMessage: String? = null,
    ) {
        AutofillAuthActivity.testBiometricUnlocker = { _, _, onFailure -> onFailure(failureMessage) }
        val canceledActivity = launchAuthActivityAndAwait(Intent(launchedIntent))
        assertEquals(Activity.RESULT_CANCELED, shadowOf(canceledActivity).resultCode)
        assertNull(shadowOf(canceledActivity).resultIntent)
        assertFalse(VaultSession.isUnlocked, "Vault must remain locked after biometric cancel")
    }

    @Test fun fullLockedToBiometricUnlockToDecryptedDatasetFlowAndCancelPath() =
        runBlocking {
            configureBiometricKeyForTest()
            val vaultPassphrase = "hardware-biometric-secret-999"

            // Seed encrypted credential while temporarily unlocked, then lock the vault.
            VaultSession.unlockFromPassphrase(vaultPassphrase)
            val seededEntryId =
                seedCredential(
                    name = "GitHub",
                    site = "github.com",
                    username = "octocat",
                    password = "top-secret-gh-password",
                    syncId = "sync-gh-locked",
                )
            VaultSession.lock()
            assertFalse(VaultSession.isUnlocked)

            // Step 1: Single-match locked onFillRequest emits Dataset-level auth with ZERO plaintext values.
            val lockedResponse = requestFill(githubLoginPage(userId = 501, passId = 502))
            assertNotNull(lockedResponse, "Locked vault with matching index entry must return FillResponse")
            assertNull(
                getField(lockedResponse, "mAuthentication"),
                "Single-match locked response must use Dataset-level auth, not response-level auth",
            )
            val lockedDataset = datasetsOf(lockedResponse).single()
            val authSender = getField(lockedDataset, "mAuthentication") as? IntentSender
            assertNotNull(authSender, "Locked dataset must carry an authentication IntentSender")
            @Suppress("UNCHECKED_CAST")
            assertEquals(
                listOf(autofillId(501), autofillId(502)),
                getField(lockedDataset, "mFieldIds") as List<AutofillId>,
            )
            @Suppress("UNCHECKED_CAST")
            val lockedFieldValues = (getField(lockedDataset, "mFieldValues") as? List<AutofillValue?>).orEmpty()
            assertTrue(lockedFieldValues.all { it == null }, "Locked dataset must carry zero plaintext values")

            val launchedIntent = captureLaunchedAuthIntent(authSender)
            assertEquals(
                AutofillAuthActivity.AUTH_TARGET_DATASET,
                launchedIntent.getStringExtra(AutofillAuthActivity.EXTRA_AUTH_TARGET),
            )
            assertEquals(seededEntryId, launchedIntent.getLongExtra(AutofillAuthActivity.EXTRA_ENTRY_ID, -1L))
            assertFalse(launchedIntent.extras.toString().contains("top-secret-gh-password"))

            // Step 2: Biometric cancellation -> RESULT_CANCELED, zero extras, vault stays locked.
            assertBiometricFailureKeepsVaultLocked(launchedIntent, failureMessage = null)

            // Step 3: Biometric success -> VaultSession unlocks, returns decrypted single Dataset.
            AutofillAuthActivity.testBiometricUnlocker = { _, onSuccess, _ -> onSuccess(vaultPassphrase) }
            val unlockedActivity = launchAuthActivityAndAwait(Intent(launchedIntent))
            assertTrue(VaultSession.isUnlocked)
            assertEquals(Activity.RESULT_OK, shadowOf(unlockedActivity).resultCode)
            val resultIntent = shadowOf(unlockedActivity).resultIntent!!
            assertNull(
                resultIntent.getParcelableExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, FillResponse::class.java),
            )
            val resultDataset =
                resultIntent.getParcelableExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, Dataset::class.java)
            assertNotNull(resultDataset, "Dataset-level auth should return a decrypted Dataset")
            val filledValues = datasetValues(resultDataset)
            assertEquals("octocat", filledValues[autofillId(501)])
            assertEquals("top-secret-gh-password", filledValues[autofillId(502)])
            assertFalse(DatabaseHelper(app).isKeyGenerated())
        }

    @Test fun lockedAuthWithMultipleAccountsReturnsFillResponseWithAllMatchingDatasets() =
        runBlocking {
            configureBiometricKeyForTest()
            val vaultPassphrase = "multi-account-passphrase"

            VaultSession.unlockFromPassphrase(vaultPassphrase)
            seedCredential(
                "GitHub Work",
                "github.com",
                username = "work_user",
                password = "work_password",
                syncId = "sync-gh-1",
            )
            seedCredential(
                "GitHub Personal",
                "github.com",
                username = "personal_user",
                password = "personal_password",
                syncId = "sync-gh-2",
            )
            VaultSession.lock()

            val lockedResponse = requestFill(githubLoginPage(userId = 601, passId = 602))
            assertNotNull(lockedResponse, "Multi-match locked vault must return auth FillResponse")
            assertTrue(datasetsOf(lockedResponse).isEmpty(), "Response-level auth must carry empty datasets")
            val authSender = getField(lockedResponse, "mAuthentication") as? IntentSender
            assertNotNull(authSender, "Multi-match locked response must carry response-level authentication")
            val launchedIntent = captureLaunchedAuthIntent(authSender)
            assertEquals(
                AutofillAuthActivity.AUTH_TARGET_RESPONSE,
                launchedIntent.getStringExtra(AutofillAuthActivity.EXTRA_AUTH_TARGET),
            )
            assertFalse(launchedIntent.hasExtra(AutofillAuthActivity.EXTRA_ENTRY_ID))
            assertFalse(launchedIntent.extras.toString().contains("work_password"))
            assertFalse(launchedIntent.extras.toString().contains("personal_password"))

            // Biometric failure on multi-match path -> RESULT_CANCELED, zero extras, vault stays locked.
            assertBiometricFailureKeepsVaultLocked(launchedIntent, failureMessage = "Biometric failed")

            // Biometric success -> FillResponse containing all matching decrypted Datasets.
            AutofillAuthActivity.testBiometricUnlocker = { _, onSuccess, _ -> onSuccess(vaultPassphrase) }
            val activity = launchAuthActivityAndAwait(Intent(launchedIntent))
            assertTrue(VaultSession.isUnlocked)
            assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
            val multiResponse =
                shadowOf(activity).resultIntent!!.getParcelableExtra(
                    AutofillManager.EXTRA_AUTHENTICATION_RESULT,
                    FillResponse::class.java,
                )
            assertNotNull(multiResponse, "Multiple matches should return a FillResponse")
            val datasets = datasetsOf(multiResponse)
            assertEquals(2, datasets.size)
            assertEquals(
                setOf("work_user", "personal_user"),
                datasets.map { datasetValues(it)[autofillId(601)] }.toSet(),
            )
            assertEquals(
                setOf("work_password", "personal_password"),
                datasets.map { datasetValues(it)[autofillId(602)] }.toSet(),
            )
        }

    @Test fun responseLevelAuthStillReturnsFillResponseWhenOnlyOneEntryRemainsAtUnlock() =
        runBlocking {
            configureBiometricKeyForTest()
            val vaultPassphrase = "response-single-remaining-passphrase"

            VaultSession.unlockFromPassphrase(vaultPassphrase)
            seedCredential(
                "GitHub Remaining",
                "github.com",
                username = "remaining_user",
                password = "remaining_password",
                syncId = "sync-gh-rem-1",
            )
            seedCredential(
                "GitHub Deleted Before Unlock",
                "github.com",
                username = "deleted_user",
                password = "deleted_password",
                syncId = "sync-gh-rem-2",
            )
            VaultSession.lock()

            val lockedResponse = requestFill(githubLoginPage(userId = 651, passId = 652))!!
            assertTrue(datasetsOf(lockedResponse).isEmpty())
            val launchedIntent = captureLaunchedAuthIntent(getField(lockedResponse, "mAuthentication") as IntentSender)
            assertEquals(
                AutofillAuthActivity.AUTH_TARGET_RESPONSE,
                launchedIntent.getStringExtra(AutofillAuthActivity.EXTRA_AUTH_TARGET),
            )

            // Remove one matching entry before biometric unlock completes so only 1 remains.
            repo.deletePasswordBySyncId("sync-gh-rem-2")
            assertFalse(VaultSession.isUnlocked)

            AutofillAuthActivity.testBiometricUnlocker = { _, onSuccess, _ -> onSuccess(vaultPassphrase) }
            val activity = launchAuthActivityAndAwait(Intent(launchedIntent))
            assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
            val resultIntent = shadowOf(activity).resultIntent!!
            assertNull(
                resultIntent.getParcelableExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, Dataset::class.java),
            )
            val response =
                resultIntent.getParcelableExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, FillResponse::class.java)
            assertNotNull(response, "Response-level auth must return a FillResponse even with 1 match")
            val values = datasetValues(datasetsOf(response).single())
            assertEquals("remaining_user", values[autofillId(651)])
            assertEquals("remaining_password", values[autofillId(652)])
        }

    @Test fun lockedSaveFlowUsesOpaqueTokenAndPersistsEncryptedRowAfterBiometricUnlock() =
        runBlocking {
            configureBiometricKeyForTest()
            val vaultPassphrase = "save-flow-passphrase"
            assertFalse(VaultSession.isUnlocked)

            val savePage =
                webPageContext(
                    "newsite.example",
                    listOf(
                        htmlInput(701, "type" to "email", "name" to "email", text = "newuser@example.com"),
                        htmlInput(702, "type" to "password", "name" to "password", text = "fresh-secret-pw"),
                    ),
                )
            val log = CallbackLog()
            service.onSaveRequest(saveRequest(listOf(savePage)), saveCallback(log))
            assertEquals(1, log.calls.size)
            assertEquals("onSuccess", log.calls.single().first)
            val saveSender = log.calls.single().second as? IntentSender
            assertNotNull(saveSender, "Locked save with configured biometric key must return IntentSender")

            saveSender.sendIntent(app, 0, null, null, null)
            val saveIntent = shadowOf(app).nextStartedActivity!!
            assertEquals(AutofillAuthActivity::class.java.name, saveIntent.component?.className)
            assertEquals(AutofillAuthActivity.FLOW_SAVE, saveIntent.getStringExtra(AutofillAuthActivity.EXTRA_FLOW))
            // Plaintext password MUST NEVER appear in Intent extras!
            assertFalse(saveIntent.extras.toString().contains("fresh-secret-pw"))
            assertFalse(saveIntent.extras.toString().contains("newuser@example.com"))

            AutofillAuthActivity.testBiometricUnlocker = { _, onSuccess, _ -> onSuccess(vaultPassphrase) }
            val activity = launchAuthActivityAndAwait(saveIntent)
            assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)

            // Verify encrypted row persisted in SQLite and decrypts cleanly via PasswordRepository.
            val rawRow = db.passwordDao().getAll().single()
            assertTrue(rawRow.password.startsWith("v1:"))
            assertFalse(rawRow.password.contains("fresh-secret-pw"))

            val decrypted = repo.getAllPasswords().single()
            assertEquals("newuser@example.com", decrypted.email)
            assertEquals("fresh-secret-pw", decrypted.password)
            assertEquals(listOf("newsite.example"), decrypted.websites)
        }
}
