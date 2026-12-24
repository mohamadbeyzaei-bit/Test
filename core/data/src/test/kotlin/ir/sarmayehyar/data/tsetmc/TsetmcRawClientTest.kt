package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class TsetmcRawClientTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val validUrl = TsetmcEndpoints.instrumentInfo(TsetmcInsCode("12345678901234567"))

    private fun response(status: Int, body: String = """{"instrumentInfo":{}}""") =
        TsetmcHttpResponse(status, body, now, "application/json")

    @Test
    fun `returns successful body without modifying it`() {
        val payload = """{"instrumentInfo":{"insCode":"123"}}"""
        val client = TsetmcRawClient(TsetmcHttpTransport { response(200, payload) })
        val result = assertIs<ProviderResult.Success<String>>(client.get(validUrl))
        assertEquals(payload, result.value)
        assertEquals(now, result.receivedAt)
    }

    @Test
    fun `accepts JSON content type with charset parameter`() {
        val response = TsetmcHttpResponse(
            200,
            """{"instrumentInfo":{}}""",
            now,
            "Application/JSON; charset=UTF-8"
        )
        val result = TsetmcRawClient(TsetmcHttpTransport { response }).get(validUrl)
        assertIs<ProviderResult.Success<String>>(result)
    }

    @Test
    fun `rejects explicitly non JSON content types`() {
        val response = TsetmcHttpResponse(
            200,
            """{"instrumentInfo":{}}""",
            now,
            "text/html; charset=UTF-8"
        )
        val result = TsetmcRawClient(TsetmcHttpTransport { response }).get(validUrl)
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, failure.error.kind)
        assertEquals(false, failure.error.retryable)
    }

    @Test
    fun `accepts missing content type as unknown rather than assuming a mismatch`() {
        val response = TsetmcHttpResponse(
            200,
            """{"instrumentInfo":{}}""",
            now
        )
        val result = TsetmcRawClient(TsetmcHttpTransport { response }).get(validUrl)
        assertIs<ProviderResult.Success<String>>(result)
    }

    @Test
    fun `empty successful response is invalid not zero or empty success`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { response(200, "  ") })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects response bodies above configured UTF-8 byte limit`() {
        val client = TsetmcRawClient(
            transport = TsetmcHttpTransport { response(200, "x".repeat(17)) },
            maxResponseBytes = 16
        )
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, result.error.retryable)
    }

    @Test
    fun `requires a positive response byte limit`() {
        assertFailsWith<IllegalArgumentException> {
            TsetmcRawClient(TsetmcHttpTransport { response(200) }, maxResponseBytes = 0)
        }
    }

    @Test
    fun `maps rate limit to retryable failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { response(429) })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.RATE_LIMITED, result.error.kind)
        assertEquals(true, result.error.retryable)
    }

    @Test
    fun `maps server error to retryable provider unavailable`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { response(503) })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
        assertEquals(true, result.error.retryable)
    }

    @Test
    fun `maps unauthorized response to non-retryable failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { response(403) })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.UNAUTHORIZED, result.error.kind)
        assertEquals(false, result.error.retryable)
    }

    @Test
    fun `maps socket timeout`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { throw SocketTimeoutException() })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.TIMEOUT, result.error.kind)
    }

    @Test
    fun `maps network io error`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { throw IOException() })
        val result = assertIs<ProviderResult.Failure>(client.get(validUrl))
        assertEquals(ProviderFailureKind.NETWORK, result.error.kind)
    }

    @Test
    fun `rejects non HTTPS and foreign hosts before transport call`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            response(200)
        })
        val http = client.get(validUrl.replace("https://", "http://"))
        val spoofed = client.get(validUrl.replace("cdn.tsetmc.com", "cdn.tsetmc.com.evil.test"))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(http).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(spoofed).error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `maps timeout and not found HTTP statuses explicitly`() {
        val timeout = assertIs<ProviderResult.Failure>(
            TsetmcRawClient(TsetmcHttpTransport { response(408) }).get(validUrl)
        )
        val missing = assertIs<ProviderResult.Failure>(
            TsetmcRawClient(TsetmcHttpTransport { response(404) }).get(validUrl)
        )
        assertEquals(ProviderFailureKind.TIMEOUT, timeout.error.kind)
        assertEquals(true, timeout.error.retryable)
        assertEquals(ProviderFailureKind.NOT_FOUND, missing.error.kind)
        assertEquals(false, missing.error.retryable)
    }

    @Test
    fun `rejects user info and nonstandard ports before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            response(200)
        })
        val userInfo = client.get(validUrl.replace("https://", "https://attacker@"))
        val port = client.get(validUrl.replace("cdn.tsetmc.com", "cdn.tsetmc.com:8443"))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(userInfo).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(port).error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `rejects encoded dot segments and backslash paths before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            response(200)
        })
        val traversal = client.get(validUrl.replace("/Instrument/", "/%2e%2e/"))
        val backslash = client.get(validUrl.replace("/Instrument/", "/%5c/"))
        val encodedSlash = client.get(validUrl.replace("/Instrument/", "/%2f/"))
        val doubleEncodedTraversal = client.get(validUrl.replace("/Instrument/", "/%252e%252e/"))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(traversal).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(backslash).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(encodedSlash).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(doubleEncodedTraversal).error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `rejects query parameters and fragments before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            response(200)
        })
        val query = client.get("$validUrl?redirect=https%3A%2F%2Fevil.test")
        val fragment = client.get("$validUrl#unexpected")
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(query).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(fragment).error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `rejects URLs outside API route prefix`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { response(200) })
        val result = client.get("https://cdn.tsetmc.com/Loader.aspx")
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(result).error.kind)
    }
}
