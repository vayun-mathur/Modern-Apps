package com.vayunmathur.rageshake.intents

import android.content.ComponentName
import android.content.Intent
import android.os.Message
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.library.rageshake.RageshakeContract
import com.vayunmathur.rageshake.service.RageshakeService
import com.vayunmathur.rageshake.service.RageshakeTestHarness
import com.vayunmathur.rageshake.service.TestClientMessenger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end IPC contract tests covering [RageshakeContract] and
 * [RageshakeServiceContract] validation, invalid bind rejection, and
 * malformed Messenger payload handling against the live [RageshakeService].
 */
@RunWith(AndroidJUnit4::class)
class RageshakeContractE2eTest {
    @After
    fun tearDown() {
        RageshakeTestHarness.awaitServiceDestroyed()
    }

    @Test
    fun contractConstants_matchExpectedProtocolValues() {
        assertEquals(
            "com.vayunmathur.maos.action.RAGESHAKE_SERVICE",
            RageshakeContract.ACTION_RAGESHAKE_SERVICE,
        )
        assertEquals(1, RageshakeContract.MSG_REGISTER)
        assertEquals(2, RageshakeContract.MSG_UNREGISTER)
        assertEquals(3, RageshakeContract.MSG_SHAKE)
        assertEquals(
            3,
            setOf(
                RageshakeContract.MSG_REGISTER,
                RageshakeContract.MSG_UNREGISTER,
                RageshakeContract.MSG_SHAKE,
            ).size,
        )
    }

    @Test
    fun isValidBindIntent_acceptsOnlyExactAction() {
        assertTrue(RageshakeServiceContract.isValidBindIntent(Intent(RageshakeContract.ACTION_RAGESHAKE_SERVICE)))
        assertFalse(RageshakeServiceContract.isValidBindIntent(null))
        assertFalse(RageshakeServiceContract.isValidBindIntent(Intent()))
        assertFalse(RageshakeServiceContract.isValidBindIntent(Intent("com.vayunmathur.maos.action.WRONG")))
        assertFalse(
            RageshakeServiceContract.isValidBindIntent(
                Intent("${RageshakeContract.ACTION_RAGESHAKE_SERVICE} "),
            ),
        )
        assertFalse(
            RageshakeServiceContract.isValidBindIntent(
                Intent(RageshakeContract.ACTION_RAGESHAKE_SERVICE.lowercase()),
            ),
        )
    }

    @Test
    fun parseMessage_validatesRegisterUnregisterAndRejectsMalformedPayloads() {
        TestClientMessenger("contract-parse-client").use { client ->
            val registerMsg = Message.obtain(null, RageshakeContract.MSG_REGISTER).apply { replyTo = client.messenger }
            assertEquals(
                RageshakeServiceContract.Command.Register(client.messenger),
                RageshakeServiceContract.parseMessage(registerMsg),
            )

            val unregisterMsg =
                Message.obtain(null, RageshakeContract.MSG_UNREGISTER).apply { replyTo = client.messenger }
            assertEquals(
                RageshakeServiceContract.Command.Unregister(client.messenger),
                RageshakeServiceContract.parseMessage(unregisterMsg),
            )

            assertNull(RageshakeServiceContract.parseMessage(Message.obtain(null, RageshakeContract.MSG_REGISTER)))
            assertNull(RageshakeServiceContract.parseMessage(Message.obtain(null, RageshakeContract.MSG_UNREGISTER)))

            for (invalidWhat in listOf(0, -1, RageshakeContract.MSG_SHAKE, 4, 999)) {
                val invalidMsg = Message.obtain(null, invalidWhat).apply { replyTo = client.messenger }
                assertNull(
                    "Code $invalidWhat must be rejected by parseMessage",
                    RageshakeServiceContract.parseMessage(invalidMsg),
                )
            }
        }
    }

    @Test
    fun bindService_withWrongAction_receivesNullBinding() {
        val context = RageshakeTestHarness.targetContext()
        val intent =
            Intent("com.vayunmathur.rageshake.INVALID_ACTION")
                .setComponent(ComponentName(context.packageName, RageshakeService::class.java.name))
        RageshakeTestHarness.bindExpectingNullBinding(context, intent)
    }

    @Test
    fun bindService_withMissingAction_receivesNullBinding() {
        val context = RageshakeTestHarness.targetContext()
        val intent = Intent().setComponent(ComponentName(context.packageName, RageshakeService::class.java.name))
        RageshakeTestHarness.bindExpectingNullBinding(context, intent)
    }

    @Test
    fun boundService_ignoresMalformedAndUnknownMessagesWithoutRegistering() {
        val context = RageshakeTestHarness.targetContext()
        TestClientMessenger("malformed-probe-client").use { client ->
            RageshakeTestHarness.bindService(context).use { session ->
                session.sendCommand(RageshakeContract.MSG_REGISTER, replyTo = null)
                session.sendCommand(RageshakeContract.MSG_UNREGISTER, replyTo = null)
                session.sendCommand(RageshakeContract.MSG_SHAKE, replyTo = client.messenger)
                session.sendCommand(999, replyTo = client.messenger)
                session.sendCommand(0, replyTo = client.messenger)
                session.unregister(client.messenger)

                assertEquals(0, session.clientCount())
                assertFalse(session.isSensorRegistered())
                client.flush()
                assertTrue("Malformed inbound messages must not produce replies", client.messages.isEmpty())
            }
        }
    }
}
