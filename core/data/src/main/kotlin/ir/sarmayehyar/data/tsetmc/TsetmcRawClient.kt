package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Instant
import java.util.concurrent.TimeoutException

data class TsetmcHttpResponse(
    val statusCode: Int,
    val body: String,
    val receivedAt: Instant,
    val contentType: String? = null
) {
    init {
        require(statusCode in 100..599) { "HTTP status must be between 100 and 599" }
    }
}

/**
 * Platform adapter boundary. Android can provide an OkHttp implementation;
 * JVM tests use deterministic fakes. Implementations must send a User-Agent
 * and Accept: application/json, and calls must run off the UI thread.
 *
 * The implementation may route the TSETMC destination through a controlled
 * server-side relay when direct CDN access is geo-blocked.
 */
fun interface TsetmcHttpTransport {
    @Throws(IOException::class, TimeoutException::class)
    fun get(url: String): TsetmcHttpResponse
}

/**
 * Validates the logical destination and converts HTTP/transport failures into
 * explicit provider outcomes. It deliberately returns raw text; schema
 * parsing is separate and no payload is silently coerced into market values.
 */
class TsetmcRawClient(
    private val transport: TsetmcHttpTransport,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES
) {
    init {
        require(maxResponseBytes > 0) { "Maximum response size must be positive" }
    }

    fun get(url: String): ProviderResult<String> {
        if (!isAllowedEndpoint(url)) {
            return failure(
                ProviderFailureKind.INVALID_PAYLOAD,
                "Rejected URL: only HTTPS TSETMC CDN API routes are allowed",
                Instant.now(),
                retryable = false
            )
        }

        return try {
            val response = transport.get(url)
            val at = response.receivedAt
            when (response.statusCode) {
                200 -> when {
                    response.body.isBlank() -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD,
                        "TSETMC returned an empty response body",
                        at,
                        retryable = false
                    )
                    response.body.toByteArray(Charsets.UTF_8).size > maxResponseBytes -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD,
                        "TSETMC response exceeded the configured size limit",
                        at,
                        retryable = false
                    )
                    !hasJsonContentType(response.contentType) -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD,
                        "TSETMC returned a non-JSON or unsupported content type",
                        at,
                        retryable = false
                    )
                    else -> ProviderResult.Success(response.body, at)
                }
                408 -> failure(ProviderFailureKind.TIMEOUT, "TSETMC request timed out", at, true)
                429 -> failure(ProviderFailureKind.RATE_LIMITED, "TSETMC rate limit reached", at, true)
                401, 403 -> failure(ProviderFailureKind.UNAUTHORIZED, "TSETMC rejected the request", at, false)
                404 -> failure(ProviderFailureKind.NOT_FOUND, "TSETMC endpoint was not found", at, false)
                in 500..599 -> failure(
                    ProviderFailureKind.PROVIDER_UNAVAILABLE,
                    "TSETMC server error: HTTP ${response.statusCode}",
                    at,
                    true
                )
                else -> failure(
                    ProviderFailureKind.INVALID_PAYLOAD,
                    "Unexpected TSETMC HTTP status: ${response.statusCode}",
                    at,
                    false
                )
            }
        } catch (error: SocketTimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "TSETMC transport timed out", Instant.now(), true)
        } catch (error: TimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "TSETMC transport timed out", Instant.now(), true)
        } catch (error: IOException) {
            failure(ProviderFailureKind.NETWORK, "TSETMC network request failed", Instant.now(), true)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            failure(ProviderFailureKind.UNKNOWN, "TSETMC request was interrupted", Instant.now(), false)
        } catch (error: Exception) {
            failure(ProviderFailureKind.UNKNOWN, "Unexpected TSETMC transport failure", Instant.now(), false)
        }
    }

    /**
     * Missing Content-Type remains compatible with older CDN/proxy responses.
     * When supplied, the media type must explicitly identify JSON.
     */
    private fun hasJsonContentType(value: String?): Boolean {
        if (value == null) return true
        val mediaType = value.substringBefore(';').trim().lowercase()
        return mediaType == "application/json" ||
            (mediaType.startsWith("application/") && mediaType.endsWith("+json"))
    }

    private fun isAllowedEndpoint(value: String): Boolean = try {
        val uri = URI(value)
        uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals("cdn.tsetmc.com", ignoreCase = true) &&
            (uri.port == -1 || uri.port == 443) &&
            uri.userInfo == null &&
            uri.fragment == null &&
            (uri.rawQuery == null || (
                uri.rawPath == "/api/ClosingPrice/GetMarketWatch" &&
                    uri.rawQuery.matches(Regex(
                        "market=[0-9]+&industrialGroup=&paperTypes%5B0%5D=1&paperTypes%5B1%5D=2&paperTypes%5B2%5D=3&paperTypes%5B3%5D=4&paperTypes%5B4%5D=5&paperTypes%5B5%5D=6&paperTypes%5B6%5D=7&paperTypes%5B7%5D=8&paperTypes%5B8%5D=9&showTraded=(true|false)&withBestLimits=(true|false)&hEven=[0-9]+&RefID=[0-9]+"
                    ))
            )) &&
            uri.rawPath.matches(Regex("/api/(?:[A-Za-z0-9/_-]|%[0-9A-Fa-f]{2})+")) &&
            uri.rawPath.length > "/api/".length &&
            !Regex("%(?:2e|2f|5c|25)", RegexOption.IGNORE_CASE).containsMatchIn(uri.rawPath) &&
            uri.path.split('/').none { it == "." || it == ".." } &&
            !uri.path.contains("\\")
    } catch (error: Exception) {
        false
    }

    private fun failure(
        kind: ProviderFailureKind,
        message: String,
        at: Instant,
        retryable: Boolean
    ) = ProviderResult.Failure(
        ProviderFailure(
            kind = kind,
            message = message,
            occurredAt = at,
            retryable = retryable
        )
    )

    private companion object {
        const val DEFAULT_MAX_RESPONSE_BYTES = 2_000_000
    }
}
