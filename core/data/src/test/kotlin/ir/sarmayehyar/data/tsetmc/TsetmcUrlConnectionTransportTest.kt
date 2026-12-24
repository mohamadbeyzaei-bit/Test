package ir.sarmayehyar.data.tsetmc

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TsetmcUrlConnectionTransportTest {
    private val receivedAt = Instant.parse("2026-12-22T11:00:00Z")

    private class FakeConnection(
        url: URL,
        private val status: Int,
        private val payload: ByteArray,
        private val onInputStream: () -> Unit = {}
    ) : HttpURLConnection(url) {
        val headers = mutableMapOf<String, String>()
        val readTimeoutValues = mutableListOf<Int>()
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream(): InputStream {
            onInputStream()
            return ByteArrayInputStream(payload)
        }
        override fun getErrorStream() = if (status >= 400) ByteArrayInputStream(payload) else null
        override fun setReadTimeout(timeout: Int) {
            super.setReadTimeout(timeout)
            readTimeoutValues += timeout
        }
        override fun getHeaderField(name: String): String? =
            if (name.equals("Content-Type", true)) "application/json; charset=utf-8" else null
    }

    @Test
    fun `sends browser headers disables redirects and captures response metadata`() {
        lateinit var fake: FakeConnection
        val transport = TsetmcUrlConnectionTransport(
            clock = { receivedAt },
            connectionFactory = { url -> FakeConnection(url, 200, """{"ok":true}""".toByteArray()).also { fake = it } }
        )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentSearch/test")
        assertEquals(200, result.statusCode)
        assertEquals("""{"ok":true}""", result.body)
        assertEquals(receivedAt, result.receivedAt)
        assertEquals("application/json; charset=utf-8", result.contentType)
        assertEquals("application/json", fake.getRequestProperty("Accept"))
        assertNotNull(fake.getRequestProperty("User-Agent"))
        assertEquals(false, fake.instanceFollowRedirects)
        assertEquals(true, fake.disconnected)
    }

    @Test
    fun `does not follow redirects and preserves HTTP error status`() {
        lateinit var fake: FakeConnection
        val transport = TsetmcUrlConnectionTransport(
            connectionFactory = { url -> FakeConnection(url, 403, "blocked".toByteArray()).also { fake = it } }
        )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        assertEquals(403, result.statusCode)
        assertEquals("blocked", result.body)
        assertEquals(false, fake.instanceFollowRedirects)
    }

    @Test
    fun `reads no more than configured limit plus one byte`() {
        val transport = TsetmcUrlConnectionTransport(
            maxResponseBytes = 4,
            connectionFactory = { url -> FakeConnection(url, 200, "0123456789".toByteArray()) }
        )
        val result = transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        assertEquals(5, result.body.toByteArray(Charsets.UTF_8).size)
    }

    @Test
    fun `reduces read timeout to the remaining total request budget`() {
        var elapsedNanos = 0L
        lateinit var fake: FakeConnection
        val transport = TsetmcUrlConnectionTransport(
            requestTimeoutMillis = 20_000,
            monotonicTimeNanos = { elapsedNanos },
            connectionFactory = { url ->
                FakeConnection(url, 200, """{"ok":true}""".toByteArray()) {
                    // Simulate eleven seconds spent receiving response headers.
                    elapsedNanos += 11_000_000_000L
                }.also { fake = it }
            }
        )

        transport.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")

        assertTrue(fake.readTimeoutValues.any { it == 9_000 })
    }

    @Test
    fun `raw client rejects response exceeding the transport byte cap`() {
        val transport = TsetmcUrlConnectionTransport(
            maxResponseBytes = 4,
            clock = { receivedAt },
            connectionFactory = { url ->
                FakeConnection(url, 200, """{"ok":true}""".toByteArray())
            }
        )
        val client = TsetmcRawClient(transport, maxResponseBytes = 4)
        val result = client.get("https://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, failure.error.kind)
        assertEquals(false, failure.error.retryable)
    }

    @Test
    fun `requires positive timeouts and response limit`() {
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(connectTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(readTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(requestTimeoutMillis = 0) }
        assertFailsWith<IllegalArgumentException> { TsetmcUrlConnectionTransport(maxResponseBytes = 0) }
    }

    @Test
    fun `rejects non HTTPS URL before opening connection`() {
        var opened = false
        val transport = TsetmcUrlConnectionTransport(
            connectionFactory = { opened = true; FakeConnection(it, 200, byteArrayOf()) }
        )
        assertFailsWith<IllegalArgumentException> {
            transport.get("http://cdn.tsetmc.com/api/Instrument/GetInstrumentInfo/123")
        }
        assertEquals(false, opened)
    }
}
