// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import guru.parso.saldima.core.Guid
import guru.parso.saldima.core.Money
import guru.parso.saldima.core.SnapshotAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * `AccountsScreen.kt` and `JournalScreen.kt` each already have their own
 * file-private copy of this exact parser; this one stays file-private too
 * rather than widening either (and colliding with the other) just to share
 * six lines across files.
 */
private fun parseStatementBalanceCents(text: String): Long? {
    val pieces = text.trim().split('.')
    if (pieces.size > 2) return null
    val whole = pieces[0].toLongOrNull() ?: return null
    val fraction = pieces.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toLongOrNull() ?: 0L
    if (pieces.size == 2 && pieces[1].length > 2) return null
    return whole * 100 + fraction
}

/**
 * Top-level "Reconcile" tab (CLAUDE.md issue #56): a plain list of
 * accounts so reconcile is reachable from the bottom tab bar, instead of
 * being buried in each account's row menu on the Accounts screen (which
 * still offers the same "Reconcile" item too, for anyone already there).
 */
@Composable
fun ReconcileScreen(repository: BookRepository) {
    LaunchedEffect(Unit) { repository.loadExisting() }
    val snapshot = repository.snapshot

    var reconciling by remember { mutableStateOf<SnapshotAccount?>(null) }
    var importingStatement by remember { mutableStateOf<SnapshotAccount?>(null) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Reconcile", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        if (snapshot == null) {
            Text(
                repository.error ?: "Open a .gnucash file on the Accounts tab first.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }

        val rows = flattenAccounts(snapshot.accounts)
        LazyColumn(Modifier.fillMaxSize()) {
            items(rows.size) { index ->
                val row = rows[index]
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { reconciling = row.account }
                        .padding(start = (row.depth * 16).dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(row.account.name, style = MaterialTheme.typography.bodyLarge)
                }
                HorizontalDivider()
            }
        }
    }

    reconciling?.let { account ->
        ReconcileDialog(
            repository,
            account,
            onDismiss = { reconciling = null },
            onImportStatement = {
                importingStatement = account
                reconciling = null
            },
        )
    }
    importingStatement?.let { account ->
        ImportStatementScreen(
            repository = repository,
            targetAccount = account,
            onDone = {
                importingStatement = null
                reconciling = account
            },
            onCancel = {
                importingStatement = null
                reconciling = account
            },
        )
    }
}

/**
 * The same action as desktop GnuCash's Reconcile window: check off every
 * split that appears on the bank statement, then finish once the cleared
 * total matches the statement's ending balance -- distinct from bank
 * integration/auto-feeds, which stays out of scope. `onImportStatement`
 * is the statement importer's entry point (issue #56): bulk-check a whole
 * file's worth of matching splits instead of one at a time.
 *
 * "View statement (PDF)…" is a second, independent entry point (no PDF
 * auto-parsing anywhere anymore): pick a PDF and this same dialog switches
 * into a combined layout, the statement rendered page-by-page underneath a
 * small "Add transaction" mini-form, so reading a line off the statement
 * and typing it in both happen without leaving this screen. A posted
 * transaction shows up immediately in the checklist above, exactly like
 * any other entry, since it goes through the same `repository.post` that
 * posts everything else.
 */
@Composable
internal fun ReconcileDialog(
    repository: BookRepository,
    account: SnapshotAccount,
    onDismiss: () -> Unit,
    onImportStatement: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snapshot = repository.snapshot
    val clock = remember { SystemClock() }
    var statementDate by remember { mutableStateOf(clock.todayIso()) }
    var statementBalance by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    var statementPdfUri by remember { mutableStateOf<Uri?>(null) }
    var pdfPages by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var pdfError by remember { mutableStateOf<String?>(null) }
    var pdfLoading by remember { mutableStateOf(false) }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        statementPdfUri = uri
        pdfError = null
        pdfPages = emptyList()
        pdfLoading = true
        scope.launch {
            try {
                pdfPages = withContext(Dispatchers.IO) { renderPdfPages(context, uri) }
            } catch (failure: Exception) {
                pdfError = "That PDF could not be shown: ${failure.message}"
            } finally {
                pdfLoading = false
            }
        }
    }

    val rows = remember(snapshot) {
        (snapshot?.transactions ?: emptyList()).flatMap { transaction ->
            transaction.splits
                .filter { it.accountGuid == account.guid && it.reconcileState != "y" }
                .mapNotNull { split -> split.guid?.let { Triple(transaction, it, split.value) } }
        }
    }
    val states = remember(snapshot, account.guid) {
        (snapshot?.transactions ?: emptyList()).flatMap { transaction ->
            transaction.splits.filter { it.accountGuid == account.guid }
        }.associateBy { it.guid }
    }
    val cleared = rows.filter { (_, splitGuid, _) -> states[splitGuid]?.reconcileState == "c" }
    val clearedTotal = cleared.fold(Money.ZERO) { sum, (_, _, value) -> Money.add(sum, value) }
    val eligibleAccounts = remember(snapshot) {
        (snapshot?.accounts ?: emptyList()).filter { it.type != "ROOT" }.sortedBy { it.name.lowercase() }
    }

    val topContent: @Composable () -> Unit = {
        Text(
            "Check off every transaction that appears on your statement. The cleared total must match the statement's ending balance before you can finish.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        Row {
            TextButton(onClick = onImportStatement) { Text("Import statement…") }
            TextButton(onClick = { pdfPicker.launch(arrayOf("application/pdf")) }) { Text("View statement (PDF)…") }
        }
        OutlinedTextField(
            statementDate,
            { statementDate = it },
            label = { Text("Statement date") },
            singleLine = true,
        )
        OutlinedTextField(
            statementBalance,
            { statementBalance = it },
            label = { Text("Statement ending balance") },
            singleLine = true,
        )
        Text("Cleared total so far: ${clearedTotal.formatted(100)}", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        AddTransactionMiniForm(repository, account, eligibleAccounts)
        Spacer(Modifier.height(8.dp))
        if (rows.isEmpty()) {
            Text("Nothing left to reconcile.", style = MaterialTheme.typography.bodyMedium)
        } else {
            for ((transaction, splitGuid, value) in rows) {
                val checked = states[splitGuid]?.reconcileState == "c"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { isChecked ->
                            repository.setSplitReconcileState(
                                transaction.guid,
                                splitGuid,
                                if (isChecked) "c" else "n",
                            )
                        },
                    )
                    Text("${transaction.date} · ${transaction.description}")
                    Spacer(Modifier.weight(1f))
                    Text(value.formatted(100))
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reconcile ${account.name}") },
        text = {
            val pdfUri = statementPdfUri
            if (pdfUri == null) {
                Column { topContent() }
            } else {
                // Fixed-height split so both halves can scroll independently
                // -- an AlertDialog's own content has no bounded height to
                // divide with Modifier.weight otherwise.
                Column(Modifier.height(520.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { topContent() }
                    HorizontalDivider()
                    Spacer(Modifier.height(4.dp))
                    Text("Statement", style = MaterialTheme.typography.titleSmall)
                    when {
                        pdfError != null -> Text(pdfError!!, color = MaterialTheme.colorScheme.error)
                        pdfLoading || pdfPages.isEmpty() -> Text(
                            "Loading statement…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        else -> LazyColumn(Modifier.weight(1f)) {
                            items(pdfPages.size) { index ->
                                Image(
                                    bitmap = pdfPages[index].asImageBitmap(),
                                    contentDescription = "Statement page ${index + 1}",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                    TextButton(onClick = {
                        statementPdfUri = null
                        pdfPages = emptyList()
                        pdfError = null
                    }) { Text("Done viewing statement") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cents = parseStatementBalanceCents(statementBalance)
                if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(statementDate)) {
                    error = "Enter a valid statement date to finish."
                    return@TextButton
                }
                if (cents == null) {
                    error = "Enter amounts like 1234.56 or -1234.56."
                    return@TextButton
                }
                val target = Money(cents, 100)
                if (Money.subtract(clearedTotal, target) != Money.ZERO) {
                    error =
                        "Not balanced yet: cleared total is ${clearedTotal.formatted(100)}, statement balance is ${target.formatted(100)}."
                    return@TextButton
                }
                for ((transaction, splitGuid, _) in cleared) {
                    repository.setSplitReconcileState(transaction.guid, splitGuid, "y", statementDate)
                }
                onDismiss()
            }) { Text("Finish reconciling") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Small inline add-transaction form for the Reconcile screen: enter one
 * line straight off the statement you're reading (date, description, two
 * splits) without leaving the dialog. Mirrors `JournalScreen.kt`'s
 * `NewTransactionDialog` -- same minimum-two-splits shape, same date and
 * blank-description checks, same balance-to-zero rule -- just smaller (no
 * optional third-through-sixth split rows) and posted through the exact
 * same `repository.post`, no new posting logic. The first split defaults
 * to the account being reconciled, since that is always one side of a
 * statement line here.
 */
@Composable
private fun AddTransactionMiniForm(
    repository: BookRepository,
    account: SnapshotAccount,
    eligibleAccounts: List<SnapshotAccount>,
) {
    val clock = remember { SystemClock() }
    var date by remember { mutableStateOf(clock.todayIso()) }
    var description by remember { mutableStateOf("") }
    var account1 by remember { mutableStateOf<Guid?>(account.guid) }
    var amount1 by remember { mutableStateOf("") }
    var account2 by remember { mutableStateOf<Guid?>(null) }
    var amount2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    Column {
        Text("Add transaction", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(date, { date = it }, label = { Text("Date (YYYY-MM-DD)") }, singleLine = true)
        OutlinedTextField(description, { description = it }, label = { Text("Description") }, singleLine = true)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ReconcileAccountPicker("Account", eligibleAccounts, account1) { account1 = it }
            Spacer(Modifier.weight(1f))
            OutlinedTextField(amount1, { amount1 = it }, label = { Text("Amount") }, singleLine = true)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ReconcileAccountPicker("Category", eligibleAccounts, account2) { account2 = it }
            Spacer(Modifier.weight(1f))
            OutlinedTextField(amount2, { amount2 = it }, label = { Text("Amount") }, singleLine = true)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        TextButton(onClick = {
            val firstAccount = account1
            val secondAccount = account2
            val cents1 = parseStatementBalanceCents(amount1)
            val cents2 = parseStatementBalanceCents(amount2)
            when {
                description.isBlank() -> error = "Enter a description."
                !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date) -> error = "Use YYYY-MM-DD."
                firstAccount == null || secondAccount == null ->
                    error = "Fill in every split used: an account and a non-zero amount."
                cents1 == null || cents2 == null || cents1 == 0L || cents2 == 0L ->
                    error = "Fill in every split used: an account and a non-zero amount."
                else -> {
                    val splits = listOf(firstAccount to Money(cents1, 100), secondAccount to Money(cents2, 100))
                    val total = splits.fold(Money.ZERO) { sum, (_, value) -> Money.add(sum, value) }
                    if (total != Money.ZERO) {
                        error = "The splits must sum to zero."
                        return@TextButton
                    }
                    repository.post(date, description.trim(), splits)
                    description = ""
                    amount1 = ""
                    account2 = null
                    amount2 = ""
                    error = null
                }
            }
        }) { Text("Add transaction") }
    }
}

@Composable
private fun ReconcileAccountPicker(
    label: String,
    accounts: List<SnapshotAccount>,
    selected: Guid?,
    onSelect: (Guid) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val name = accounts.firstOrNull { it.guid == selected }?.name ?: "Choose"
    Column {
        TextButton(onClick = { open = true }) { Text("$label: $name") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (candidate in accounts) {
                DropdownMenuItem(
                    text = { Text(candidate.name) },
                    onClick = {
                        onSelect(candidate.guid)
                        open = false
                    },
                )
            }
        }
    }
}
