// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** `aHR0cHM6Ly9iZXRhLWJyaWRnZS5zaW1wbGVmaW4ub3JnL3NpbXBsZWZpbi9jbGFpbS9YWVo5OTk=` decodes to this. */
private const val CLAIM_URL = "https://beta-bridge.simplefin.org/simplefin/claim/XYZ999"
private const val SETUP_TOKEN = "aHR0cHM6Ly9iZXRhLWJyaWRnZS5zaW1wbGVmaW4ub3JnL3NpbXBsZWZpbi9jbGFpbS9YWVo5OTk="

class SimplefinProtocolTest {
    @Test
    fun `decodes a setup token to its claim URL`() {
        assertEquals(CLAIM_URL, decodeSimplefinSetupToken(SETUP_TOKEN))
    }

    @Test
    fun `tolerates surrounding whitespace in a pasted setup token`() {
        assertEquals(CLAIM_URL, decodeSimplefinSetupToken("  $SETUP_TOKEN\n"))
    }

    @Test
    fun `rejects a blank setup token`() {
        assertFailsWith<SimplefinProtocolException> { decodeSimplefinSetupToken("   ") }
    }

    @Test
    fun `rejects text that is not valid base64`() {
        assertFailsWith<SimplefinProtocolException> { decodeSimplefinSetupToken("!!!not base64!!!") }
    }

    @Test
    fun `rejects base64 that decodes to something other than a URL`() {
        // base64 of "hello world"
        assertFailsWith<SimplefinProtocolException> { decodeSimplefinSetupToken("aGVsbG8gd29ybGQ=") }
    }

    @Test
    fun `builds the accounts request with basic auth pulled from the access URL`() {
        val request = simplefinAccountsRequest("https://user123:pass456@bridge.simplefin.org/simplefin")
        assertEquals("https://bridge.simplefin.org/simplefin/accounts?version=2", request.url)
        // base64 of "user123:pass456"
        assertEquals("Basic dXNlcjEyMzpwYXNzNDU2", request.authorizationHeader)
    }

    @Test
    fun `strips a trailing slash before appending the accounts path`() {
        val request = simplefinAccountsRequest("https://user123:pass456@bridge.simplefin.org/simplefin/")
        assertEquals("https://bridge.simplefin.org/simplefin/accounts?version=2", request.url)
    }

    @Test
    fun `rejects an access URL with no embedded credentials`() {
        assertFailsWith<SimplefinProtocolException> { simplefinAccountsRequest("https://bridge.simplefin.org/simplefin") }
    }

    @Test
    fun `rejects text with no scheme at all`() {
        assertFailsWith<SimplefinProtocolException> { simplefinAccountsRequest("not a url") }
    }
}
