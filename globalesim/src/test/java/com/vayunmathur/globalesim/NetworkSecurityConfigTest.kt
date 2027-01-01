package com.vayunmathur.globalesim

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class NetworkSecurityConfigTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun compiledNetworkSecurityConfigPinsFirstPartyAndStripeSeparately() {
        val parser = context.resources.getXml(R.xml.network_security_config)
        var baseCleartext: Boolean? = null
        val baseCertSources = mutableListOf<String>()
        val domainConfigs = mutableListOf<Pair<List<Pair<String, Boolean>>, List<String>>>()

        var inBase = false
        var inDomain = false
        var currentDomains = mutableListOf<Pair<String, Boolean>>()
        var currentCerts = mutableListOf<String>()
        var currentIncludeSubdomains = false
        var inDomainText = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG ->
                    when (parser.name) {
                        "base-config" -> {
                            inBase = true
                            baseCleartext =
                                parser.getAttributeBooleanValue(null, "cleartextTrafficPermitted", true)
                        }
                        "domain-config" -> {
                            inDomain = true
                            assertFalse(
                                parser.getAttributeBooleanValue(null, "cleartextTrafficPermitted", true),
                                "domain-config must forbid cleartext",
                            )
                            currentDomains = mutableListOf()
                            currentCerts = mutableListOf()
                        }
                        "domain" -> {
                            inDomainText = true
                            currentIncludeSubdomains =
                                parser.getAttributeBooleanValue(null, "includeSubdomains", false)
                        }
                        "certificates" -> {
                            val resId = parser.getAttributeResourceValue(null, "src", 0)
                            val src =
                                if (resId != 0) {
                                    context.resources.getResourceEntryName(resId)
                                } else {
                                    parser.getAttributeValue(null, "src").orEmpty()
                                }
                            if (inBase) baseCertSources += src
                            if (inDomain) currentCerts += src
                        }
                    }
                XmlPullParser.TEXT ->
                    if (inDomainText) {
                        currentDomains += parser.text.trim() to currentIncludeSubdomains
                    }
                XmlPullParser.END_TAG ->
                    when (parser.name) {
                        "base-config" -> inBase = false
                        "domain" -> inDomainText = false
                        "domain-config" -> {
                            inDomain = false
                            domainConfigs += currentDomains to currentCerts
                        }
                    }
            }
            event = parser.next()
        }

        assertEquals(false, baseCleartext)
        assertEquals(emptyList(), baseCertSources, "base-config must have empty trust-anchors")
        assertEquals(2, domainConfigs.size)
        assertEquals(
            listOf("api.maproj.org" to false, "static.maproj.org" to false) to listOf("nsc_ca_first_party"),
            domainConfigs[0],
        )
        assertEquals(
            listOf("api.stripe.com" to false) to listOf("nsc_ca_stripe"),
            domainConfigs[1],
        )

        val cf = CertificateFactory.getInstance("X.509")
        val stripeId = context.resources.getIdentifier("nsc_ca_stripe", "raw", context.packageName)
        assertTrue(stripeId != 0, "nsc_ca_stripe raw PEM resource must be packaged")
        val stripeCerts =
            context.resources.openRawResource(stripeId).use { ins ->
                cf.generateCertificates(ins).filterIsInstance<X509Certificate>()
            }
        assertEquals(1, stripeCerts.size)
        val subject = stripeCerts.single().subjectX500Principal.name
        assertTrue(subject.contains("DigiCert Global Root G2"))
    }
}
