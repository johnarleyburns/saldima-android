// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * The `TokenStore` port CLAUDE.md's test-first section already names
 * alongside `Clock`/`IdGenerator`, but -- until this feature -- this app
 * had no secure-storage usage anywhere (no `EncryptedSharedPreferences`,
 * no Android Keystore). This is its first real consumer: SimpleFIN's
 * permanent Access URL (HTTP Basic Auth baked in -- effectively a bank
 * credential) is the one secret this app now needs to keep at rest,
 * keyed by the connection id that owns it. Sync is always a manual,
 * user-tapped action (never a background job), so this is only ever read
 * while the user is actively present and has just tapped "Sync now" or
 * "Link a bank account" -- never decrypted for autonomous/unattended use.
 */
interface BankLinkTokenStore {
    fun get(connectionId: String): String?
    fun put(connectionId: String, accessUrl: String)
    fun remove(connectionId: String)
}

/**
 * Real implementation: Android Keystore-backed `EncryptedSharedPreferences`
 * (`androidx.security.crypto`, Apache-2.0). A thin platform adapter with no
 * logic of its own to unit test -- same tier as [SystemClock], which this
 * repo also leaves untested on the JVM for the same reason (it wraps a
 * platform API, not business logic).
 *
 * Note: as of `security-crypto` 1.1.0, Google has deprecated this whole API
 * in favour of using the Android Keystore directly -- but the library still
 * ships, still works, and is still Apache-2.0; this is a pragmatic choice
 * to avoid hand-rolling Keystore `Cipher` plumbing for one string value. A
 * future migration to a direct-Keystore implementation stays
 * interface-compatible with [BankLinkTokenStore], so nothing else changes.
 */
class EncryptedBankLinkTokenStore(context: Context) : BankLinkTokenStore {
    private val prefs = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "saldima_bank_link_tokens",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override fun get(connectionId: String): String? = prefs.getString(connectionId, null)

    override fun put(connectionId: String, accessUrl: String) {
        prefs.edit().putString(connectionId, accessUrl).apply()
    }

    override fun remove(connectionId: String) {
        prefs.edit().remove(connectionId).apply()
    }
}
