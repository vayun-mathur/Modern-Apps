package com.vayunmathur.watch.domain.bootstrap

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** One APK to push to the watch, resolved from the signed watch-variant repo index. */
data class BootstrapApk(
    val packageName: String,
    val versionCode: Long,
    val fileName: String,
    val sha256: String,
)

/**
 * Resolves the bootstrap pair from an F-Droid index-v2 document served by the
 * watch-variant repo over the pinned first-party TLS bundle. Authenticity does
 * not rest on the index alone: the caller cross-checks the index hash against
 * the repo's `entry.jar` (`entry.json` inside the signed JAR) and verifies
 * each APK against [BootstrapApk.sha256] plus the pinned signer in
 * [ApkSigningVerifier] before install, so a substituted index cannot smuggle
 * in an unsigned or foreign-signed APK.
 */
object BootstrapApks {
    const val REPO_PATH = "/fdroid-watch/repo"
    const val WATCH_PACKAGE = "com.vayunmathur.watch"
    const val APPSTORE_PACKAGE = "com.vayunmathur.appstore"
    val REQUIRED: List<String> = listOf(WATCH_PACKAGE, APPSTORE_PACKAGE)

    private val json = Json { ignoreUnknownKeys = true }

    fun resolve(
        indexJson: String,
        packages: List<String> = REQUIRED,
    ): List<BootstrapApk> {
        val root = json.parseToJsonElement(indexJson).jsonObject
        val allPackages = root["packages"]?.jsonObject ?: error("index has no packages")
        check(allPackages.isNotEmpty()) {
            "watch repo has no published watch builds yet"
        }
        return packages.map { pkg -> resolveOne(allPackages, pkg) }
    }

    private fun resolveOne(
        allPackages: kotlinx.serialization.json.JsonObject,
        pkg: String,
    ): BootstrapApk {
        val versions =
            allPackages[pkg]?.jsonObject?.get("versions")?.jsonObject
                ?: error("index has no versions for $pkg")
        return versions.values
            .mapNotNull { element -> parseVersion(pkg, element.jsonObject) }
            .maxByOrNull { it.versionCode }
            ?: error("no installable version for $pkg")
    }

    private fun parseVersion(
        pkg: String,
        version: kotlinx.serialization.json.JsonObject,
    ): BootstrapApk? {
        val versionCode =
            version["manifest"]
                ?.jsonObject
                ?.get("versionCode")
                ?.jsonPrimitive
                ?.intOrNull
                ?.toLong()
                ?: return null
        val file = version["file"]?.jsonObject ?: return null
        val name = file["name"]?.jsonPrimitive?.contentOrNull ?: return null
        val sha = file["sha256"]?.jsonPrimitive?.contentOrNull ?: return null
        return BootstrapApk(pkg, versionCode, name.removePrefix("/"), sha)
    }

    fun indexUrl(repoBase: String): String = repoBase.trimEnd('/') + "/index-v2.json"

    fun entryJarUrl(repoBase: String): String = repoBase.trimEnd('/') + "/entry.jar"

    /** Extracts the index-v2 SHA-256 pinned in `entry.json` inside `entry.jar`, or null when absent/malformed. */
    fun entryIndexSha256FromJar(entryJarBytes: ByteArray): String? =
        runCatching {
            ZipInputStream(ByteArrayInputStream(entryJarBytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: return null
                    if (entry.name == "entry.json") {
                        return entryIndexSha256(zip.readBytes().decodeToString())
                    }
                }
            }
            null
        }.getOrNull()

    /** Extracts the index-v2 SHA-256 pinned in entry.json, or null when malformed. */
    fun entryIndexSha256(entryJson: String): String? =
        runCatching {
            val root = json.parseToJsonElement(entryJson).jsonObject
            root["index"]
                ?.jsonObject
                ?.get("sha256")
                ?.jsonPrimitive
                ?.contentOrNull
        }.getOrNull()
}
