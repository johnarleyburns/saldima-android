// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.core

import java.util.Base64

/**
 * SimpleFIN Bridge's claim/accounts protocol (verified live against
 * simplefin.org / beta-bridge.simplefin.org, not guessed): a one-time
 * base64 Setup Token decodes to a claim URL; a `POST` to that (empty body,
 * unauthenticated) returns a permanent Access URL with HTTP Basic Auth
 * credentials baked into its own userinfo
 * (`https://user:pass@host/path`); `GET {accessUrl}/accounts?version=2`
 * then returns the linked accounts.
 *
 * This file is pure string/byte transforms only -- it performs no I/O and
 * imports nothing networking-related, matching `:core`'s "no networking
 * imports" rule. The actual `POST`/`GET` calls are `:app`'s job
 * (`BankLinkService`); `:app` builds its request from [decodeSimplefinSetupToken]
 * and [simplefinAccountsRequest] rather than re-deriving this parsing itself.
 */
class SimplefinProtocolException(message: String) : Exception(message)

/** Decodes a one-time Setup Token (pasted by the user) to the claim URL it encodes. */
fun decodeSimplefinSetupToken(setupToken: String): String {
    val trimmed = setupToken.trim()
    if (trimmed.isEmpty()) throw SimplefinProtocolException("Paste the setup token from your bank's SimpleFIN page first.")
    val decoded = try {
        String(Base64.getDecoder().decode(trimmed), Charsets.UTF_8)
    } catch (_: IllegalArgumentException) {
        throw SimplefinProtocolException("That doesn't look like a SimpleFIN setup token.")
    }
    if (!decoded.startsWith("http://") && !decoded.startsWith("https://")) {
        throw SimplefinProtocolException("That doesn't look like a SimpleFIN setup token.")
    }
    return decoded
}

/** One authenticated SimpleFIN request: a URL plus the `Authorization` header value to send with it. */
data class SimplefinRequest(val url: String, val authorizationHeader: String)

/**
 * Builds the `GET {accessUrl}/accounts?version=2` request, pulling the
 * HTTP Basic Auth credentials SimpleFIN bakes into the Access URL's own
 * userinfo into a real `Authorization` header -- `HttpURLConnection` never
 * sends a URL's embedded userinfo on its own, so `:app` must attach this
 * header itself.
 */
fun simplefinAccountsRequest(accessUrl: String): SimplefinRequest {
    val trimmed = accessUrl.trim()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd < 0) throw SimplefinProtocolException("That doesn't look like a SimpleFIN access URL.")
    val scheme = trimmed.substring(0, schemeEnd)
    val rest = trimmed.substring(schemeEnd + 3)
    val atIndex = rest.indexOf('@')
    if (atIndex < 0) throw SimplefinProtocolException("That access URL has no credentials.")
    val userinfo = rest.substring(0, atIndex)
    val hostAndPath = rest.substring(atIndex + 1)
    if (!userinfo.contains(':')) throw SimplefinProtocolException("That access URL's credentials are malformed.")
    val header = "Basic " + Base64.getEncoder().encodeToString(userinfo.toByteArray(Charsets.UTF_8))
    val base = "$scheme://$hostAndPath".trimEnd('/')
    return SimplefinRequest(url = "$base/accounts?version=2", authorizationHeader = header)
}
