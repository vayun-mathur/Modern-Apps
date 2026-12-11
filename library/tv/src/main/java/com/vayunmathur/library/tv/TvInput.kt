package com.vayunmathur.library.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text

/**
 * A D-pad text field. Focus lands on the pill without opening the keyboard; CENTER starts
 * editing and raises the IME; IME action or BACK ends editing and returns focus to the pill.
 * So the on-screen keyboard only ever appears on an explicit press.
 *
 * Single-line by default (pill shape), keeping every existing consumer unchanged. Pass
 * `singleLine = false` (with [minLines]/[maxLines]) for multiline text such as JSON: the
 * field then uses a rounded-rectangle shape instead of the pill and grows between the line
 * bounds. Password fields stay single-line and masked: a [KeyboardType.Password] keyboard
 * or a [PasswordVisualTransformation] forces single-line regardless of [singleLine].
 *
 * Focus escape while editing: the inner field consumes D-pad directions to move the
 * cursor (in multiline, up/down move between lines), so directional keys cannot move
 * focus out mid-edit — by design, as on the single-line field. BACK, or the IME action
 * when [imeAction] is an action such as Done, ends editing and returns focus to the
 * outer pill, from which D-pad navigation resumes. Multiline callers should pass
 * [ImeAction.Default] so Enter inserts a newline instead of finishing, and rely on
 * BACK to leave the field.
 *
 * @param focusRequester targets the pill (not the inner field), for initial focus.
 * @param startEditing open the keyboard as soon as the field is first composed.
 * @param singleLine keep the field on one line (default); false enables multiline.
 * @param minLines minimum visible lines when multiline (ignored when single-line).
 * @param maxLines maximum visible lines when multiline, then the text scrolls inside.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    onSubmit: () -> Unit = {},
    imeAction: ImeAction = ImeAction.Done,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    focusRequester: FocusRequester = remember { FocusRequester() },
    startEditing: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
) {
    // A masked/password field must never become multiline: it would show line
    // structure and break the one-line masked contract.
    val effectiveSingleLine = singleLine ||
        keyboardType == KeyboardType.Password ||
        visualTransformation is PasswordVisualTransformation
    val effectiveMinLines = if (effectiveSingleLine) 1 else minLines.coerceAtLeast(1)
    val effectiveMaxLines = if (effectiveSingleLine) {
        1
    } else {
        maxLines.coerceAtLeast(effectiveMinLines)
    }
    val fieldShape = if (effectiveSingleLine) CircleShape else MaterialTheme.shapes.medium
    var editing by remember { mutableStateOf(startEditing) }
    val fieldFocus = remember { FocusRequester() }
    val scheme = MaterialTheme.colorScheme
    fun finish() {
        editing = false
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(editing) { if (editing) runCatching { fieldFocus.requestFocus() } }
    BackHandler(enabled = editing) { finish() }
    Surface(
        onClick = { editing = true },
        modifier = modifier.focusRequester(focusRequester),
        shape = ClickableSurfaceDefaults.shape(fieldShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = scheme.surfaceVariant,
            contentColor = scheme.onSurface,
            focusedContainerColor = scheme.inverseSurface,
            focusedContentColor = scheme.inverseOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (editing) Border(BorderStroke(2.dp, scheme.primary), shape = fieldShape) else Border.None,
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = if (effectiveSingleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            if (leading != null) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { TvIcon(leading) }
            }
            Box(Modifier.weight(1f).padding(start = if (leading != null) 16.dp else 0.dp)) {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        style = MaterialTheme.typography.titleMedium,
                        color = LocalContentColor.current.copy(alpha = 0.6f),
                        maxLines = effectiveMaxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = effectiveSingleLine,
                    minLines = effectiveMinLines,
                    maxLines = effectiveMaxLines,
                    visualTransformation = visualTransformation,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = LocalContentColor.current),
                    cursorBrush = SolidColor(scheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = imeAction, keyboardType = keyboardType),
                    keyboardActions = KeyboardActions(onAny = {
                        onSubmit()
                        finish()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .focusProperties { canFocus = editing }
                        .onFocusChanged { if (!it.isFocused && editing) editing = false },
                )
            }
        }
    }
}

/** A centered modal panel: title, body slot, and a row of [TvButton]s. */
@Composable
fun TvDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    body: String? = null,
    content: (@Composable () -> Unit)? = null,
    buttons: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = modifier.widthIn(min = 420.dp, max = 640.dp),
            shape = MaterialTheme.shapes.large,
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (body != null) {
                    Text(
                        body,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                content?.invoke()
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) { buttons() }
            }
        }
    }
}
