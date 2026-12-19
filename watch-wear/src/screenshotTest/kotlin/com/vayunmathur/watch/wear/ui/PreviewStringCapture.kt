package com.vayunmathur.watch.wear.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import kotlin.math.roundToInt

private val PREVIEW_METHOD_REGEX = Regex("^Preview\\d\\w*$")
private val WHITESPACE_RUN = Regex("\\s+")

@Composable
internal fun PreviewStringCapture(content: @Composable () -> Unit) {
    val captureDir = System.getProperty("modernapps.stringCaptureDir")?.takeIf { it.isNotBlank() }
    if (captureDir == null) {
        content()
        return
    }
    val previewName = remember { findPreviewMethodName() }
    val view = LocalView.current
    val dump =
        remember(captureDir, previewName, view) {
            {
                if (previewName != null) {
                    dumpSemantics(File(captureDir), previewName, view)
                }
            }
        }
    Box(modifier = Modifier.onGloballyPositioned { dump() }) { content() }
    SideEffect { dump() }
}

private fun findPreviewMethodName(): String? {
    for (frame in Thread.currentThread().stackTrace) {
        if (PREVIEW_METHOD_REGEX.matches(frame.methodName)) return frame.methodName
    }
    return null
}

private fun dumpSemantics(
    dir: File,
    previewName: String,
    view: View,
) {
    val root = (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode ?: return
    val loc = IntArray(2)
    view.getLocationInWindow(loc)
    val lines = ArrayList<String>()
    val stack = ArrayDeque<SemanticsNode>()
    stack.add(root)
    while (stack.isNotEmpty()) {
        val node = stack.removeFirst()
        val rect = node.boundsInRoot
        val w = (rect.right - rect.left).roundToInt()
        val h = (rect.bottom - rect.top).roundToInt()
        if (w > 0 && h > 0) {
            val x = (rect.left + loc[0]).roundToInt().coerceAtLeast(0)
            val y = (rect.top + loc[1]).roundToInt().coerceAtLeast(0)
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { s ->
                append(lines, "text", x, y, w, h, s.text)
            }
            node.config.getOrNull(SemanticsProperties.EditableText)?.let { s ->
                append(lines, "edit", x, y, w, h, s.text)
            }
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { s ->
                append(lines, "desc", x, y, w, h, s)
            }
        }
        node.children.forEach { stack.addLast(it) }
    }
    if (lines.isEmpty()) return
    dir.mkdirs()
    val out = File(dir, "$previewName.tsv")
    val payload = lines.joinToString("\n", postfix = "\n")
    if (!out.exists() || payload.length >= out.length()) out.writeText(payload)
}

private fun append(
    lines: MutableList<String>,
    kind: String,
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    raw: String,
) {
    val clean = WHITESPACE_RUN.replace(raw, " ").trim()
    if (clean.isNotEmpty()) lines.add("$kind\t$x\t$y\t$w\t$h\t$clean")
}
