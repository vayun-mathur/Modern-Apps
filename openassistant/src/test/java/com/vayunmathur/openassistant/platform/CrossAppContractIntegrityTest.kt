package com.vayunmathur.openassistant.platform

import com.vayunmathur.openassistant.domain.ASSISTANT_TOOL_SPECS
import com.vayunmathur.openassistant.domain.ToolRisk
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies the cross-app IPC contract between `:openassistant` and every target
 * Modern Apps module so missing permissions, `<queries>` entries, `APP_NAMES`,
 * or manifest activity declarations fail unit tests before shipping.
 */
class CrossAppContractIntegrityTest {
    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "openassistant/src/main/AndroidManifest.xml").isFile &&
                File(dir, "settings.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Repo root not found above ${System.getProperty("user.dir")}")
    }

    private fun extractLaunchedTargets(repoRoot: File): List<Pair<String, String>> {
        val sources =
            listOf(
                File(
                    repoRoot,
                    "openassistant/src/main/java/com/vayunmathur/openassistant/platform/AssistantCoreToolIntents.kt",
                ),
                File(
                    repoRoot,
                    "openassistant/src/main/java/com/vayunmathur/openassistant/platform/AssistantToolIntents.kt",
                ),
            )
        val pattern =
            Regex(
                """launchIntentU?(?:<[^()]+>)?\s*\(\s*context\s*,\s*"(com\.vayunmathur\.[^"]+)"\s*,\s*"(com\.vayunmathur\.[^"]+)"""",
            )
        val targets = mutableListOf<Pair<String, String>>()
        for (src in sources) {
            for (match in pattern.findAll(src.readText())) {
                targets += match.groupValues[1] to match.groupValues[2]
            }
        }
        return targets
    }

    private fun moduleDirForPackage(
        repoRoot: File,
        packageName: String,
    ): File {
        val suffix = packageName.removePrefix("com.vayunmathur.")
        val relPath = suffix.replace('.', '/')
        val candidate = File(repoRoot, relPath)
        assertTrue(candidate.isDirectory, "Module directory not found for $packageName at $candidate")
        return candidate
    }

    @Test
    fun allCrossAppTargetsHavePermissionsQueriesAppNamesAndValidTargetActivities() {
        val repoRoot = findRepoRoot()
        val targets = extractLaunchedTargets(repoRoot)
        assertTrue(targets.size >= 60, "Expected >= 60 cross-app intent calls, found ${targets.size}")

        val distinctPackages = targets.map { it.first }.toSet()
        assertEquals(27, distinctPackages.size, "Expected 27 distinct target packages: $distinctPackages")

        val oaManifestFile = File(repoRoot, "openassistant/src/main/AndroidManifest.xml")
        val docFactory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val oaDoc = docFactory.newDocumentBuilder().parse(oaManifestFile)
        val androidNs = "http://schemas.android.com/apk/res/android"

        val oaPermissions = mutableSetOf<String>()
        val permNodes = oaDoc.getElementsByTagName("uses-permission")
        for (i in 0 until permNodes.length) {
            val name =
                permNodes
                    .item(i)
                    .attributes
                    .getNamedItemNS(androidNs, "name")
                    ?.nodeValue
            if (name != null) oaPermissions += name
        }

        val oaQueriesPackages = mutableSetOf<String>()
        val queryPkgNodes = oaDoc.getElementsByTagName("package")
        for (i in 0 until queryPkgNodes.length) {
            val name =
                queryPkgNodes
                    .item(i)
                    .attributes
                    .getNamedItemNS(androidNs, "name")
                    ?.nodeValue
            if (name != null) oaQueriesPackages += name
        }

        val failures = mutableListOf<String>()

        for (pkg in distinctPackages.sorted()) {
            if (pkg !in oaQueriesPackages) {
                failures += "Missing <queries><package android:name=\"$pkg\" /> in openassistant manifest"
            }
            if (pkg !in AssistantToolIntents.APP_NAMES) {
                failures += "Missing $pkg in AssistantToolIntents.APP_NAMES"
            }
        }

        for ((pkg, className) in targets.distinct()) {
            val modDir = moduleDirForPackage(repoRoot, pkg)
            val targetManifestFile = File(modDir, "src/main/AndroidManifest.xml")
            assertTrue(targetManifestFile.isFile, "Missing manifest for $pkg")
            val targetDoc = docFactory.newDocumentBuilder().parse(targetManifestFile)
            val activities = targetDoc.getElementsByTagName("activity")
            var matchedNode: org.w3c.dom.Node? = null
            for (i in 0 until activities.length) {
                val node = activities.item(i)
                val rawName = node.attributes.getNamedItemNS(androidNs, "name")?.nodeValue ?: continue
                val fullName =
                    when {
                        rawName.startsWith(".") -> pkg + rawName
                        '.' !in rawName -> "$pkg.$rawName"
                        else -> rawName
                    }
                if (fullName == className) {
                    matchedNode = node
                    break
                }
            }
            if (matchedNode == null) {
                failures += "Activity $className not declared in ${targetManifestFile.relativeTo(repoRoot)}"
                continue
            }
            val attrs = matchedNode.attributes
            val exported = attrs.getNamedItemNS(androidNs, "exported")?.nodeValue
            val theme = attrs.getNamedItemNS(androidNs, "theme")?.nodeValue
            val permission = attrs.getNamedItemNS(androidNs, "permission")?.nodeValue
            if (exported != "true") {
                failures += "Activity $className has exported=$exported (expected true)"
            }
            if (theme == null || !theme.contains("Theme.NoDisplay")) {
                failures += "Activity $className has theme=$theme (expected Theme.NoDisplay)"
            }
            assertNotNull(permission, "Activity $className missing android:permission")
            if (permission !in oaPermissions) {
                failures +=
                    "openassistant manifest missing <uses-permission android:name=\"$permission\" /> for $className"
            }
            val sourceRelPath = className.replace('.', '/') + ".kt"
            val sourceFile = File(modDir, "src/main/java/$sourceRelPath")
            if (!sourceFile.isFile) {
                failures += "Missing Kotlin source for $className at ${sourceFile.relativeTo(repoRoot)}"
            }
        }

        assertTrue(failures.isEmpty(), "Cross-app contract violations:\n" + failures.joinToString("\n"))
    }

    @Test
    fun writeConfirmIntentTargetsCoverEveryCrossAppGatedTool() {
        val repoRoot = findRepoRoot()
        val launchedTargets = extractLaunchedTargets(repoRoot).toSet()
        val localOnlyWriteConfirmTools = setOf("remove_memory")
        val expectedCrossAppGatedTools =
            ASSISTANT_TOOL_SPECS
                .filter { it.risk == ToolRisk.WRITE_CONFIRM && it.name !in localOnlyWriteConfirmTools }
                .map { it.name }
                .toSet()

        assertEquals(
            expectedCrossAppGatedTools,
            AssistantToolIntents.WRITE_CONFIRM_INTENT_TARGETS.keys,
            "WRITE_CONFIRM_INTENT_TARGETS must cover every companion-app WRITE_CONFIRM tool",
        )
        for ((toolName, target) in AssistantToolIntents.WRITE_CONFIRM_INTENT_TARGETS) {
            assertTrue(
                target in launchedTargets,
                "WRITE_CONFIRM_INTENT_TARGETS[$toolName] = $target is not launched by AssistantToolIntents",
            )
        }
    }
}
