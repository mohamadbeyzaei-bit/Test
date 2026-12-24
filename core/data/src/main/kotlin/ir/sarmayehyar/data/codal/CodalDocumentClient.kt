package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.net.URI
import java.net.SocketTimeoutException
import java.time.Instant
import java.util.concurrent.TimeoutException

/**
 * Fetches Codal filing pages and sheet payloads (HTML/XML/JSON).
 * Search JSON has its own stricter CodalRawClient/parser; this client handles
 * the report-detail URLs returned by Codal search without assuming JSON.
 */
class CodalDocumentClient(
    private val transport: CodalHttpTransport,
    private val maxResponseBytes: Int = 8 * 1024 * 1024
) {
    init { require(maxResponseBytes > 0) }

    fun get(url: String): ProviderResult<String> {
        if (!isAllowedUrl(url)) return failure(
            ProviderFailureKind.INVALID_PAYLOAD, "Rejected Codal document URL", Instant.now(), false
        )
        return try {
            val response = transport.get(
                url,
                mapOf(
                    "Accept" to "text/html, application/json, application/xml, text/xml, */*",
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
                )
            )
            when (response.statusCode) {
                in 200..299 -> when {
                    response.body.isBlank() -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD, "Codal document response is empty", response.receivedAt, false
                    )
                    response.body.toByteArray(Charsets.UTF_8).size > maxResponseBytes -> failure(
                        ProviderFailureKind.INVALID_PAYLOAD, "Codal document exceeded the size limit", response.receivedAt, false
                    )
                    else -> ProviderResult.Success(response.body, response.receivedAt)
                }
                408 -> failure(ProviderFailureKind.TIMEOUT, "Codal document request timed out", response.receivedAt, true)
                429 -> failure(ProviderFailureKind.RATE_LIMITED, "Codal rate limit reached", response.receivedAt, false)
                401, 403 -> failure(ProviderFailureKind.UNAUTHORIZED, "Codal rejected the document request", response.receivedAt, false)
                404 -> failure(ProviderFailureKind.NOT_FOUND, "Codal document was not found", response.receivedAt, false)
                in 500..599 -> failure(ProviderFailureKind.PROVIDER_UNAVAILABLE, "Codal server error: HTTP ${response.statusCode}", response.receivedAt, true)
                else -> failure(ProviderFailureKind.INVALID_PAYLOAD, "Unexpected Codal HTTP status: ${response.statusCode}", response.receivedAt, false)
            }
        } catch (error: SocketTimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "Codal document transport timed out", Instant.now(), true)
        } catch (error: TimeoutException) {
            failure(ProviderFailureKind.TIMEOUT, "Codal document transport timed out", Instant.now(), true)
        } catch (error: java.io.IOException) {
            failure(ProviderFailureKind.NETWORK, "Codal document network request failed", Instant.now(), true)
        } catch (error: Exception) {
            failure(ProviderFailureKind.UNKNOWN, "Unexpected Codal document transport failure", Instant.now(), false)
        }
    }

    private fun isAllowedUrl(value: String): Boolean {
        return try {
            val uri = URI(value)
            val host = uri.host?.lowercase() ?: return false
            uri.scheme.equals("https", true) &&
                (host == "codal.ir" || host.endsWith(".codal.ir")) &&
                (uri.port == -1 || uri.port == 443) &&
                uri.userInfo == null && uri.fragment == null &&
                uri.rawPath?.startsWith("/") == true &&
                uri.toASCIIString().length <= 4096
        } catch (error: Exception) { false }
    }

    private fun failure(kind: ProviderFailureKind, message: String, at: Instant, retryable: Boolean) =
        ProviderResult.Failure(ProviderFailure(kind, message, at, retryable))
}
