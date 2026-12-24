package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.IOException
import java.net.URI
import java.net.SocketTimeoutException
import java.time.Instant
import java.util.concurrent.TimeoutException

data class CodalHttpResponse(
    val statusCode: Int,
    val body: String,
    val receivedAt: Instant,
    val contentType: String? = null
) {
    init { require(statusCode in 100..599) }
}

/** Android supplies the concrete HTTP implementation; tests use deterministic fakes. */
fun interface CodalHttpTransport {
    @Throws(IOException::class, TimeoutException::class)
    fun get(url: String, headers: Map<String, String>): CodalHttpResponse
}

/**
 * Codal search-service boundary. Requests are serialized and paced; HTTP 429 opens
 * a cooldown rather than triggering an aggressive retry loop. Call off the UI thread.
 */
class CodalRawClient(
    private val transport: CodalHttpTransport,
    private val minRequestIntervalMillis: Long = 2_500,
    private val rateLimitCooldownMillis: Long = 600_000,
    private val maxResponseBytes: Int = 2_000_000,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) }
) {
    private var lastRequestAt: Long? = null
    private var blockedUntil: Long? = null

    init {
        require(minRequestIntervalMillis >= 0)
        require(rateLimitCooldownMillis > 0)
        require(maxResponseBytes > 0)
    }

    @Synchronized
    fun get(url: String): ProviderResult<String> {
        val now = clockMillis()
        if (!isAllowedUrl(url)) return failure(
            ProviderFailureKind.INVALID_PAYLOAD, "Rejected Codal URL", Instant.now(), false
        )
        val blocked = blockedUntil
        if (blocked != null && now < blocked) return failure(
            ProviderFailureKind.RATE_LIMITED, "Codal cooldown is active", Instant.now(), false
        )
        if (blocked != null) blockedUntil = null

        val previous = lastRequestAt
        if (previous != null) {
            val wait = minRequestIntervalMillis - (now - previous)
            if (wait > 0) {
                try {
                    sleeper(wait)
                } catch (error: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return failure(ProviderFailureKind.UNKNOWN, "Codal request was interrupted", Instant.now(), false)
                }
            }
        }
        lastRequestAt = clockMillis()

        return try {
            val response = transport.get(
                url,
                mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to "Mozilla/5.0 (compatible; Sarmayehyar/1.0)"
                )
            )
            when (response.statusCode) {
                200 -> when {
                    response.body.isBlank() -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD, "Codal returned an empty response", response.receivedAt, false
                    )
                    response.body.toByteArray(Charsets.UTF_8).size > maxResponseBytes -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD, "Codal response exceeded the size limit", response.receivedAt, false
                    )
                    !isJson(response.contentType) -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD, "Codal did not return JSON; verify Accept negotiation", response.receivedAt, false
                    )
                    else -> ProviderResult.Success(response.body, response.receivedAt)
                }
                408 -> failure(ProviderFailureKind.TIMEOUT, "Codal request timed out", response.receivedAt, true)
                429 -> {
                    blockedUntil = clockMillis() + rateLimitCooldownMillis
                    failure(ProviderFailureKind.RATE_LIMITED, "Codal rate limit reached; cooldown enabled", response.receivedAt, false)
                }
                401, 403 -> failure(ProviderFailureKind.UNAUTHORIZED, "Codal rejected the request", response.receivedAt, false)
                404 -> failure(ProviderFailureKind.NOT_FOUND, "Codal endpoint was not found", response.receivedAt, false)
                in 500..599 -> failure(ProviderFailureKind.PROVIDER_UNAVAILABLE, "Codal server error: HTTP ${response.statusCode}", response.receivedAt, true)
                else -> failure(ProviderFailureKind.INVALID_PAYLOAD, "Unexpected Codal HTTP status: ${response.statusCode}", response.receivedAt, false)
            }
        } catch (error: SocketTimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "Codal transport timed out", Instant.now(), true)
        } catch (error: TimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "Codal transport timed out", Instant.now(), true)
        } catch (error: IOException) {
            failure(ProviderFailureKind.NETWORK, "Codal network request failed", Instant.now(), true)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            failure(ProviderFailureKind.UNKNOWN, "Codal request was interrupted", Instant.now(), false)
        } catch (error: Exception) {
            failure(ProviderFailureKind.UNKNOWN, "Unexpected Codal transport failure", Instant.now(), false)
        }
    }

    private fun isAllowedUrl(value: String): Boolean = try {
        val uri = URI(value)
        uri.scheme.equals("https", true) &&
            uri.host.equals("search.codal.ir", true) &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null && uri.fragment == null &&
            setOf("/api/search/v2/q", "/api/search/v1/companies", "/api/search/v1/categories", "/api/search/v1/IndustryGroup", "/api/search/v1/auditors", "/api/search/v1/financialYears").contains(uri.rawPath)
    } catch (error: Exception) { false }

    private fun isJson(contentType: String?): Boolean {
        if (contentType == null) return true
        val mediaType = contentType.substringBefore(';').trim().lowercase()
        return mediaType == "application/json" || (mediaType.startsWith("application/") && mediaType.endsWith("+json"))
    }

    private fun failure(kind: ProviderFailureKind, message: String, at: Instant, retryable: Boolean) =
        ProviderResult.Failure(ProviderFailure(kind, message, at, retryable))
}
