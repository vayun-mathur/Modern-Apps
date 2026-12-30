package com.vayunmathur.passwords.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Parcelable
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.platform.CallingAppInfoFactory
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The get/password flows first convert the framework credential request in
 * the intent, then look for the credential-id extra. With a framework request
 * present but no credential selected, both must cancel cleanly — before any
 * vault access. The framework request classes have no public constructors in
 * the SDK stubs, so they are built reflectively with an empty option list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PasskeyAuthGetGuardTest {
    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        VaultSession.unlockFromPassphrase("test-passphrase")
    }

    @After fun tearDown() {
        VaultSession.resetForTest()
    }

    @Test fun getFlowWithRequestButNoCredentialIdCancels() {
        val activity = launch(PasskeyAuthActivity.FLOW_GET, withFrameworkGetRequest = true)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }

    @Test fun passwordFlowWithRequestButNoPasswordIdCancels() {
        val activity = launch(PasskeyAuthActivity.FLOW_PASSWORD, withFrameworkGetRequest = true)
        assertTrue(activity.isFinishing)
        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
    }

    @Test fun resolveCreateRpIdFallsBackToPrivilegedOriginHostWhenOmitted() {
        assertEquals(
            "explicit.example",
            resolveCreateRpId(
                org.json.JSONObject("""{"id":"explicit.example","name":"Ex"}"""),
                "https://other.example",
            ),
        )
        assertEquals(
            "login.example.com",
            resolveCreateRpId(org.json.JSONObject("""{"name":"Example"}"""), "https://login.example.com:8443"),
        )
        assertEquals(
            "",
            resolveCreateRpId(org.json.JSONObject("""{"name":"Example"}"""), null),
        )
    }

    @Test fun resolveGetClientDataEmitsRealJsonWhenPrivilegedHashMissing() {
        val json = """{"type":"webauthn.get","challenge":"abc","origin":"https://example.com","crossOrigin":false}"""

        // With a browser-supplied hash, use it and emit the placeholder clientDataJSON.
        val browserHash = ByteArray(32) { 0x42 }
        val (signedWithHash, b64WithHash) = PasskeyAuthActivity.resolveGetClientData(json, browserHash)
        assertEquals(browserHash.toList(), signedWithHash.toList())
        assertEquals(
            "<placeholder>",
            String(
                com.vayunmathur.passwords.platform.PasskeyUtils
                    .decodeB64Url(b64WithHash),
            ),
        )

        // When no privileged hash is available, the signed hash must match the returned JSON.
        val (signedFallback, b64Fallback) = PasskeyAuthActivity.resolveGetClientData(json, null)
        val decodedFallback =
            com.vayunmathur.passwords.platform.PasskeyUtils
                .decodeB64Url(b64Fallback)
        assertEquals(json, String(decodedFallback))
        assertEquals(
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(decodedFallback)
                .toList(),
            signedFallback.toList(),
        )
    }

    private fun launch(
        flow: String,
        withFrameworkGetRequest: Boolean,
    ): PasskeyAuthActivity {
        val intent =
            Intent(RuntimeEnvironment.getApplication(), PasskeyAuthActivity::class.java).apply {
                putExtra(PasskeyAuthActivity.EXTRA_FLOW, flow)
                if (withFrameworkGetRequest) {
                    putExtra(
                        "android.service.credentials.extra.GET_CREDENTIAL_REQUEST",
                        buildFrameworkGetRequest(),
                    )
                }
            }
        val controller = Robolectric.buildActivity(PasskeyAuthActivity::class.java, intent)
        controller.create()
        return controller.get()
    }

    private fun buildFrameworkGetRequest(): Parcelable {
        val klass = Class.forName("android.service.credentials.GetCredentialRequest")
        val ctor =
            klass.declaredConstructors
                .filter { ctorCandidate ->
                    ctorCandidate.parameterTypes.isNotEmpty() &&
                        ctorCandidate.parameterTypes.none { it.name == "android.os.Parcel" }
                }.minByOrNull { it.parameterTypes.size }!!
        ctor.isAccessible = true
        val args =
            ctor.parameterTypes
                .map { type ->
                    when {
                        List::class.java.isAssignableFrom(type) -> emptyList<Any>()
                        type == String::class.java -> "com.example.app"
                        type == Boolean::class.javaPrimitiveType -> false
                        type == Bundle::class.java -> Bundle()
                        type.name == "android.service.credentials.CallingAppInfo" -> frameworkCallingAppInfo()
                        else -> null
                    }
                }.toTypedArray()
        return ctor.newInstance(*args) as Parcelable
    }

    private fun frameworkCallingAppInfo(): Any {
        val klass = Class.forName("android.service.credentials.CallingAppInfo")
        val ctor =
            klass.declaredConstructors
                .filter { ctorCandidate ->
                    ctorCandidate.parameterTypes.isNotEmpty() &&
                        ctorCandidate.parameterTypes.none { it.name == "android.os.Parcel" }
                }.minByOrNull { it.parameterTypes.size }!!
        ctor.isAccessible = true
        val args =
            ctor.parameterTypes
                .map { type ->
                    when {
                        type == String::class.java -> "com.example.app"
                        type.name == "android.content.pm.SigningInfo" -> CallingAppInfoFactory.signingInfo()
                        else -> null
                    }
                }.toTypedArray()
        return ctor.newInstance(*args)
    }
}
