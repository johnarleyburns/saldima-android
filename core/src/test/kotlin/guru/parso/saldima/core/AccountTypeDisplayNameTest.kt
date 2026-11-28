// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Desktop GnuCash's own display labels for account types, verbatim from
 * `account_type_name` / `xaccAccountGetTypeStr` in
 * `libgnucash/engine/Account.cpp`. The stored type code never changes; only
 * this presentation string does.
 */
class AccountTypeDisplayNameTest {
    @Test
    fun matchesDesktopGnuCashLabelForEveryCaseThisAppModels() {
        assertEquals("Bank", AccountType.BANK.displayName)
        assertEquals("Cash", AccountType.CASH.displayName)
        assertEquals("Asset", AccountType.ASSET.displayName)
        assertEquals("Credit Card", AccountType.CREDIT.displayName)
        assertEquals("Liability", AccountType.LIABILITY.displayName)
        assertEquals("Income", AccountType.INCOME.displayName)
        assertEquals("Expense", AccountType.EXPENSE.displayName)
        assertEquals("Equity", AccountType.EQUITY.displayName)
        assertEquals("A/Receivable", AccountType.RECEIVABLE.displayName)
        assertEquals("A/Payable", AccountType.PAYABLE.displayName)
    }

    @Test
    fun matchesDesktopGnuCashLabelForRawCodesThisAppDoesNotModelAsAnEnumCase() {
        // GnuCash XML can contain account types this app's AccountType enum
        // doesn't have its own case for (e.g. securities, trading accounts,
        // the root account). The raw-value lookup must still label them.
        assertEquals("Stock", AccountType.displayNameForRawValue("STOCK"))
        assertEquals("Mutual Fund", AccountType.displayNameForRawValue("MUTUAL"))
        assertEquals("Currency", AccountType.displayNameForRawValue("CURRENCY"))
        assertEquals("Trading", AccountType.displayNameForRawValue("TRADING"))
        assertEquals("Root", AccountType.displayNameForRawValue("ROOT"))
    }

    @Test
    fun rawValueStaysTheStorageCode() {
        assertEquals("CREDIT", AccountType.CREDIT.name)
        assertEquals("Credit Card", AccountType.CREDIT.displayName)
    }

    @Test
    fun unrecognizedRawTypeCodeFallsBackToItselfInsteadOfCrashing() {
        assertEquals("SOME_FUTURE_TYPE", AccountType.displayNameForRawValue("SOME_FUTURE_TYPE"))
    }
}
