package com.vayunmathur.passwords.platform

import android.content.Context
import android.os.Bundle
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.passwords.data.Passkey
import com.vayunmathur.passwords.data.PasskeyDao
import com.vayunmathur.passwords.data.Password
import com.vayunmathur.passwords.data.PasswordDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression: a credential whose identity lives in the email field (the shape
 * the autofill-save path itself creates for an email-shaped username) must be
 * offered by Credential Manager under that email, not under its display name,
 * and the assertion path must hand the caller that same identity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PasswordCredentialIdentityTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private class FakePasskeyDao : PasskeyDao() {
        override fun getAllFlow(): Flow<List<Passkey>> = flowOf(emptyList())

        override suspend fun getAll(): List<Passkey> = emptyList()

        override suspend fun getByRpId(rpId: String): List<Passkey> = emptyList()

        override suspend fun getByCredentialId(credentialId: String): Passkey? = null

        override suspend fun getBySyncId(syncId: String): Passkey? = null

        override suspend fun getUpdatedSince(since: Long): List<Passkey> = emptyList()

        override suspend fun upsertRaw(passkey: Passkey): Long = passkey.id

        override suspend fun delete(passkey: Passkey): Int = 0

        override suspend fun deleteBySyncId(syncId: String): Int = 0

        override suspend fun deleteAll() = Unit
    }

    private class FakePasswordDao(
        private val rows: List<Password>,
    ) : PasswordDao() {
        override suspend fun getAutofillIndex(): List<com.vayunmathur.passwords.data.AutofillIndexEntry> =
            rows.map {
                com.vayunmathur.passwords.data
                    .AutofillIndexEntry(it.id, it.name, it.websites)
            }

        override fun getAllFlow(): Flow<List<Password>> = flowOf(rows)

        override suspend fun getAll(): List<Password> = rows

        override fun getByIdFlow(id: Long): Flow<Password?> = flowOf(rows.firstOrNull { it.id == id })

        override suspend fun getById(id: Long): Password? = rows.firstOrNull { it.id == id }

        override suspend fun getBySyncId(syncId: String): Password? = null

        override suspend fun getUpdatedSince(since: Long): List<Password> = emptyList()

        override suspend fun upsertRaw(value: Password): Long = value.id

        override suspend fun delete(value: Password): Int = 0

        override suspend fun deleteBySyncId(syncId: String): Int = 0

        override suspend fun deleteAll() = Unit
    }

    @Test fun emailOnlyPasswordIsOfferedUnderItsEmail() =
        runBlocking {
            // Exact row newAutofillSavedPassword builds for username "alice@example.com":
            // username blank, identity in email, generic display name.
            val saved =
                newAutofillSavedPassword(
                    username = "alice@example.com",
                    password = "pw-value",
                    targetPackage = null,
                    targetWebDomain = "bank.example.com",
                )
            val response =
                buildGetCredentialResponse(
                    ctx,
                    listOf(BeginGetPasswordOption(emptySet(), Bundle(), "req-email-only")),
                    FakePasskeyDao(),
                    FakePasswordDao(listOf(saved.copy(id = 7))),
                )
            assertEquals(1, response.credentialEntries.size)
            val entry = response.credentialEntries.single() as PasswordCredentialEntry
            assertEquals("alice@example.com", entry.username.toString())
        }

    @Test fun identityPrefersUsernameOverEmail() {
        val row = Password(username = "alice", email = "alice@example.com")
        assertEquals("alice", passwordCredentialIdentity(row))
    }

    @Test fun identityFallsBackToEmailWhenUsernameBlank() {
        // Rows built by autofill save for an email-shaped username, CSV rows
        // with only an email column, and hand-made email-only entries all
        // carry the identity here and nowhere else.
        val row = Password(username = "", email = "alice@example.com", name = "Saved Login")
        assertEquals("alice@example.com", passwordCredentialIdentity(row))
    }

    @Test fun identityIsBlankWhenRowHasNoIdentity() {
        assertEquals("", passwordCredentialIdentity(Password(name = "No identity")))
    }
}
