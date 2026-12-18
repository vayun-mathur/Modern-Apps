package com.vayunmathur.pdf.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Pins the field-type → native-setter dispatch in [FormFieldOverlay].
 *
 * Regression: type 0 (text) committed through setChoiceField and type 2
 * (choice) through setTextField. A choice edit then wrote the display string
 * verbatim into /V (never the /Opt export value) and left /I stale, while a
 * text edit lost multiline/comb formatting and refreshed only one widget.
 */
class FormFieldCommitTest {

    @Test fun textFieldCommitsThroughTextSetter() {
        assertEquals(FormFieldCommit.TEXT, formFieldCommit(0))
    }

    @Test fun choiceFieldCommitsThroughChoiceSetter() {
        assertEquals(FormFieldCommit.CHOICE, formFieldCommit(2))
    }

    @Test fun nonTextTypesDoNotCommitText() {
        assertEquals(FormFieldCommit.NONE, formFieldCommit(1)) // checkbox
        assertEquals(FormFieldCommit.NONE, formFieldCommit(3)) // other
        assertEquals(FormFieldCommit.NONE, formFieldCommit(4)) // signature
        assertEquals(FormFieldCommit.NONE, formFieldCommit(5)) // radio
        assertEquals(FormFieldCommit.NONE, formFieldCommit(6)) // pushbutton
        assertEquals(FormFieldCommit.NONE, formFieldCommit(-1))
        assertEquals(FormFieldCommit.NONE, formFieldCommit(99))
    }
}
