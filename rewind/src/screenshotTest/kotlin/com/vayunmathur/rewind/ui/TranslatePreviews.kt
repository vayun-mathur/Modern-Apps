package com.vayunmathur.rewind.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.rewind.R

class TranslatePreviews {
    @PreviewTest
    @Preview(name = "translate-strings", group = "translate")
    @Composable
    fun PreviewStrings() {
        DynamicTheme(darkTheme = true) {
            Column(Modifier.padding(Spacing.lg)) {
                Text(stringResource(R.string.app_name))
                Text(stringResource(R.string.journal_empty))
                Text(stringResource(R.string.journal_empty_hint))
                Text(stringResource(R.string.listening))
                Text(stringResource(R.string.not_listening))
                Text(stringResource(R.string.start_listening))
                Text(stringResource(R.string.stop_listening))
                Text(stringResource(R.string.microphone_permission_needed))
                Text(stringResource(R.string.search))
                Text(stringResource(R.string.no_matching))
                Text(stringResource(R.string.today))
                Text(stringResource(R.string.open_day))
                Text(stringResource(R.string.recording_active))
                Text(stringResource(R.string.something_went_wrong))
            }
        }
    }
}
