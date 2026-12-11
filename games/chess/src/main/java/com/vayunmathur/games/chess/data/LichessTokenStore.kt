package com.vayunmathur.games.chess.data

import android.content.Context
import com.vayunmathur.games.chess.platform.KeystoreTokenSealer
import com.vayunmathur.games.chess.platform.TokenSealer
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Persists the Lichess OAuth access token in the app's DataStore.
 *
 * The token authenticates every Board API call as a Bearer header via [authHeaders]; [clear]
 * drops it on sign-out or on [LichessAuthExpired] (HTTP 401). The lobby reads [usernameNow] for
 * its signed-in header without a network round-trip.
 *
 * The stored token is sealed with a non-exportable Android Keystore key (see
 * [KeystoreTokenSealer]): only ciphertext ever reaches the DataStore file, so the token
 * stays useless if that file leaves the device via backup or device transfer. A sealed
 * value that no longer decrypts (restored on a new device, lost key) reads as signed-out.
 * Legacy plaintext tokens from before sealing are used once and rewritten sealed.
 */
class LichessTokenStore(context: Context) {

    private val store = DataStoreUtils.getInstance(context.applicationContext)

    /** Shared constants and helpers for LichessTokenStore. */
    companion object {
        private const val KEY_ACCESS_TOKEN = "lichess_access_token"
        private const val KEY_USERNAME = "lichess_username"
        private const val KEY_USER_ID = "lichess_user_id"

        private const val KEY_ALIAS = "games_chess_lichess_token_key"
        private const val AUTH_SCHEME = "Bearer "
        private const val TAG = "LichessTokenStore"

        /** Test seam: Robolectric has no AndroidKeyStore; tests install a fake sealer here. */
        internal var sealerForTest: TokenSealer? = null
    }

    /** Emits the unsealed access token when set; silent before sign-in / after [clear]. */
    val token: Flow<String> = store.stringFlow(KEY_ACCESS_TOKEN)
        .map { raw -> unsealAndMigrate(raw).orEmpty() }
        .distinctUntilChanged()

    /** Emits the verified Lichess username from the last `/api/account` check. */
    val username: Flow<String> = store.stringFlow(KEY_USERNAME)

    /**
     * Unseals a stored token value on [Dispatchers.IO]: empty stays null, an undecryptable
     * sealed value becomes null (signed-out), and a legacy plaintext value is rewritten
     * sealed in place if the stored entry has not changed since the read.
     */
    private suspend fun unsealAndMigrate(raw: String): String? {
        if (raw.isEmpty()) return null
        val sealer = activeSealer()
        val plain = withContext(Dispatchers.IO) { sealer.unseal(raw) } ?: return null
        if (!sealer.isSealed(raw)) {
            val sealed = withContext(Dispatchers.IO) { sealer.seal(plain) }
            if (sealed != null && store.getStringAwait(KEY_ACCESS_TOKEN) == raw) {
                store.setString(KEY_ACCESS_TOKEN, sealed)
            }
        }
        return plain.takeIf { it.isNotEmpty() }
    }

    private val defaultSealer by lazy { KeystoreTokenSealer(KEY_ALIAS) }

    private fun activeSealer(): TokenSealer = sealerForTest ?: defaultSealer

    /** Snapshot for one-shot reads (sign-in finish, API header build, VM init). */
    suspend fun tokenNow(): String? {
        val raw = store.getStringAwait(KEY_ACCESS_TOKEN)?.takeIf { it.isNotEmpty() } ?: return null
        return unsealAndMigrate(raw)
    }

    /** Snapshot of the stored username (lobby header without a network round-trip). */
    suspend fun usernameNow(): String? = store.getStringAwait(KEY_USERNAME)?.takeIf { it.isNotEmpty() }

    /** Authorization header for Lichess API calls; empty when signed out. */
    suspend fun authHeaders(): Map<String, String> {
        val token = tokenNow() ?: return emptyMap()
        return mapOf("Authorization" to AUTH_SCHEME + token)
    }

    suspend fun saveToken(token: String) {
        if (token.isEmpty()) {
            store.setString(KEY_ACCESS_TOKEN, "")
            return
        }
        val sealed = withContext(Dispatchers.IO) { activeSealer().seal(token) }
        if (sealed == null) {
            // Never persist the token in plaintext; a failed seal keeps the previous value.
            Log.error(TAG, "Sealing failed; Lichess token not persisted")
            return
        }
        store.setString(KEY_ACCESS_TOKEN, sealed)
    }

    suspend fun saveUsername(username: String) {
        store.setString(KEY_USERNAME, username)
    }

    suspend fun saveUserId(userId: String) {
        store.setString(KEY_USER_ID, userId)
    }

    /** Snapshot of the stored Lichess user id (resolves my color in `gameFull`). */
    suspend fun userIdNow(): String? = store.getStringAwait(KEY_USER_ID)?.takeIf { it.isNotEmpty() }

    /** Drops the token and username; the lobby returns to the signed-out state. */
    suspend fun clear() {
        store.setString(KEY_ACCESS_TOKEN, "")
        store.setString(KEY_USERNAME, "")
        store.setString(KEY_USER_ID, "")
    }
}
