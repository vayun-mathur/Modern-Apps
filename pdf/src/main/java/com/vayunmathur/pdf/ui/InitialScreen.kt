package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.pdf.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InitialScreen(
    onOpenPdf: () -> Unit,
    onCapturePdf: () -> Unit,
    onCutGlue: () -> Unit,
) {
    val expanded = isExpandedWidth()
    AppScaffold(title = stringResource(R.string.app_name)) { padding ->
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            if (expanded) {
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth()
                            .padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = onOpenPdf, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.open_pdf), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(onClick = onCapturePdf, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.capture_pdf_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(onClick = onCutGlue, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.pdf_cut_and_glue), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.Center)
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Button(onClick = onOpenPdf) {
                        Text(stringResource(R.string.open_pdf))
                    }
                    Button(onClick = onCapturePdf) {
                        Text(stringResource(R.string.capture_pdf_title))
                    }
                    Button(onClick = onCutGlue) {
                        Text(stringResource(R.string.pdf_cut_and_glue))
                    }
                }
            }
        }
    }
}
