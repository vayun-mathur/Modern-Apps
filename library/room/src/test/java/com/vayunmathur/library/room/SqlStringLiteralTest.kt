package com.vayunmathur.library.room

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SqlStringLiteralTest {

    @Test
    fun `a plain value is wrapped in single quotes`() {
        assertEquals("'pw'", sqlStringLiteral("pw"))
        assertEquals("''", sqlStringLiteral(""))
    }

    @Test
    fun `single quotes in a password are doubled, not terminated early`() {
        // Regression: encryptExistingDatabase interpolated the password raw,
        // so this input produced ATTACH ... KEY 'don't' (syntax error, and a
        // break-out of the literal under sqlite3_exec).
        assertEquals("'don''t'", sqlStringLiteral("don't"))
        assertEquals("'''x'''", sqlStringLiteral("'x'"))
        assertEquals("'a''b''c'", sqlStringLiteral("a'b'c"))
    }

    @Test
    fun `single quotes in a file path are doubled`() {
        assertEquals("'/data/it''s a.db'", sqlStringLiteral("/data/it's a.db"))
    }

    @Test
    fun `the attach statement for a quoted password stays one literal`() {
        val sql = "ATTACH DATABASE ${sqlStringLiteral("/tmp/x_temp")} AS encrypted " +
            "KEY ${sqlStringLiteral("don't")}"
        assertTrue(sql.endsWith("KEY 'don''t'"), sql)
    }
}
