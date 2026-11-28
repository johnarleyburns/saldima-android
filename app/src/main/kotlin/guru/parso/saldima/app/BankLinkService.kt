// SPDX-License-Identifier: AGPL-3.0-only
package guru.parso.saldima.app

import guru.parso.saldima.core.decodeSimplefinSetupToken
import guru.parso.saldima.core.simplefinAccountsRequest
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/** A SimpleFIN claim or accounts call failed at the network/HTTP level. */
class BankLinkException(message: String) : Exception(message)

/**
 * Wraps SimpleFIN's claim and accounts endpoints. Neither `:core` nor
 * `:app` had any outbound HTTP client anywhere in this repo before this
 * feature; rather than add a new HTTP library dependency for two calls,
 * this uses the platform's own `HttpURLConnection`. Fakeable in tests
 * behind this interface -- no test anywhere makes a real network call.
 *
 * Both methods perform real I/O and are called only while the user is
 * actively tapping "Link a bank account" or "Sync now" (never from a
 * background job -- this app schedules none).
 */
interface BankLinkService {
    /** Claims a one-time Setup Token, returning the permanent Access URL. */
    fun claimSetupToken(setupToken: String): String

    /** Fetches the raw `GET /accounts?version=2` JSON body for a claimed Access URL. */
    fun fetchAccountsJson(accessUrl: String): String
}

class HttpBankLinkService : BankLinkService {
    override fun claimSetupToken(setupToken: String): String {
        val claimUrl = decodeSimplefinSetupToken(setupToken)
        val connection = (URL(claimUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setFixedLengthStreamingMode(0)
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            connection.outputStream.use { it.flush() }
            val body = connection.readBody()
            if (connection.responseCode !in 200..299) {
                throw BankLinkException("SimpleFIN could not claim that setup token (HTTP ${connection.responseCode}).")
            }
            val accessUrl = body.trim()
            if (accessUrl.isEmpty()) throw BankLinkException("SimpleFIN returned an empty access URL.")
            return accessUrl
        } finally {
            connection.disconnect()
        }
    }

    override fun fetchAccountsJson(accessUrl: String): String {
        val request = simplefinAccountsRequest(accessUrl)
        val connection = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Authorization", request.authorizationHeader)
            connectTimeout = 15_000
            readTimeout = 15_000
        }
        try {
            val body = connection.readBody()
            if (connection.responseCode !in 200..299) {
                throw BankLinkException("SimpleFIN could not fetch accounts (HTTP ${connection.responseCode}).")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun HttpURLConnection.readBody(): String {
        val stream = try {
            inputStream
        } catch (_: Exception) {
            errorStream ?: return ""
        }
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }
}
