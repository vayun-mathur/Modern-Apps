import java.io.File
import java.io.StringReader
import org.gradle.api.Project

/**
 * The repo version: every app (phone and Wear OS companion alike) reads its
 * versionCode/versionName from the root `version.txt` (line 1: code, line 2:
 * name). Shared by `common-conventions-app` and `common-conventions-wear` so
 * the two conventions can never drift apart: a Wear companion deliberately
 * shares its phone app's applicationId and signing, so a lower wear
 * versionCode would be rejected on-device as a version downgrade.
 *
 * `version.txt` is read once per build (not once per module) through Gradle's
 * file-contents provider so the configuration cache tracks it explicitly: the
 * first convention plugin evaluated stashes the `(code, name)` pair on the
 * Gradle object, and every later module reuses it.
 */
fun Project.readVersionInfoOnce(): Pair<Int, String> {
    val extra = gradle.extensions.extraProperties
    if (extra.has("modernAppsVersionInfo")) {
        @Suppress("UNCHECKED_CAST")
        return extra.get("modernAppsVersionInfo") as Pair<Int, String>
    }
    val versionRegularFile = rootProject.layout.projectDirectory.file("version.txt")
    val versionFile = versionRegularFile.asFile
    // Fail the build loudly on a missing or malformed version.txt. This used
    // to fall back to versionCode 1 for a non-numeric first line, which once
    // shipped a build whose code was lower than the previous release (and so
    // could never be installed as an update). There is no safe default for a
    // release version code: every app in the build shares this one file.
    val rawText = providers.fileContents(versionRegularFile).asText.orNull
    val info = if (rawText != null) {
        val lines = StringReader(rawText).readLines()
        if (lines.size < 2) {
            throw IllegalStateException(
                "Invalid version.txt at ${versionFile.absolutePath}: expected 2 lines " +
                    "(versionCode, versionName) but found ${lines.size}. " +
                    "Fix version.txt - refusing to build with a guessed versionCode.",
            )
        }
        val codeText = lines[0].trim()
        val code = codeText.toIntOrNull()
            ?: throw IllegalStateException(
                "Invalid version.txt at ${versionFile.absolutePath}: first line must be the " +
                    "integer versionCode but was '$codeText'. " +
                    "Fix version.txt - refusing to build with a guessed versionCode.",
            )
        if (code <= 0) {
            throw IllegalStateException(
                "Invalid version.txt at ${versionFile.absolutePath}: versionCode must be " +
                    "positive but was $code. Fix version.txt.",
            )
        }
        val name = lines[1].trim()
        if (name.isBlank()) {
            throw IllegalStateException(
                "Invalid version.txt at ${versionFile.absolutePath}: second line (versionName) " +
                    "is blank. Fix version.txt.",
            )
        }
        code to name
    } else {
        throw IllegalStateException(
            "version.txt not found at ${versionFile.absolutePath}: every app build reads its " +
                "versionCode/versionName from that 2-line file (code, name). " +
                "Restore version.txt - refusing to build with a guessed versionCode.",
        )
    }
    extra.set("modernAppsVersionInfo", info)
    return info
}

fun Project.readVersionInfo(): Pair<Int, String> = readVersionInfoOnce()

/**
 * `-PversionCodeOverride=N` — for sideloading over a preinstalled Modern App on MAOS.
 *
 * The platform refuses to update a system package to the same versionCode, so an APK built
 * from the same `version.txt` as the running OS image can never be installed over it. Passing
 * a higher code makes the dev loop work without touching the release version every time.
 *
 * Keep the bump small (`+1`). The update lives in /data and keeps shadowing the system app
 * across OS flashes until the image's own versionCode overtakes it, so a wild value would
 * pin the sideloaded build in place indefinitely.
 *
 * Read via Gradle's property provider at configuration time, which the configuration cache tracks.
 */
fun Project.versionCodeWithOverride(releaseVersionCode: Int): Int {
    val overrideText = providers.gradleProperty("versionCodeOverride").orNull?.trim()
    return if (overrideText.isNullOrEmpty()) {
        releaseVersionCode
    } else {
        overrideText.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalStateException(
                "Invalid -PversionCodeOverride='$overrideText': expected a positive integer " +
                    "versionCode. Refusing to fall back silently to $releaseVersionCode.",
            )
    }
}

fun Project.resolveAppVersionCode(releaseVersionCode: Int): Int =
    versionCodeWithOverride(releaseVersionCode)
