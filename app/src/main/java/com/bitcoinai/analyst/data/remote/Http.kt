package com.bitcoinai.analyst.data.remote

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Transport abstraction so clients can be tested without real network access. */
fun interface HttpFetcher {
    @Throws(IOException::class)
    fun get(url: String): String
}

class HttpStatusException(val code: Int, message: String) : IOException(message)

/**
 * Minimal blocking HTTP GET built on HttpURLConnection.
 * Adds timeouts and bounded retry with backoff for transient failures and rate limits.
 */
class UrlFetcher(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 15_000,
    private val maxRetries: Int = 2,
    private val userAgent: String = "BitcoinAIAnalyst/2.0 (Android; public market data)",
) : HttpFetcher {

    override fun get(url: String): String {
        var attempt = 0
        var lastError: IOException
        while (true) {
            attempt++
            try {
                return request(url)
            } catch (e: HttpStatusException) {
                lastError = e
                val retryable = e.code == 429 || e.code == 418 || e.code in 500..599
                if (!retryable || attempt > maxRetries) throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt > maxRetries) throw e
            }
            try {
                Thread.sleep(400L * attempt)
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw lastError
            }
        }
    }

    private fun request(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("User-Agent", userAgent)
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                val retryAfter = connection.getHeaderField("Retry-After")
                val detail = retryAfter?.let { " (Retry-After: $it)" } ?: ""
                throw HttpStatusException(code, "HTTP $code from ${URL(url).host}$detail")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

/** Simple bounded backoff used by the multi-endpoint clients. */
internal fun interface Sleeper {
    fun sleep(millis: Long)
}
