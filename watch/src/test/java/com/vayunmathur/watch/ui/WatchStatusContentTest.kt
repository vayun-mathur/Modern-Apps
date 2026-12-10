package com.vayunmathur.watch.ui

import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WatchStatusContentTest {
    @Test
    fun `linkStateLabelRes maps every known protocol status to a distinct string resource`() {
        val statuses =
            listOf(
                ConduitProtocol.STATUS_CONNECTED,
                ConduitProtocol.STATUS_CONNECTING,
                ConduitProtocol.STATUS_STOPPED,
                ConduitProtocol.STATUS_PERMISSION_MISSING,
                ConduitProtocol.STATUS_BLUETOOTH_OFF,
                ConduitProtocol.STATUS_NO_BONDED_PEER,
                ConduitProtocol.STATUS_NOT_INSTALLED,
                ConduitProtocol.STATUS_UNAVAILABLE,
                ConduitProtocol.STATUS_FAILED,
            )
        val mapped = statuses.map { status -> assertNotNull(linkStateLabelRes(status), "Missing label for $status") }
        assertEquals(statuses.size, mapped.distinct().size)
        assertNull(linkStateLabelRes("UnknownStatus"))
    }
}
