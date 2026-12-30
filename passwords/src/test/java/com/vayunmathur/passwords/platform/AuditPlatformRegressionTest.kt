package com.vayunmathur.passwords.platform

import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.service.autofill.FillContext
import android.service.autofill.SaveInfo
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.PasskeyDao
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordDao
import com.vayunmathur.passwords.sync.RelayPasswordProvider
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuditPlatformRegressionTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() = FakeAndroidKeyStore.install()

    // ---- RelayPasswordProvider targeted delete must never fall through to purge ----

    @Test fun relayProviderTargetedDeleteWithMissingArgsReturnsZeroWithoutPurging() {
        val provider =
            Robolectric
                .buildContentProvider(RelayPasswordProvider::class.java)
                .create(RelayPasswordProvider.AUTHORITY)
                .get()
        // If these fell through to purge (deleteAll*), they would touch Room/SQLCipher
        // and throw UnsatisfiedLinkError. Returning 0 proves no vault purge occurred.
        assertEquals(
            0,
            provider.delete(
                Uri.parse("content://${RelayPasswordProvider.AUTHORITY}/vault/v/passwords"),
                "syncId = ?",
                null,
            ),
        )
        assertEquals(
            0,
            provider.delete(
                Uri.parse("content://${RelayPasswordProvider.AUTHORITY}/vault/v/passwords"),
                "syncId = ?",
                emptyArray(),
            ),
        )
        assertEquals(
            0,
            provider.delete(
                Uri.parse("content://${RelayPasswordProvider.AUTHORITY}/vault/v/passkeys"),
                "syncId = ?",
                emptyArray(),
            ),
        )
        assertEquals(
            0,
            provider.delete(
                Uri.parse("content://${RelayPasswordProvider.AUTHORITY}/vault/v/snapshots"),
                "syncId = ?",
                emptyArray(),
            ),
        )
    }

    // ---- PasskeyEntries RP-ID origin check & allowedUserIds filter ----

    @Test fun passkeyEntriesRejectCrossOriginRpIdAndFilterPasswordAllowedUserIds() =
        runBlocking {
            val pk = Passkey(id = 1, rpId = "google.com", userName = "alice", credentialId = "cred-1", syncId = "pk-1")
            val alice = Password(id = 1, name = "A", username = "alice", password = "pw1", syncId = "pw-1")
            val bob =
                Password(
                    id = 2,
                    name = "B",
                    username = "",
                    email = "bob@example.com",
                    password = "pw2",
                    syncId = "pw-2",
                )

            val pkDao =
                object : PasskeyDao() {
                    override fun getAllFlow(): Flow<List<Passkey>> = flowOf(listOf(pk))

                    override suspend fun getAll(): List<Passkey> = listOf(pk)

                    override suspend fun getByRpId(rpId: String): List<Passkey> =
                        if (rpId ==
                            "google.com"
                        ) {
                            listOf(pk)
                        } else {
                            emptyList()
                        }

                    override suspend fun getByCredentialId(credentialId: String): Passkey? = null

                    override suspend fun getBySyncId(syncId: String): Passkey? = null

                    override suspend fun getUpdatedSince(since: Long): List<Passkey> = emptyList()

                    override suspend fun upsertRaw(passkey: Passkey): Long = passkey.id

                    override suspend fun delete(passkey: Passkey): Int = 0

                    override suspend fun deleteBySyncId(syncId: String): Int = 0

                    override suspend fun deleteAll() = Unit
                }
            val pwDao =
                object : PasswordDao() {
                    override suspend fun getAutofillIndex(): List<com.vayunmathur.passwords.data.AutofillIndexEntry> =
                        listOf(alice, bob).map {
                            com.vayunmathur.passwords.data
                                .AutofillIndexEntry(it.id, it.name, it.websites)
                        }

                    override fun getAllFlow(): Flow<List<Password>> = flowOf(listOf(alice, bob))

                    override suspend fun getAll(): List<Password> = listOf(alice, bob)

                    override fun getByIdFlow(id: Long): Flow<Password?> = flowOf(null)

                    override suspend fun getById(id: Long): Password? = null

                    override suspend fun getBySyncId(syncId: String): Password? = null

                    override suspend fun getUpdatedSince(since: Long): List<Password> = emptyList()

                    override suspend fun upsertRaw(value: Password): Long = value.id

                    override suspend fun delete(value: Password): Int = 0

                    override suspend fun deleteBySyncId(syncId: String): Int = 0

                    override suspend fun deleteAll() = Unit
                }

            // Cross-origin: browser origin is evil.com, request asks for google.com -> 0 entries.
            val crossOrigin =
                buildGetCredentialResponse(
                    ctx,
                    listOf(
                        BeginGetPublicKeyCredentialOption(
                            Bundle(),
                            "req-x",
                            """{"rpId":"google.com","challenge":"Y2g"}""",
                        ),
                    ),
                    pkDao,
                    pwDao,
                    fallbackRpId = "evil.com",
                )
            assertEquals(0, crossOrigin.credentialEntries.size)

            // Subdomain origin accounts.google.com requesting google.com -> allowed.
            val validSubdomain =
                buildGetCredentialResponse(
                    ctx,
                    listOf(
                        BeginGetPublicKeyCredentialOption(
                            Bundle(),
                            "req-ok",
                            """{"rpId":"google.com","challenge":"Y2g"}""",
                        ),
                    ),
                    pkDao,
                    pwDao,
                    fallbackRpId = "accounts.google.com",
                )
            assertEquals(1, validSubdomain.credentialEntries.size)

            // allowedUserIds filters password entries to matching identities only.
            val filtered =
                buildGetCredentialResponse(
                    ctx,
                    listOf(BeginGetPasswordOption(setOf("bob@example.com"), Bundle(), "req-pw")),
                    pkDao,
                    pwDao,
                )
            assertEquals(1, filtered.credentialEntries.size)
        }

    @Test fun rpIdOriginValidationParsesUrlOrigins() {
        assertTrue(PasskeyUtils.isValidRpIdForOrigin("example.com", "https://login.example.com:8443"))
        assertFalse(PasskeyUtils.isValidRpIdForOrigin("example.com", "https://evil.com"))
        assertFalse(PasskeyUtils.isValidRpIdForOrigin("www.example.com", "https://example.com"))
    }

    // ---- PasswordAutofillService field collision & duplicate SaveInfo guard ----

    @Test fun autofillParserDoesNotCollideUserPasswordFieldOrBlankDomain() {
        fun <T> construct(
            className: String,
            types: List<Class<*>>,
            args: List<Any?>,
        ): T {
            val ctor = Class.forName(className).getDeclaredConstructor(*types.toTypedArray())
            ctor.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            return ctor.newInstance(*args.toTypedArray()) as T
        }

        fun setField(
            target: Any,
            name: String,
            value: Any?,
        ) {
            val field = target.javaClass.getDeclaredField(name)
            field.isAccessible = true
            field.set(target, value)
        }

        fun autofillId(id: Int): AutofillId =
            construct(
                "android.view.autofill.AutofillId",
                listOf(Integer.TYPE),
                listOf(id),
            )

        fun viewNode(
            id: Int,
            idEntry: String? = null,
            inputType: Int = 0,
            text: String? = null,
            webDomain: String? = null,
            children: List<Any> = emptyList(),
        ): Any {
            val node: Any = construct("android.app.assist.AssistStructure\$ViewNode", emptyList(), emptyList())
            setField(node, "mAutofillId", autofillId(id))
            if (idEntry != null) setField(node, "mIdEntry", idEntry)
            setField(node, "mInputType", inputType)
            if (text != null) setField(node, "mAutofillValue", AutofillValue.forText(text))
            if (webDomain != null) setField(node, "mWebDomain", webDomain)
            val nodeArray =
                java.lang.reflect.Array
                    .newInstance(node.javaClass, children.size)
            children.forEachIndexed { i, c ->
                java.lang.reflect.Array
                    .set(nodeArray, i, c)
            }
            setField(node, "mChildren", nodeArray)
            return node
        }

        // Field `user_password` comes first; real username `login_email` comes second.
        // Blank webDomain on outer container must not shadow inner real webDomain.
        val pwNode = viewNode(101, idEntry = "user_password", inputType = 0x81, text = "s3cret")
        val userNode = viewNode(102, idEntry = "login_email", text = "alice@example.com")
        val inner = viewNode(100, webDomain = "login.example.com", children = listOf(pwNode, userNode))
        val root = viewNode(99, webDomain = "", children = listOf(inner))

        val window: Any = construct("android.app.assist.AssistStructure\$WindowNode", emptyList(), emptyList())
        setField(window, "mRoot", root)
        val structure: AssistStructure = construct("android.app.assist.AssistStructure", emptyList(), emptyList())
        setField(structure, "mWindowNodes", arrayListOf(window))
        setField(structure, "mActivityComponent", ComponentName("com.example.app", "LoginActivity"))
        val fillCtx: FillContext =
            construct(
                "android.service.autofill.FillContext",
                listOf(Integer.TYPE, AssistStructure::class.java, AutofillId::class.java),
                listOf(1, structure, autofillId(99)),
            )

        val parser = AutofillStructureParser(listOf(fillCtx))

        assertEquals(autofillId(101), parser.passwordId)
        assertEquals("s3cret", parser.passwordText)
        assertEquals(autofillId(102), parser.usernameId)
        assertEquals("alice@example.com", parser.usernameText)
        assertEquals("login.example.com", parser.webDomain)

        // buildAutofillSaveInfo also deduplicates if the same id is ever passed twice.
        val dupSave = buildAutofillSaveInfo(autofillId(101), autofillId(101))
        val optField = SaveInfo::class.java.getDeclaredField("mOptionalIds").apply { isAccessible = true }
        assertNull(optField.get(dupSave))
    }
}
