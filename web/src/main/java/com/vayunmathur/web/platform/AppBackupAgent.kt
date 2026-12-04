package com.vayunmathur.web.platform

import com.vayunmathur.library.room.SqlCipherDbCodec
import com.vayunmathur.library.util.BaseBackupAgent
import com.vayunmathur.web.data.webDbConfigs

/**
 * Stock-OS backup agent for the browser.
 *
 * Cloud backup uses key/value backup through this agent (declared in the
 * manifest without `fullBackupOnly`), and device-to-device transfer produces
 * the same payload through the platform's backup infrastructure, so both
 * channels carry exactly this content:
 *
 *  - [com.vayunmathur.web.data.DB_NAME], exported by [SqlCipherDbCodec] to a
 *    plaintext SQLite file inside the payload and re-encrypted under the
 *    restore device's own passphrase. The raw SQLCipher file is never copied:
 *    its passphrase is wrapped by the old device's non-exportable
 *    AndroidKeyStore key, so a raw copy could not be opened after restore.
 *    The database holds the user data worth preserving — bookmarks, folders,
 *    history, site permissions, downloads metadata, installed sites and
 *    per-site shield settings.
 *  - `web_prefs`: browser settings plus the serialized open-tab list. The
 *    tab URLs duplicate history already carried by the database, so this
 *    file adds no new category of data; excluding it would lose settings
 *    (search engine, shields defaults, cache/JS/desktop modes) instead.
 *
 * WebView's own profile (`app_webview/`: cookies, local storage, IndexedDB,
 * service workers, cache) is deliberately not carried by this agent or by
 * the data-extraction rules. Cookies are live session credentials and the
 * profile embeds device-bound session state, so transplanting it would
 * move signed-in sessions to a new device and could not be trusted to open
 * there. Sites are signed into again after a restore; the rest of that
 * profile is cache that rebuilds.
 */
class AppBackupAgent : BaseBackupAgent() {
    override val dbCodec = SqlCipherDbCodec

    override val prefNames: List<String> = listOf("web_prefs")

    override val dbConfigs: List<Pair<String, String>>
        get() = webDbConfigs(this)
}
