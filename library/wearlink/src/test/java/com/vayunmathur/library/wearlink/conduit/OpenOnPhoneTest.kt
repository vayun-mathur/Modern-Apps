package com.vayunmathur.library.wearlink.conduit

import android.content.Intent
import com.vayunmathur.library.wearlink.camera.WearCameraOp
import com.vayunmathur.library.wearlink.camera.WearCameraProtocol
import com.vayunmathur.library.wearlink.camera.WearOpKind
import com.vayunmathur.library.wearlink.camera.encodeWearCameraOp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpenOnPhoneTest {
    @Test
    fun `suffix paths and camera ops are open requests, other traffic is not`() {
        assertTrue(OpenOnPhoneContract.isOpenRequest("/notes/open-on-phone", ByteArray(0)))
        assertTrue(OpenOnPhoneContract.isOpenRequest("/clock/open-on-phone", "42".encodeToByteArray()))
        assertFalse(OpenOnPhoneContract.isOpenRequest("/notes/op", ByteArray(0)))
        assertFalse(OpenOnPhoneContract.isOpenRequest("/notes/snapshot", ByteArray(0)))
        val openOp = encodeWearCameraOp(WearCameraOp(WearOpKind.OPEN_ON_PHONE))
        val shutterOp = encodeWearCameraOp(WearCameraOp(WearOpKind.SHUTTER))
        assertTrue(OpenOnPhoneContract.isOpenRequest(WearCameraProtocol.OP_PATH, openOp))
        assertFalse(OpenOnPhoneContract.isOpenRequest(WearCameraProtocol.OP_PATH, shutterOp))
    }

    @Test
    fun `routing extracts appId entity and target package`() {
        assertEquals("todo", OpenOnPhoneContract.appIdForPath("/todo/open-on-phone"))
        assertEquals(
            "task-7",
            OpenOnPhoneContract.entityIdFor("/todo/open-on-phone", "task-7".encodeToByteArray()),
        )
        assertEquals("", OpenOnPhoneContract.entityIdFor(WearCameraProtocol.OP_PATH, ByteArray(0)))
        assertEquals(
            "com.vayunmathur.todo",
            OpenOnPhoneContract.targetPackage("todo", emptyMap()),
        )
        assertEquals(
            "com.example.custom",
            OpenOnPhoneContract.targetPackage("todo", mapOf("todo" to "com.example.custom")),
        )
    }

    @Test
    fun `only the addressed app handles the broadcast`() {
        assertTrue(OpenOnPhoneContract.shouldHandle(OpenOnPhoneContract.ACTION, "notes", "notes"))
        assertFalse(OpenOnPhoneContract.shouldHandle(OpenOnPhoneContract.ACTION, "clock", "notes"))
        assertFalse(OpenOnPhoneContract.shouldHandle(OpenOnPhoneContract.ACTION, null, "notes"))
        assertFalse(OpenOnPhoneContract.shouldHandle(ConduitSync.ACTION, "notes", "notes"))
        assertFalse(OpenOnPhoneContract.shouldHandle(null, "notes", "notes"))
    }

    @Test
    fun `launch spec carries new task, the component and the entity extra`() {
        val spec = OpenOnPhoneContract.launchSpec("com.vayunmathur.notes.MainActivity", "note-3")
        assertEquals("com.vayunmathur.notes.MainActivity", spec.activityClassName)
        assertEquals("note-3", spec.entityId)
        assertTrue(spec.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(spec.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(spec.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
    }
}
