import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * CA trust tiers for generated Android OS-level `res/xml/network_security_config.xml` files.
 *
 * Each tier maps to a subset of the committed root certificates in
 * `library/network/src/main/assets/ca/`, converted at build time into a PEM bundle under
 * `res/raw/nsc_ca_<tier>.pem` only when the app actually references that tier.
 */
enum class TrustTier(
    val rawResName: String?,
    val caAssets: List<String>,
    val includeSystem: Boolean = false,
) {
    FIRST_PARTY(
        rawResName = "nsc_ca_first_party",
        caAssets = listOf(
            "isrgrootx1.der",
            "isrgrootx2.der",
            "gts-root-r1.der",
            "gts-root-r2.der",
            "gts-root-r3.der",
            "gts-root-r4.der",
        ),
    ),
    STRIPE(
        rawResName = "nsc_ca_stripe",
        caAssets = listOf(
            "digicert-global-g2.der",
        ),
    ),
    STANDARD(
        rawResName = "nsc_ca_standard",
        caAssets = listOf(
            "isrgrootx1.der",
            "isrgrootx2.der",
            "gts-root-r1.der",
            "gts-root-r2.der",
            "gts-root-r3.der",
            "gts-root-r4.der",
            "digicert-global-g2.der",
            "digicert-global-g3.der",
            "baltimore-cybertrust.der",
            "amazon-root-ca1.der",
            "amazon-root-ca2.der",
            "amazon-root-ca3.der",
            "amazon-root-ca4.der",
            "usertrust-rsa.der",
            "godaddy-root-g2.der",
        ),
    ),
    SYSTEM(
        rawResName = null,
        caAssets = emptyList(),
        includeSystem = true,
    ),
    ESIM(
        rawResName = "nsc_ca_esim",
        caAssets = listOf(
            "gsma-rsp2-root-ci1.der",
        ),
        includeSystem = true,
    ),
}

/**
 * Gradle DSL for declaring an app's Android OS-level `network_security_config.xml` policy:
 *
 * ```kotlin
 * networkSecurity {
 *     allowFirstParty("api.maproj.org", "static.maproj.org")
 *     allowSubdomains("googlevideo.com", trust = TrustTier.FIRST_PARTY)
 *     allowDomains("api.stripe.com", trust = TrustTier.STRIPE)
 * }
 * ```
 *
 * Defaults to zero trusted public CAs and no cleartext (`blockAllPublicHttps()`), so offline
 * and LAN-only apps fail closed automatically without per-app boilerplate.
 */
abstract class NetworkSecurityExtension {
    internal abstract val baseTrust: Property<String>
    internal abstract val baseCleartext: Property<Boolean>
    internal abstract val domainRules: ListProperty<String>

    fun allowFirstParty(vararg domains: String) {
        domains.forEach { addRule(it, includeSubdomains = false, trust = TrustTier.FIRST_PARTY) }
    }

    fun allowDomains(
        vararg domains: String,
        trust: TrustTier = TrustTier.FIRST_PARTY,
    ) {
        domains.forEach { addRule(it, includeSubdomains = false, trust = trust) }
    }

    fun allowSubdomains(
        vararg domains: String,
        trust: TrustTier = TrustTier.FIRST_PARTY,
    ) {
        domains.forEach { addRule(it, includeSubdomains = true, trust = trust) }
    }

    fun allowAnyHost(
        trust: TrustTier = TrustTier.SYSTEM,
        cleartext: Boolean = false,
    ) {
        baseTrust.set(trust.name)
        baseCleartext.set(cleartext)
    }

    fun blockAllPublicHttps(allowLanCleartext: Boolean = false) {
        baseTrust.set("")
        baseCleartext.set(allowLanCleartext)
    }

    private fun addRule(
        domain: String,
        includeSubdomains: Boolean,
        trust: TrustTier,
    ) {
        val normalized = domain.trim().lowercase()
        if (normalized.isEmpty() || normalized.contains("://") || normalized.contains('/') ||
            normalized.any { it.isWhitespace() }
        ) {
            throw GradleException("Invalid networkSecurity domain '$domain': expected a bare host name")
        }
        domainRules.add("${trust.name}|$includeSubdomains|$normalized")
    }
}

/**
 * Generates `res/xml/network_security_config.xml` and only the `res/raw/nsc_ca_<tier>.pem`
 * certificate bundles referenced by this app's [NetworkSecurityExtension] rules.
 */
@CacheableTask
abstract class GenerateNetworkSecurityConfigTask : DefaultTask() {
    @get:Input
    abstract val baseTrust: Property<String>

    @get:Input
    abstract val baseCleartext: Property<Boolean>

    @get:Input
    abstract val domainRules: ListProperty<String>

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val caAssetsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private data class ParsedRule(
        val trust: TrustTier,
        val includeSubdomains: Boolean,
        val domain: String,
    )

    @TaskAction
    fun generate() {
        val baseTier = baseTrust.get().takeIf { it.isNotBlank() }?.let { TrustTier.valueOf(it) }
        val cleartext = baseCleartext.get()
        val parsedRules = parseRules(domainRules.get())

        val referencedTiers = linkedSetOf<TrustTier>()
        if (baseTier != null && baseTier.rawResName != null) {
            referencedTiers += baseTier
        }
        parsedRules.forEach { rule ->
            if (rule.trust.rawResName != null) {
                referencedTiers += rule.trust
            }
        }

        val outRoot = outputDir.get().asFile
        outRoot.deleteRecursively()

        val xmlDir = outRoot.resolve("xml").apply { mkdirs() }
        xmlDir.resolve("network_security_config.xml").writeText(
            renderXml(baseTier, cleartext, parsedRules),
        )

        if (referencedTiers.isNotEmpty()) {
            val rawDir = outRoot.resolve("raw").apply { mkdirs() }
            val assetsRoot = caAssetsDir.get().asFile
            val cf = CertificateFactory.getInstance("X.509")
            val mimeEncoder = Base64.getMimeEncoder(PEM_LINE_WIDTH, "\n".toByteArray(Charsets.US_ASCII))
            referencedTiers.forEach { tier ->
                val rawName = tier.rawResName ?: return@forEach
                val pem = buildPemBundle(assetsRoot, tier, cf, mimeEncoder)
                rawDir.resolve("$rawName.pem").writeText(pem)
            }
        }
    }

    private fun parseRules(encoded: List<String>): List<ParsedRule> {
        val seen = linkedMapOf<String, ParsedRule>()
        for (entry in encoded) {
            val parts = entry.split('|', limit = 3)
            if (parts.size != 3) {
                throw GradleException("Malformed networkSecurity rule '$entry'")
            }
            val rule = ParsedRule(
                trust = TrustTier.valueOf(parts[0]),
                includeSubdomains = parts[1].toBooleanStrict(),
                domain = parts[2],
            )
            val prev = seen.putIfAbsent(rule.domain, rule)
            if (prev != null && prev != rule) {
                throw GradleException(
                    "Conflicting networkSecurity rules for domain '${rule.domain}': $prev vs $rule",
                )
            }
        }
        return seen.values.sortedWith(
            compareBy<ParsedRule>({ it.trust.ordinal }, { it.domain }, { it.includeSubdomains }),
        )
    }

    private fun renderXml(
        baseTier: TrustTier?,
        cleartext: Boolean,
        rules: List<ParsedRule>,
    ): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        if (cleartext) {
            sb.append("<network-security-config xmlns:tools=\"http://schemas.android.com/tools\"\n")
            sb.append("    tools:ignore=\"InsecureBaseConfiguration\">\n")
        } else {
            sb.append("<network-security-config>\n")
        }
        sb.append("    <base-config cleartextTrafficPermitted=\"").append(cleartext).append("\">\n")
        appendTrustAnchors(sb, baseTier, indent = "        ")
        sb.append("    </base-config>\n")

        val grouped = rules.groupBy { it.trust }
        for (tier in TrustTier.entries) {
            val tierRules = grouped[tier].orEmpty()
            if (tierRules.isEmpty()) continue
            sb.append("    <domain-config cleartextTrafficPermitted=\"false\">\n")
            for (rule in tierRules) {
                sb.append("        <domain includeSubdomains=\"")
                    .append(rule.includeSubdomains)
                    .append("\">")
                    .append(rule.domain)
                    .append("</domain>\n")
            }
            appendTrustAnchors(sb, tier, indent = "        ")
            sb.append("    </domain-config>\n")
        }

        sb.append("</network-security-config>\n")
        return sb.toString()
    }

    private fun appendTrustAnchors(
        sb: StringBuilder,
        tier: TrustTier?,
        indent: String,
    ) {
        if (tier == null) {
            sb.append(indent).append("<trust-anchors />\n")
            return
        }
        sb.append(indent).append("<trust-anchors>\n")
        if (tier.includeSystem) {
            sb.append(indent).append("    <certificates src=\"system\" />\n")
        }
        val rawName = tier.rawResName
        if (rawName != null) {
            sb.append(indent).append("    <certificates src=\"@raw/").append(rawName).append("\" />\n")
        }
        sb.append(indent).append("</trust-anchors>\n")
    }

    private fun buildPemBundle(
        assetsRoot: File,
        tier: TrustTier,
        cf: CertificateFactory,
        encoder: Base64.Encoder,
    ): String {
        val sb = StringBuilder()
        for (asset in tier.caAssets) {
            val file = assetsRoot.resolve(asset)
            if (!file.isFile) {
                throw GradleException(
                    "Missing CA certificate asset '${file.absolutePath}' required for TrustTier.${tier.name}",
                )
            }
            val cert = file.inputStream().use { ins ->
                cf.generateCertificate(ins) as? X509Certificate
            } ?: throw GradleException("Failed to decode X.509 certificate from '${file.absolutePath}'")
            sb.append("-----BEGIN CERTIFICATE-----\n")
            sb.append(encoder.encodeToString(cert.encoded))
            sb.append("\n-----END CERTIFICATE-----\n")
        }
        return sb.toString()
    }

    private companion object {
        const val PEM_LINE_WIDTH = 64
    }
}
