// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import android.content.Context

/**
 * One claimed SimpleFIN Access URL (the secret itself lives in
 * [BankLinkTokenStore], keyed by this same [id] -- kept separate because a
 * single claim can list several real bank accounts, so a connection and
 * its links are different lifetimes: unlinking one account should not
 * necessarily throw away the claim backing the others).
 */
data class BankConnection(val id: String, val createdAt: String)

/**
 * One `(connection, simplefinAccountId) -> targetAccountGuid` pairing --
 * always a Saldima **BANK**-type account this round (no credit-card
 * linking). `lastSyncedAt` is `null` until the first successful "Sync now".
 */
data class BankLink(
    val id: String,
    val connectionId: String,
    val simplefinAccountId: String,
    val simplefinAccountName: String,
    val targetAccountGuid: String,
    val lastSyncedAt: String? = null,
)

/**
 * Plain (non-secret) local metadata for SimpleFIN connections and links --
 * deliberately separate from [BankLinkTokenStore], which holds the one
 * actual secret (the Access URL). Backed by a regular (unencrypted)
 * `SharedPreferences` file, the same tier as [SupporterStore]'s own
 * `isSupporter` flag.
 */
interface BankLinkStore {
    fun connections(): List<BankConnection>
    fun links(): List<BankLink>
    fun saveConnection(connection: BankConnection)
    fun saveLink(link: BankLink)
    fun removeLink(linkId: String)
    fun removeConnection(connectionId: String)
    fun updateLastSynced(linkId: String, timestamp: String)
}

class SharedPreferencesBankLinkStore(context: Context) : BankLinkStore {
    private val prefs = context.getSharedPreferences("saldima_bank_links", Context.MODE_PRIVATE)

    override fun connections(): List<BankConnection> =
        ids("connection_ids").mapNotNull { id ->
            val createdAt = prefs.getString("connection_${id}_createdAt", null) ?: return@mapNotNull null
            BankConnection(id, createdAt)
        }

    override fun links(): List<BankLink> =
        ids("link_ids").mapNotNull { id ->
            val connectionId = prefs.getString("link_${id}_connectionId", null) ?: return@mapNotNull null
            val simplefinAccountId = prefs.getString("link_${id}_simplefinAccountId", null) ?: return@mapNotNull null
            val simplefinAccountName = prefs.getString("link_${id}_simplefinAccountName", "") ?: ""
            val targetAccountGuid = prefs.getString("link_${id}_targetAccountGuid", null) ?: return@mapNotNull null
            val lastSyncedAt = prefs.getString("link_${id}_lastSyncedAt", null)
            BankLink(id, connectionId, simplefinAccountId, simplefinAccountName, targetAccountGuid, lastSyncedAt)
        }

    override fun saveConnection(connection: BankConnection) {
        addId("connection_ids", connection.id)
        prefs.edit().putString("connection_${connection.id}_createdAt", connection.createdAt).apply()
    }

    override fun saveLink(link: BankLink) {
        addId("link_ids", link.id)
        prefs.edit()
            .putString("link_${link.id}_connectionId", link.connectionId)
            .putString("link_${link.id}_simplefinAccountId", link.simplefinAccountId)
            .putString("link_${link.id}_simplefinAccountName", link.simplefinAccountName)
            .putString("link_${link.id}_targetAccountGuid", link.targetAccountGuid)
            .putString("link_${link.id}_lastSyncedAt", link.lastSyncedAt)
            .apply()
    }

    override fun removeLink(linkId: String) {
        removeId("link_ids", linkId)
        prefs.edit()
            .remove("link_${linkId}_connectionId")
            .remove("link_${linkId}_simplefinAccountId")
            .remove("link_${linkId}_simplefinAccountName")
            .remove("link_${linkId}_targetAccountGuid")
            .remove("link_${linkId}_lastSyncedAt")
            .apply()
    }

    override fun removeConnection(connectionId: String) {
        removeId("connection_ids", connectionId)
        prefs.edit().remove("connection_${connectionId}_createdAt").apply()
    }

    override fun updateLastSynced(linkId: String, timestamp: String) {
        prefs.edit().putString("link_${linkId}_lastSyncedAt", timestamp).apply()
    }

    private fun ids(key: String): List<String> =
        prefs.getString(key, "")!!.split(',').filter { it.isNotEmpty() }

    private fun addId(key: String, id: String) {
        val current = ids(key)
        if (id in current) return
        prefs.edit().putString(key, (current + id).joinToString(",")).apply()
    }

    private fun removeId(key: String, id: String) {
        prefs.edit().putString(key, ids(key).filter { it != id }.joinToString(",")).apply()
    }
}
