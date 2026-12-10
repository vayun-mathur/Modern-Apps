package com.vayunmathur.education.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.education.domain.Subject
import com.vayunmathur.library.ui.MaterialTheme

@Composable
fun subjectColors(subject: Subject): SubjectColors {
    val scheme = MaterialTheme.colorScheme
    return when (subject) {
        Subject.MATH, Subject.SOCIAL_STUDIES ->
            SubjectColors(scheme.primaryContainer, scheme.onPrimaryContainer)
        Subject.SCIENCE, Subject.COMPUTING ->
            SubjectColors(scheme.tertiaryContainer, scheme.onTertiaryContainer)
        Subject.READING ->
            SubjectColors(scheme.secondaryContainer, scheme.onSecondaryContainer)
    }
}
