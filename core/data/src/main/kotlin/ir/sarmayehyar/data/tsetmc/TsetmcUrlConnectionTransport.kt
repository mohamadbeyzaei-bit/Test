package ir.sarmayehyar.data.tsetmc

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.time.Instant

/**
 * Concrete blocking HTTP transport for the TSETMC CDN.
 *
 * Call from an IO/background dispatcher, never from the Android main thread.
 * TsetmcRawClient remains responsible for validating the destination host/path.
 * Each request has one monotonic wall-clock budget in addition to per-operation
 * connect/read limits, so a slowly streaming response cannot run indefinitely.
 */
class TsetmcUrlConnectionTransport(
    private val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
    private val readTimeoutMillis: Int = DEFAULT_READ_TIMEOUT_MILLIS,
    private val requestTimeoutMillis: Int = DEFAULT_REQUEST_TIMEOUT_MILLIS,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val clock: () -> Instant = Instant::now,
    private val monotonicTimeNanos: () -> Long = System::nanoTime,
    private val connectionFactory: (URL) -> HttpURLConnection = {
        it.openConnection() as HttpURLConnection
    }
) : TsetmcHttpTransport {

    init {
        require(connectTimeoutMillis > 0) { "Connect timeout must be positive" }
        require(readTimeoutMillis > 0) { "Read timeout must be positive" }
        require(requestTimeoutMillis > 0) { "Request timeout must be positive" }
        require(maxResponseBytes > 0) { "Maximum response size must be positive" }
        require(userAgent.isNotBlank()) { "User-Agent must not be blank" }
    }

    override fun get(url: String): TsetmcHttpResponse {
        val parsed = URI(url).toURL()
        require(parsed.protocol.equals("https", ignoreCase = true)) {
            "TSETMC transport requires HTTPS"
        }
        val deadlineNanos = monotonicTimeNanos() + requestTimeoutMillis.toLong() * NANOS_PER_MILLI
        val connection = connectionFactory(parsed)
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = minOf(connectTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
            connection.readTimeout = minOf(readTimeoutMillis, remainingTimeoutMillis(deadlineNanos))
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use {
                readAtMostLimitPlusOne(it, connection, deadlineNanos)
            } ?: ByteArray(0)
            return TsetmcHttpResponse(
                statusCode = status,
                body = body.toString(Charsets.UTF_8),
                receivedAt = clock(),
                contentType = connection.getHeaderField("Content-Type")
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun readAtMostLimitPlusOne(
        input: InputStream,
        connection: HttpURLConnection,
        deadlineNanos: Long
    ): ByteArray {
        val output = ByteArrayOutputStream(minOf(maxResponseBytes.toLong() + 1L, 8192L).toInt())
        val buffer = ByteArray(8192)
        var remaining = maxResponseBytes.toLong() + 1L
        while (remaining > 0) {
            // Recompute before every blocking read: readTimeout alone is only
            // an inactivity timeout and does not bound a slow trickle response.
            connection.readTimeout = minOf(
                readTimeoutMillis,
                remainingTimeoutMillis(deadlineNanos)
            )
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) break
            output.write(buffer, 0, read)
            remaining -= read
        }
        return output.toByteArray()
    }

    private fun remainingTimeoutMillis(deadlineNanos: Long): Int {
        val remainingNanos = deadlineNanos - monotonicTimeNanos()
        if (remainingNanos <= 0L) {
            throw SocketTimeoutException("TSETMC request exceeded its total time budget")
        }
        val remainingMillis = (remainingNanos + NANOS_PER_MILLI - 1L) / NANOS_PER_MILLI
        return remainingMillis.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 8_000
        const val DEFAULT_READ_TIMEOUT_MILLIS = 12_000
        const val DEFAULT_REQUEST_TIMEOUT_MILLIS = 20_000
        const val DEFAULT_MAX_RESPONSE_BYTES = 2_000_000
        const val NANOS_PER_MILLI = 1_000_000L
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
