package com.vayunmathur.library.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import java.io.File
import kotlin.math.roundToInt

internal data class PreviewCaptureTarget(
    val dir: File,
    val previewName: String,
)

internal val LocalPreviewCaptureTarget = staticCompositionLocalOf<PreviewCaptureTarget?> { null }

/**
 * Screenshot-test-only capture of rendered Compose text nodes and their pixel
 * bounding boxes. Inert unless the `modernapps.stringCaptureDir` JVM property
 * is set by `common-conventions-preview-metadata` during `:metadata` runs —
 * in production APKs [previewCaptureDir] is null and [DynamicTheme] skips this
 * wrapper completely.
 */
internal fun previewCaptureDir(): String? =
    System.getProperty("modernapps.stringCaptureDir")?.takeIf { it.isNotBlank() }

/**
 * Wraps [content] during Compose screenshot tests to dump every visible
 * semantics text / contentDescription node and its pixel rect on the rendered
 * PNG to `<captureDir>/<PreviewFnName>.tsv` (`kind\tx\ty\tw\th\ttext`).
 * `CollectPreviewScreenshots` matches those texts against the module's
 * `values/strings.xml` + preview call graph to build `strings.json`.
 */
@Composable
internal fun PreviewStringCaptureHost(
    captureDir: String,
    content: @Composable () -> Unit,
) {
    val previewName = remember { findPreviewMethodName() }
    val target =
        remember(captureDir, previewName) {
            previewName?.let { PreviewCaptureTarget(File(captureDir), it) }
        }
    val view = LocalView.current
    val dump =
        remember(target, view) {
            {
                if (target != null) {
                    dumpSemantics(target.dir, target.previewName, view)
                }
            }
        }
    CompositionLocalProvider(LocalPreviewCaptureTarget provides target) {
        Box(modifier = Modifier.onGloballyPositioned { dump() }) {
            content()
        }
    }
    SideEffect { dump() }
}

/**
 * Called inside popup-window wrappers (`AlertDialog`, `DatePickerDialog`,
 * `ModalBottomSheet`) so previews that render inside a separate Dialog/Popup
 * Compose window also dump that window's semantics text + bounds. No-op when
 * [LocalPreviewCaptureTarget] is null (all production APKs).
 */
@Composable
internal fun PreviewStringCapturePopupEffect() {
    val target = LocalPreviewCaptureTarget.current ?: return
    val view = LocalView.current
    DisposableEffect(target, view) {
        val listener =
            View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                dumpSemantics(target.dir, target.previewName, view)
            }
        view.addOnLayoutChangeListener(listener)
        dumpSemantics(target.dir, target.previewName, view)
        onDispose { view.removeOnLayoutChangeListener(listener) }
    }
    SideEffect { dumpSemantics(target.dir, target.previewName, view) }
}

private val PREVIEW_METHOD_REGEX = Regex("^Preview\\d\\w*$")

private fun findPreviewMethodName(): String? {
    val frames = Thread.currentThread().stackTrace
    for (frame in frames) {
        val m = frame.methodName
        if (PREVIEW_METHOD_REGEX.matches(m)) return m
    }
    // Fallback: any frame inside a *Previews* class (for non-numbered previews).
    for (frame in frames) {
        if (frame.className.contains("Preview") && !frame.methodName.startsWith("PreviewStringCapture")) {
            val clean = frame.methodName.substringBefore('$')
            if (clean.isNotBlank() && clean != "invoke" && clean != "<init>") return clean
        }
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
    val offX = loc[0].toFloat()
    val offY = loc[1].toFloat()

    val lines = ArrayList<String>()
    val stack = ArrayDeque<SemanticsNode>()
    stack.add(root)
    while (stack.isNotEmpty()) {
        val node = stack.removeFirst()
        val rect = node.boundsInRoot
        val w = (rect.right - rect.left).roundToInt()
        val h = (rect.bottom - rect.top).roundToInt()
        if (w > 0 && h > 0) {
            val x = (rect.left + offX).roundToInt().coerceAtLeast(0)
            val y = (rect.top + offY).roundToInt().coerceAtLeast(0)
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { s ->
                appendLine(lines, "text", x, y, w, h, s.text)
            }
            node.config.getOrNull(SemanticsProperties.EditableText)?.let { s ->
                appendLine(lines, "edit", x, y, w, h, s.text)
            }
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { s ->
                appendLine(lines, "desc", x, y, w, h, s)
            }
        }
        node.children.forEach { stack.addLast(it) }
    }
    if (lines.isEmpty()) return
    dir.mkdirs()
    // Keep the richest dump if onGloballyPositioned fires before final layout.
    val out = File(dir, "$previewName.tsv")
    val payload = lines.joinToString("\n", postfix = "\n")
    if (!out.exists() || payload.length >= out.length()) {
        out.writeText(payload)
    }
}

private fun appendLine(
    lines: MutableList<String>,
    kind: String,
    x: Int,
    y: Int,
    w: Int,
    h: Int,
    raw: String,
) {
    val clean =
        raw
            .replace('\t', ' ')
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
    if (clean.isNotEmpty()) {
        lines.add("$kind\t$x\t$y\t$w\t$h\t$clean")
    }
}
