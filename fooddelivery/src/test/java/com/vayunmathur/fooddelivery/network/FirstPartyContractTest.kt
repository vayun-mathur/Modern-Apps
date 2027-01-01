package com.vayunmathur.fooddelivery.network

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Architecture contract test enforcing `:fooddelivery`'s strict first-party network lock:
 * zero legacy third-party Bites or Stripe hosts or clients may exist in
 * `fooddelivery/src/main/java`, `AndroidManifest.xml`, or `build.gradle.kts`.
 */
class FirstPartyContractTest {
    private val forbiddenTokens =
        listOf(
            "api.deliverycollective.com",
            "withbites.com",
            "api.stripe.com",
            "com.deliverycollective",
            "StripeClient",
            "StripeCheckout",
            "STRIPE_PUBLISHABLE_KEY",
            "BitesCore",
            "BitesAuth",
            "TokenSealer",
        )

    private fun locateModuleRoot(): File {
        val candidates =
            listOf(
                File("fooddelivery"),
                File("."),
                File(".."),
            )
        return candidates.first { File(it, "src/main/java/com/vayunmathur/fooddelivery").isDirectory }
    }

    @Test
    fun mainSourcesContainZeroLegacyThirdPartyOrStripeReferences() {
        val moduleRoot = locateModuleRoot()
        val javaRoot = File(moduleRoot, "src/main/java")
        val checkedFiles =
            javaRoot
                .walkTopDown()
                .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
                .toList() +
                listOf(
                    File(moduleRoot, "src/main/AndroidManifest.xml"),
                    File(moduleRoot, "build.gradle.kts"),
                ).filter { it.isFile }

        assertTrue(checkedFiles.isNotEmpty(), "Expected source files under $moduleRoot")

        val violations = mutableListOf<String>()
        for (file in checkedFiles) {
            val content = file.readText()
            for (token in forbiddenTokens) {
                if (content.contains(token)) {
                    violations += "${file.relativeTo(moduleRoot)} contains forbidden reference '$token'"
                }
            }
        }
        assertTrue(violations.isEmpty(), "First-party contract violations:\n${violations.joinToString("\n")}")
    }

    @Test
    fun buildGradleLocksNetworkSecurityStrictlyToFirstPartyHosts() {
        val gradleFile = File(locateModuleRoot(), "build.gradle.kts")
        val content = gradleFile.readText()
        assertTrue(
            content.contains("""allowFirstParty("api.maproj.org", "data.maproj.org")"""),
            "build.gradle.kts must declare allowFirstParty(\"api.maproj.org\", \"data.maproj.org\")",
        )
        assertTrue(!content.contains("allowAnyHost"), "build.gradle.kts must not call allowAnyHost")
        assertTrue(!content.contains("allowDomains"), "build.gradle.kts must not allow third-party domains")
    }
}
