package com.vayunmathur.securemail.data

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.securemail.domain.mail.AddressValidator
import com.vayunmathur.securemail.domain.mail.KeyLookupPolicy
import com.vayunmathur.securemail.domain.pgp.PgpCrypto
import com.vayunmathur.securemail.network.KeyLookupHttp
import com.vayunmathur.securemail.network.MailSocket
import kotlinx.coroutines.CancellationException

/**
 * Sender public-key resolution shared by the receive path ([InboundStore])
 * and the send path (`MailViewModel.resolveTrust`, which keeps its own
 * trust-decision wrapper). Order: vault cache → live socket directory (own
 * domain) → WKD advanced/direct (external). Resolved keys are cached in the
 * vault for signature verification and future sends.
 */
object SenderKeys {
    private const val TAG = "SenderKeys"

    /**
     * Returns the armored public key for [address], or null when no WKD key
     * exists (caller sends/stores unencrypted instead — never an error).
     */
    suspend fun resolve(
        context: Context,
        address: String,
    ): String? = resolve(address, MailRepository.get(context.applicationContext))

    /**
     * Testable core of [resolve] over an injected [MailStore]; the directory
     * and WKD lookups default to the live socket/HTTPS implementations.
     * Own-directory lookup failure falls through to WKD or plaintext fallback.
     */
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun resolve(
        address: String,
        repo: MailStore,
        ownDirectory: suspend (String) -> MailSocket.KeyResult? = { MailSocket.getKey(it) },
        wkdFetch: suspend (String) -> String? = { KeyLookupHttp.fetchWkdKey(it) },
    ): String? {
        val clean = AddressValidator.extractAddress(address)
        if (clean.isEmpty()) return null
        repo.keyDao().get(clean)?.let { return it.armoredPublic }
        if (AddressValidator.isOwnDomain(clean)) {
            val hit =
                try {
                    ownDirectory(clean)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.status(TAG, "own-directory key lookup failed", e)
                    null
                }
            if (hit?.armoredPublic != null) {
                cacheKey(repo, clean, hit.armoredPublic, "OwnDirectory")
                return hit.armoredPublic
            }
        }
        KeyLookupPolicy.wkdProxyUrl(clean)?.let { url ->
            val wkd = wkdFetch(url)
            if (wkd != null) {
                cacheKey(repo, clean, wkd, "Wkd")
                return wkd
            }
        }
        return null
    }

    private suspend fun cacheKey(
        repo: MailStore,
        address: String,
        armor: String,
        source: String,
    ) {
        val fingerprint =
            runCatching { PgpCrypto.fingerprintHex(armor) }
                .onFailure { e -> Log.status(TAG, "fingerprint extraction failed for cached key", e) }
                .getOrNull()
                ?: return
        repo.keyDao().upsert(
            CachedKey(
                address = address,
                armoredPublic = armor,
                fingerprintHex = fingerprint,
                source = source,
                updatedMillis = System.currentTimeMillis(),
            ),
        )
    }
}
