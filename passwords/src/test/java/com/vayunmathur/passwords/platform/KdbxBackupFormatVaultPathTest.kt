package com.vayunmathur.passwords.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordRepository
import com.vayunmathur.passwords.data.VaultSession
import com.vayunmathur.passwords.sync.EntryMapper
import com.vayunmathur.passwords.sync.NativeKdbxCodec
import com.vayunmathur.testsupport.FakeAndroidKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * [KdbxBackupFormat] paths that reach the real Room vault over Robolectric's
 * framework SQLite driver and the native Rust KDBX codec.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KdbxBackupFormatVaultPathTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        FakeAndroidKeyStore.install()
        VaultSession.resetForTest()
        VaultSession.unlockFromPassphrase("test-passphrase")
    }

    @After fun tearDown() {
        VaultSession.resetForTest()
    }

    private fun format() = KdbxBackupFormat(PasswordRepository.get(app))

    @Test fun exportWithPasswordReadsVaultAndWritesKdbx() = runBlocking {
        val out = ByteArrayOutputStream()
        format().export(app, "pw", out)
        assertTrue(out.size() > 0, "expected non-empty KDBX export bytes")
    }

    @Test fun importWithPasswordEntryPersistsIntoRepository() = runBlocking {
        val entry = EntryMapper.toFields(
            Password(name = "Mail", username = "alice", password = "secret", syncId = "pw-1"),
        )
        val bytes = NativeKdbxCodec.write("pw", listOf(entry))!!
        format().import(app, "pw", ByteArrayInputStream(bytes))
        val passwords = PasswordRepository.get(app).getAllPasswords()
        assertTrue(passwords.any { it.name == "Mail" && it.username == "alice" && it.password == "secret" })
    }

    @Test fun importWithPasskeyEntryPersistsIntoRepository() = runBlocking {
        val entry = EntryMapper.toFields(
            Passkey(
                rpId = "example.com",
                rpName = "Example",
                credentialId = "cred-1",
                userName = "alice",
                privateKeyBytes = byteArrayOf(1, 2, 3),
                syncId = "pk-1",
            ),
        )
        val bytes = NativeKdbxCodec.write("pw", listOf(entry))!!
        format().import(app, "pw", ByteArrayInputStream(bytes))
        val passkeys = PasswordRepository.get(app).getAllPasskeys()
        assertTrue(passkeys.any { it.credentialId == "cred-1" && it.rpId == "example.com" })
    }
}
