// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Shaped like a real `GET {accessUrl}/accounts?version=2` response (verified live). */
private const val ACCOUNTS_JSON = """
{
  "accounts": [
    {
      "id": "ACT-001",
      "name": "Everyday Checking",
      "balance": "1234.56",
      "transactions": [
        {"id": "TXN-1", "posted": 1700000000, "amount": "-45.67", "description": "Grocery Mart"},
        {"id": "TXN-2", "posted": 1700100000, "amount": "1500.00", "description": "Employer Payroll"},
        {"id": "TXN-3", "posted": 0, "amount": "-9.00", "description": "Still pending"}
      ]
    },
    {
      "id": "ACT-002",
      "name": "Savings",
      "balance": "500.00",
      "transactions": []
    }
  ],
  "errors": []
}
"""

class ImportSimplefinTest {
    @Test
    fun `parses every linked account`() {
        val accounts = parseSimplefinAccountsResponse(ACCOUNTS_JSON)
        assertEquals(2, accounts.size)
        assertEquals("ACT-001", accounts[0].id)
        assertEquals("Everyday Checking", accounts[0].name)
        assertEquals("ACT-002", accounts[1].id)
        assertEquals(0, accounts[1].transactions.size)
    }

    @Test
    fun `keeps raw transaction fields including pending rows`() {
        val account = parseSimplefinAccountsResponse(ACCOUNTS_JSON)[0]
        assertEquals(3, account.transactions.size)
        assertEquals("TXN-1", account.transactions[0].id)
        assertEquals(1700000000L, account.transactions[0].posted)
        assertEquals("-45.67", account.transactions[0].amount)
        assertEquals("Grocery Mart", account.transactions[0].description)
        assertEquals(0L, account.transactions[2].posted)
    }

    @Test
    fun `rejects a response with no accounts field`() {
        assertFailsWith<SimplefinResponseException> { parseSimplefinAccountsResponse("""{"errors": []}""") }
    }

    @Test
    fun `rejects unparseable JSON with a clear message`() {
        assertFailsWith<SimplefinResponseException> { parseSimplefinAccountsResponse("not json at all") }
    }

    @Test
    fun `maps a clean account's transactions to ImportRows`() {
        val account = parseSimplefinAccountsResponse(ACCOUNTS_JSON)[0]
        val result = mapSimplefinToImportRows(account)
        assertEquals(ImportSource.API, result.source)
        // Only 2 of the 3 transactions: the third is still pending (posted == 0) and is skipped.
        assertEquals(2, result.rows.size)
    }

    @Test
    fun `skips pending transactions without flipping amount signs`() {
        val account = parseSimplefinAccountsResponse(ACCOUNTS_JSON)[0]
        val rows = mapSimplefinToImportRows(account).rows
        assertEquals(listOf("-45.67", "1500.00"), rows.map { it.amount.formatted(100) })
        assertEquals("2023-11-14", rows[0].date)
        assertEquals("Grocery Mart", rows[0].payee)
        assertEquals("", rows[0].memo)
        assertEquals("TXN-1", rows[0].reference)
        assertEquals("", rows[0].category)
    }

    @Test
    fun `an account with only pending transactions maps to zero rows`() {
        val account = SimplefinAccount(
            id = "ACT-003",
            name = "New account",
            transactions = listOf(SimplefinTransaction("TXN-9", 0L, "-1.00", "Pending only")),
        )
        val result = mapSimplefinToImportRows(account)
        assertEquals(0, result.rows.size)
    }

    @Test
    fun `warns on and skips a transaction with an unparseable amount`() {
        val account = SimplefinAccount(
            id = "ACT-004",
            name = "Weird account",
            transactions = listOf(SimplefinTransaction("TXN-10", 1700000000L, "not-a-number", "Mystery")),
        )
        val result = mapSimplefinToImportRows(account)
        assertEquals(0, result.rows.size)
        assertEquals(1, result.warnings.size)
    }
}
