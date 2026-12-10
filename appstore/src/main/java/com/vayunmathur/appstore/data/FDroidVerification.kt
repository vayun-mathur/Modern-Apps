package com.vayunmathur.appstore.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.vayunmathur.appstore.data.security.SignedJarIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * The set of F-Droid builds that have been **reproduced**.
 *
 * F-Droid's verification server (<https://verification.f-droid.org>) rebuilds apps that
 * f-droid.org already built, on separate infrastructure, and records whether the two
 * outputs are bit-identical. Its `verified.json` is the only machine-readable statement
 * of that: `index-v2.json` carries no reproducibility field whatsoever, so the index
 * alone cannot tell you whether a version was independently reproduced.
 *
 * Shape (~24 MB, ~31k build records):
 * ```
 * { "packages": { "<packageName>": [ {
 *       "verified": true,
 *       "local":  { "packageName": ..., "versionCode": 110002, ... },
 *       "remote": { ... }, "diffoscope": ..., "url": ...
 * } ] } }
 * ```
 * `versionCode` is a JSON number for some records and a string for others, so it is read
 * leniently. The `local`/`remote` SHA-256s are of the *unsigned* build artefacts and
 * never match the published APK's hash — `verified` is the field that carries the
 * verdict, not a hash comparison.
 *
 * This drives a per-app **badge**, not a gate: [ReproducibleBuilds.fetch] is best-effort,
 * and a failure just means no app is badged reproducible this sync — the catalogue is still
 * imported in full. See [FDroidAppProvider].
 */
object ReproducibleBuilds {

    const val VERIFIED_JSON_URL = "https://verification.f-droid.org/verified.json"

    /** Keys are `"$packageName:$versionCode"`. */
    @JvmInline
    value class Verified(private val keys: Set<String>) {
        val size: Int get() = keys.size
        fun contains(packageName: String, versionCode: Long): Boolean =
            keys.contains("$packageName:$versionCode")
    }

    suspend fun fetch(context: Context): Verified = withContext(Dispatchers.IO) {
        val file = File.createTempFile("fdroid-verified-", ".json", context.cacheDir)
        try {
            FDroidRepository.downloadToFile(VERIFIED_JSON_URL, file)
            parse(file)
        } finally {
            file.delete()
        }
    }

    internal fun parse(file: File): Verified {
        val keys = HashSet<String>(24_000)
        JsonReader(file.reader()).use { r ->
            r.isLenient = true
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() != "packages") {
                    r.skipValue()
                    continue
                }
                r.beginObject()
                while (r.hasNext()) {
                    val pkg = r.nextName()
                    try {
                        readBuilds(r, pkg, keys)
                    } catch (_: Exception) {
                        runCatching { r.skipValue() }
                    }
                }
                r.endObject()
            }
            r.endObject()
        }
        return Verified(keys)
    }

    private fun readBuilds(r: JsonReader, pkg: String, into: MutableSet<String>) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) {
            r.skipValue()
            return
        }
        r.beginArray()
        while (r.hasNext()) {
            var verified = false
            var versionCode: Long? = null
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "verified" -> verified = readBooleanLenient(r)
                    // The build's identity lives in the `local` block; `remote` repeats it.
                    "local" -> versionCode = readVersionCode(r) ?: versionCode
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (verified && versionCode != null) into.add("$pkg:$versionCode")
        }
        r.endArray()
    }

    private fun readVersionCode(r: JsonReader): Long? {
        if (r.peek() != JsonToken.BEGIN_OBJECT) {
            r.skipValue()
            return null
        }
        var code: Long? = null
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() == "versionCode") {
                code = when (r.peek()) {
                    JsonToken.NUMBER -> r.nextLong()
                    JsonToken.STRING -> r.nextString().toLongOrNull()
                    else -> { r.skipValue(); null }
                }
            } else {
                r.skipValue()
            }
        }
        r.endObject()
        return code
    }

    private fun readBooleanLenient(r: JsonReader): Boolean = when (r.peek()) {
        JsonToken.BOOLEAN -> r.nextBoolean()
        JsonToken.STRING -> r.nextString().equals("true", ignoreCase = true)
        else -> { r.skipValue(); false }
    }
}

/**
 * The signing keys f-droid.org allows each app to be signed with — its
 * `AllowedAPKSigningKeys` build metadata, republished in the signed
 * `index-v1.jar` as `apps[].allowedAPKSigningKeys`.
 *
 * This is the only authenticated statement of who signed an F-Droid APK.
 * index-v2 carries each version's signer fingerprint, but f-droid.org signs
 * most apps itself with a per-app key it generates, so a v2 signer alone
 * looks exactly like a developer key. When an app's build metadata lists
 * allowed keys, f-droid.org instead reproduces the developer's own APK
 * bit-for-bit and publishes that developer-signed file; its version signer
 * is then one of the allowed keys. Apps with no allowed keys are signed by
 * an F-Droid-held per-app key, whatever their v2 signer fingerprint is.
 *
 * The v1 index is therefore an admission gate for the F-Droid source in
 * [FDroidAppProvider], not a badge: a listed app's advertised version must
 * be signed with one of its allowed (developer) keys. The jar is verified
 * against the same pinned fingerprint as index-v2 before anything in it is
 * trusted, and a failed fetch or verification imports nothing this sync —
 * listing everything unfiltered is exactly the failure this gate exists to
 * prevent. Other F-Droid-format repos are not gated on it: their trust
 * claims are their own (see [com.vayunmathur.appstore.data.security.TrustProfile]).
 */
object FDroidAllowedSigners {

    /** Package name → lowercase-hex SHA-256 signing-certificate fingerprints it may carry. */
    @JvmInline
    value class Allowed(private val keysByPackage: Map<String, Set<String>>) {
        val size: Int get() = keysByPackage.size

        /** The allowed developer keys for [packageName], empty when it has none. */
        fun keysFor(packageName: String): Set<String> = keysByPackage[packageName].orEmpty()

        /**
         * Whether [app]'s advertised version is developer-signed: f-droid.org
         * allows the package a developer key, and the version the catalogue
         * would offer is actually signed with one of them.
         */
        fun admits(app: UnifiedApp): Boolean {
            val allowed = keysFor(app.packageName)
            if (allowed.isEmpty() || app.expectedSigners.isEmpty()) return false
            return app.expectedSigners.any { it.lowercase() in allowed }
        }
    }

    suspend fun fetch(
        context: Context,
        repoUrl: String,
        pinnedFingerprint: String,
    ): Allowed = withContext(Dispatchers.IO) {
        val jar = File.createTempFile("fdroid-index-v1-", ".jar", context.cacheDir)
        try {
            FDroidRepository.downloadToFile(repoUrl.trimEnd('/') + "/index-v1.jar", jar)
            SignedJarIndex.readVerifiedStreaming(jar, "index-v1.json", pinnedFingerprint) { input ->
                parse(input)
            }.value
        } finally {
            jar.delete()
        }
    }

    internal fun parse(input: InputStream): Allowed {
        val keysByPackage = HashMap<String, Set<String>>(6_000)
        JsonReader(input.reader()).use { r ->
            r.isLenient = true
            r.beginObject()
            while (r.hasNext()) {
                if (r.nextName() == "apps") {
                    readApps(r, keysByPackage)
                } else {
                    r.skipValue()
                }
            }
            r.endObject()
        }
        return Allowed(keysByPackage)
    }

    private fun readApps(r: JsonReader, into: MutableMap<String, Set<String>>) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) {
            r.skipValue()
            return
        }
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue()
                continue
            }
            readApp(r, into)
        }
        r.endArray()
    }

    private fun readApp(r: JsonReader, into: MutableMap<String, Set<String>>) {
        var packageName: String? = null
        var allowed: Set<String> = emptySet()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "packageName" -> packageName = nextStringOrNull(r)
                "allowedAPKSigningKeys" -> allowed =
                    readStringArray(r).mapTo(mutableSetOf()) { it.lowercase() }
                else -> r.skipValue()
            }
        }
        r.endObject()
        val pkg = packageName
        if (pkg != null && allowed.isNotEmpty()) into[pkg] = allowed
    }
}
