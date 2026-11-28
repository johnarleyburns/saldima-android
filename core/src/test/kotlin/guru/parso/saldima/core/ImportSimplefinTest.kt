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
}
