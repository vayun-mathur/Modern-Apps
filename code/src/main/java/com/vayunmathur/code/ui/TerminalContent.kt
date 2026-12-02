package com.vayunmathur.code.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vayunmathur.code.R
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSend
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text

/** Stateless terminal body, rendered directly by screenshot previews. */
@Composable
fun TerminalContent(
    lines: List<String>,
    hasFolder: Boolean,
    onRun: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
        Column(modifier) {
            if (!hasFolder) {
                Text(
                    stringResource(R.string.terminal_needs_folder),
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }

            val scroll = rememberScrollState()
            LaunchedEffect(lines.size) { scroll.animateScrollTo(scroll.maxValue) }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                lines.forEach { line ->
                    Text(
                        text = line,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            TerminalInput(onRun = onRun)
        }
}

@Composable
private fun TerminalInput(onRun: (String) -> Unit) {
    var command by remember { mutableStateOf("") }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = command,
            onValueChange = { command = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.terminal_hint)) },
            singleLine = true,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace),
        )
        IconButton(
            onClick = {
                if (command.isNotEmpty()) {
                    onRun(command)
                    command = ""
                }
            },
        ) { IconSend() }
    }
}
