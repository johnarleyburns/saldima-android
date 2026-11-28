// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

/**
 * SimpleFIN bank-account linking (bank accounts only this round; no
 * credit-card linking, no account-type field exists in SimpleFIN's own
 * protocol at all). `:app`'s `BankLinkService` fetches the raw
 * `GET {accessUrl}/accounts?version=2` JSON body; everything from here on
 * is pure parsing/mapping, consistent with `:core`'s "no networking
 * imports" rule.
 */

data class SimplefinTransaction(
    val id: String,
    /** Unix seconds; `0` means still pending -- SimpleFIN rows are skipped until `posted != 0`. */
    val posted: Long,
    /** Signed decimal string; positive = deposit, matching `ImportRow.amount`'s own convention. */
    val amount: String,
    val description: String,
)

data class SimplefinAccount(
    val id: String,
    val name: String,
    val transactions: List<SimplefinTransaction>,
)

/** SimpleFIN's accounts response could not be read at all. */
class SimplefinResponseException(message: String) : Exception(message)

/** Parses a `GET {accessUrl}/accounts?version=2` response into its linked accounts. */
fun parseSimplefinAccountsResponse(json: String): List<SimplefinAccount> {
    val root = try {
        parseJson(json)
    } catch (failure: JsonParseException) {
        throw SimplefinResponseException("SimpleFIN's response could not be read: ${failure.message}")
    }
    val fields = try {
        root.asObject()
    } catch (failure: JsonParseException) {
        throw SimplefinResponseException("SimpleFIN's response was not a JSON object.")
    }
    val accountsField = fields["accounts"]
        ?: throw SimplefinResponseException("SimpleFIN's response had no accounts.")
    return accountsField.asArray().map { accountValue ->
        val accountFields = accountValue.asObject()
        val id = accountFields["id"]?.asString()
            ?: throw SimplefinResponseException("A SimpleFIN account had no id.")
        val name = (accountFields["name"] as? JsonValue.JsonString)?.value ?: ""
        val transactionsField = accountFields["transactions"] as? JsonValue.JsonArray
        val transactions = transactionsField?.items.orEmpty().map { txValue ->
            val txFields = txValue.asObject()
            SimplefinTransaction(
                id = (txFields["id"] as? JsonValue.JsonString)?.value ?: "",
                posted = (txFields["posted"] as? JsonValue.JsonNumber)?.raw?.toDoubleOrNull()?.toLong() ?: 0L,
                amount = (txFields["amount"] as? JsonValue.JsonString)?.value ?: "0",
                description = (txFields["description"] as? JsonValue.JsonString)?.value ?: "",
            )
        }
        SimplefinAccount(id = id, name = name, transactions = transactions)
    }
}

/**
 * Maps one SimpleFIN account's transactions to `ImportRow`s, landing on
 * the same `ImportStatementScreen` mapping/duplicate-preview/commit
 * pipeline a file-based import already uses. Per the shared mapping spec
 * (identical on web/iOS/Android):
 * - `date`: `posted` (skip entirely if still pending, i.e. `posted == 0`).
 * - `amount`: SimpleFIN's signed decimal string parsed directly, no sign
 *   flip -- "positive = deposit" already matches `ImportRow.amount`'s own
 *   convention.
 * - `payee`: `description`; `memo`: empty (SimpleFIN has no memo field).
 * - `reference`: the SimpleFIN transaction id.
 * - `category`/`splits`: empty, same as every other import source.
 */
fun mapSimplefinToImportRows(account: SimplefinAccount): ImportResult {
    val rows = mutableListOf<ImportRow>()
    val warnings = mutableListOf<String>()
    for (transaction in account.transactions) {
        if (transaction.posted == 0L) continue
        val amount = parseImportAmount(transaction.amount)
        if (amount == null) {
            warnings.add("transaction ${transaction.id}: skipped (invalid amount)")
            continue
        }
        rows.add(
            ImportRow(
                date = isoDateFromEpochSeconds(transaction.posted),
                amount = amount,
                payee = transaction.description,
                memo = "",
                reference = transaction.id,
                category = "",
                splits = emptyList(),
            ),
        )
    }
    return ImportResult(ImportSource.API, rows, warnings)
}
