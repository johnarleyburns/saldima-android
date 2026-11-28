// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import guru.parso.saldima.core.Guid
import guru.parso.saldima.core.ImportResult
import guru.parso.saldima.core.SimplefinAccount
import guru.parso.saldima.core.SnapshotAccount
import guru.parso.saldima.core.mapSimplefinToImportRows
import guru.parso.saldima.core.parseSimplefinAccountsResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * "Linked bank accounts" (SimpleFIN bank-account linking, issue: bank
 * linking) -- the first list-style section in Settings. Bank accounts
 * only this round (no credit-card linking: SimpleFIN's own protocol has
 * no account-type field at all, and the owner's call was bank accounts
 * only regardless). Sync is always a manual, user-tapped action -- "Sync
 * now" fetches that one connection's accounts (real HTTP, off the main
 * thread) only while the user is tapping it, maps the linked account's
 * transactions to `ImportRow`s (`ImportSimplefin.kt`), and lands on the
 * same unmodified `ImportStatementScreen` mapping/duplicate-preview/commit
 * pipeline a file-based import already uses. Never scheduled, never
 * automatic -- this app still has no `WorkManager` anywhere.
 */
@Composable
fun BankLinkSection(
    repository: BookRepository,
    tokenStore: BankLinkTokenStore,
    linkStore: BankLinkStore,
    bankLinkService: BankLinkService,
) {
    val clock = remember { SystemClock() }
    val scope = rememberCoroutineScope()
    var links by remember { mutableStateOf(linkStore.links()) }
    var showLinkFlow by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var syncingLinkId by remember { mutableStateOf<String?>(null) }
    var syncReady by remember { mutableStateOf<Pair<BankLink, ImportResult>?>(null) }

    val snapshot = repository.snapshot
    val bankAccounts = remember(snapshot) {
        (snapshot?.accounts ?: emptyList())
            .filter { it.type == "BANK" && !it.placeholder && !it.hidden }
            .sortedBy { it.name.lowercase() }
    }

    Text("Linked bank accounts", style = MaterialTheme.typography.titleMedium)
    Text(
        "Bank accounts only, via SimpleFIN (simplefin.org) -- you pay SimpleFIN directly for your own access token. Sync is always a manual tap here, never automatic.",
        style = MaterialTheme.typography.bodySmall,
    )
    Spacer(Modifier.height(8.dp))

    if (links.isEmpty()) {
        Text("No linked bank accounts yet.", style = MaterialTheme.typography.bodyMedium)
    } else {
        for (link in links) {
            val targetName = (snapshot?.accounts ?: emptyList())
                .firstOrNull { it.guid.raw == link.targetAccountGuid }?.name ?: "(account not found)"
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${link.simplefinAccountName} → $targetName")
                    Text(
                        link.lastSyncedAt?.let { "Last synced $it" } ?: "Never synced",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                TextButton(
                    enabled = syncingLinkId == null,
                    onClick = {
                        error = null
                        syncingLinkId = link.id
                        scope.launch {
                            try {
                                val accessUrl = tokenStore.get(link.connectionId)
                                    ?: throw BankLinkException("This connection's credential is missing; unlink and link again.")
                                val accounts = withContext(Dispatchers.IO) {
                                    parseSimplefinAccountsResponse(bankLinkService.fetchAccountsJson(accessUrl))
                                }
                                val account = accounts.firstOrNull { it.id == link.simplefinAccountId }
                                    ?: throw BankLinkException("SimpleFIN no longer lists that account.")
                                syncReady = link to mapSimplefinToImportRows(account)
                            } catch (failure: Exception) {
                                error = failure.message ?: "Could not sync that account."
                            } finally {
                                syncingLinkId = null
                            }
                        }
                    },
                ) { Text(if (syncingLinkId == link.id) "Syncing…" else "Sync now") }
                TextButton(
                    enabled = syncingLinkId == null,
                    onClick = {
                        linkStore.removeLink(link.id)
                        val stillUsed = linkStore.links().any { it.connectionId == link.connectionId }
                        if (!stillUsed) {
                            tokenStore.remove(link.connectionId)
                            linkStore.removeConnection(link.connectionId)
                        }
                        links = linkStore.links()
                    },
                ) { Text("Unlink") }
            }
            HorizontalDivider()
        }
    }
    Spacer(Modifier.height(8.dp))
    Button(onClick = { error = null; showLinkFlow = true }, enabled = snapshot != null) {
        Text("Link a bank account")
    }
    if (snapshot == null) {
        Text("Open a book first.", style = MaterialTheme.typography.bodySmall)
    }
    error?.let {
        Spacer(Modifier.height(4.dp))
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }

    if (showLinkFlow) {
        LinkBankAccountDialog(
            bankAccounts = bankAccounts,
            bankLinkService = bankLinkService,
            onDismiss = { showLinkFlow = false },
            onLinked = { accountsToLink, connectionId, accessUrl ->
                tokenStore.put(connectionId, accessUrl)
                linkStore.saveConnection(BankConnection(connectionId, clock.todayIso()))
                for ((simplefinAccount, targetGuid) in accountsToLink) {
                    linkStore.saveLink(
                        BankLink(
                            id = UUID.randomUUID().toString(),
                            connectionId = connectionId,
                            simplefinAccountId = simplefinAccount.id,
                            simplefinAccountName = simplefinAccount.name,
                            targetAccountGuid = targetGuid.raw,
                        ),
                    )
                }
                links = linkStore.links()
                showLinkFlow = false
            },
            onError = { error = it; showLinkFlow = false },
        )
    }

    syncReady?.let { (link, result) ->
        val targetAccount = (snapshot?.accounts ?: emptyList()).firstOrNull { it.guid.raw == link.targetAccountGuid }
        if (targetAccount == null) {
            syncReady = null
            error = "That linked account no longer exists in this book."
        } else {
            Dialog(onDismissRequest = { syncReady = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                ImportStatementScreen(
                    repository = repository,
                    targetAccount = targetAccount,
                    initialResult = result,
                    onDone = {
                        linkStore.updateLastSynced(link.id, clock.todayIso())
                        links = linkStore.links()
                        syncReady = null
                    },
                    onCancel = { syncReady = null },
                )
            }
        }
    }
}

/**
 * Two-step dialog: claim a Setup Token (one real network round trip --
 * off the main thread, `Dispatchers.IO` -- this app's first), then pick a
 * target Saldima account for however many of the claimed SimpleFIN
 * accounts the user wants to link right now. One claim can list several
 * real accounts; the user only pastes the token once per bank login.
 */
@Composable
private fun LinkBankAccountDialog(
    bankAccounts: List<SnapshotAccount>,
    bankLinkService: BankLinkService,
    onDismiss: () -> Unit,
    onLinked: (List<Pair<SimplefinAccount, Guid>>, connectionId: String, accessUrl: String) -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var setupToken by remember { mutableStateOf("") }
    var claiming by remember { mutableStateOf(false) }
    var claimError by remember { mutableStateOf<String?>(null) }
    var claimedAccessUrl by remember { mutableStateOf<String?>(null) }
    var simplefinAccounts by remember { mutableStateOf<List<SimplefinAccount>>(emptyList()) }
    var targetSelections by remember { mutableStateOf<Map<String, Guid?>>(emptyMap()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link a bank account") },
        text = {
            Column {
                val accessUrl = claimedAccessUrl
                if (accessUrl == null) {
                    Text(
                        "Paste the one-time setup token from your bank's SimpleFIN page (simplefin.org). It's used only now, while you're here.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        setupToken,
                        { setupToken = it },
                        label = { Text("Setup token") },
                        singleLine = true,
                    )
                    claimError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                } else {
                    Text(
                        "Pick a Saldima bank account for each SimpleFIN account you want to link (leave the rest as \"Don't link\"):",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    for (simplefinAccount in simplefinAccounts) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(simplefinAccount.name, Modifier.weight(1f))
                            TargetAccountPicker(
                                eligibleAccounts = bankAccounts,
                                selected = targetSelections[simplefinAccount.id],
                                onSelect = { guid ->
                                    targetSelections = targetSelections + (simplefinAccount.id to guid)
                                },
                            )
                        }
                    }
                    if (bankAccounts.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "This book has no bank-type account yet; add one first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (claimedAccessUrl == null) {
                TextButton(
                    enabled = !claiming && setupToken.isNotBlank(),
                    onClick = {
                        claiming = true
                        claimError = null
                        scope.launch {
                            try {
                                val accessUrl = withContext(Dispatchers.IO) { bankLinkService.claimSetupToken(setupToken) }
                                val accounts = withContext(Dispatchers.IO) {
                                    parseSimplefinAccountsResponse(bankLinkService.fetchAccountsJson(accessUrl))
                                }
                                claimedAccessUrl = accessUrl
                                simplefinAccounts = accounts
                            } catch (failure: Exception) {
                                claimError = failure.message ?: "Could not claim that setup token."
                            } finally {
                                claiming = false
                            }
                        }
                    },
                ) { Text(if (claiming) "Claiming…" else "Claim") }
            } else {
                TextButton(onClick = {
                    val accessUrl = claimedAccessUrl ?: return@TextButton
                    val chosen = simplefinAccounts.mapNotNull { account ->
                        targetSelections[account.id]?.let { guid -> account to guid }
                    }
                    if (chosen.isEmpty()) {
                        onError("Pick at least one account to link.")
                        return@TextButton
                    }
                    onLinked(chosen, UUID.randomUUID().toString(), accessUrl)
                }) { Text("Save") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Same minimal dropdown shape as `ImportStatementScreen.kt`'s own
 * file-private `CategoryAccountPicker` -- kept as its own small
 * file-private copy rather than widening either, the same tradeoff
 * `ReconcileScreen.kt` already documents for its own file-private helper.
 */
@Composable
private fun TargetAccountPicker(
    eligibleAccounts: List<SnapshotAccount>,
    selected: Guid?,
    onSelect: (Guid?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = eligibleAccounts.firstOrNull { it.guid == selected }?.name ?: "Don't link"
    Button(onClick = { expanded = true }) { Text(selectedName) }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        DropdownMenuItem(
            text = { Text("Don't link") },
            onClick = { onSelect(null); expanded = false },
        )
        for (account in eligibleAccounts) {
            DropdownMenuItem(
                text = { Text(account.name) },
                onClick = { onSelect(account.guid); expanded = false },
            )
        }
    }
}
