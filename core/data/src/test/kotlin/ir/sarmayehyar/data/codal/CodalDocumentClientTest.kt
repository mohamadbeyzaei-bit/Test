package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class CodalDocumentClientTest {
    private val at = Instant.parse("2026-12-22T10:00:00Z")

    @Test fun resolvesRelativeAndAbsoluteCodalDisclosureUrlsSafely() {
        assertEquals(
            "https://codal.ir/Reports/Decision.aspx?LetterSerial=123",
            CodalDocumentUrl.resolve("/Reports/Decision.aspx?LetterSerial=123")
        )
        assertEquals(
            "https://www.codal.ir/Reports/Decision.aspx?LetterSerial=123",
            CodalDocumentUrl.resolve("https://www.codal.ir/Reports/Decision.aspx?LetterSerial=123")
        )
        assertEquals(null, CodalDocumentUrl.resolve("https://evil.example/report"))
        assertEquals(null, CodalDocumentUrl.resolve("//evil.example/report"))
        assertEquals(null, CodalDocumentUrl.resolve("http://www.codal.ir/report"))
        assertEquals(null, CodalDocumentUrl.resolve(" "))
    }

    @Test fun buildsSafeReportAndDownloadUrls() {
        assertEquals(
            "https://www.codal.ir/Reports/Decision.aspx?LetterSerial=abc%3D%3D&rt=0&let=6&ct=0&ft=-1",
            CodalDocumentUrl.reportPage("abc==", 6)
        )
        assertEquals(
            "https://www.codal.ir/DownloadFile.aspx?hs=abc%3D%3D&ft=1005&let=6",
            CodalDocumentUrl.pdf("abc==", 6)
        )
        assertEquals(
            "https://excel.codal.ir/service/Excel/GetAll/abc%3D%3D/0",
            CodalDocumentUrl.excel("abc==")
        )
        assertEquals(
            "https://www.codal.ir/Reports/Attachment.aspx?LetterSerial=abc%3D%3D",
            CodalDocumentUrl.attachments("abc==")
        )
        assertNull(CodalDocumentUrl.pdf("abc", 0))
        assertNull(CodalDocumentUrl.excel("bad serial"))
    }

    @Test fun acceptsHtmlSheetPayloadWithoutJsonAssumption() {
        val html = "<html><body>صورت سود و زیان</body></html>"
        val client = CodalDocumentClient(
            CodalHttpTransport { _, _ -> CodalHttpResponse(200, html, at, "text/html; charset=utf-8") }
        )
        val result = assertIs<ProviderResult.Success<String>>(
            client.get("https://www.codal.ir/Reports/Decision.aspx?LetterSerial=123&sheetId=1")
        )
        assertEquals(html, result.value)
    }

    @Test fun rejectsNonCodalAndInsecureUrlsBeforeTransport() {
        var calls = 0
        val client = CodalDocumentClient(CodalHttpTransport { _, _ ->
            calls++
            CodalHttpResponse(200, "ok", at, "text/plain")
        })
        for (url in listOf(
            "http://www.codal.ir/report",
            "https://codal.ir.evil.example/report",
            "https://evil.example/report",
            "https://user@www.codal.ir/report",
            "https://www.codal.ir:444/report"
        )) {
            val result = assertIs<ProviderResult.Failure>(client.get(url))
            assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        }
        assertEquals(0, calls)
    }

    @Test fun rejectsCodalLookalikeHostsCredentialsFragmentsAndUnexpectedPorts() {
        val rejected = listOf(
            "https://codal.ir.evil.example/report",
            "https://evilcodal.ir/report",
            "https://user@www.codal.ir/report",
            "https://www.codal.ir:444/report",
            "https://www.codal.ir/report#fragment"
        )
        rejected.forEach { assertNull(CodalDocumentUrl.resolve(it)) }
        assertEquals(
            "https://reports.codal.ir/report",
            CodalDocumentUrl.resolve("https://reports.codal.ir/report")
        )
    }

    @Test fun mapsRateLimitAndServerErrors() {
        val limited = CodalDocumentClient(CodalHttpTransport { _, _ ->
            CodalHttpResponse(429, "slow down", at, "text/plain")
        }).get("https://www.codal.ir/report")
        assertEquals(ProviderFailureKind.RATE_LIMITED, assertIs<ProviderResult.Failure>(limited).error.kind)

        val unavailable = CodalDocumentClient(CodalHttpTransport { _, _ ->
            CodalHttpResponse(503, "unavailable", at, "text/plain")
        }).get("https://www.codal.ir/report")
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, assertIs<ProviderResult.Failure>(unavailable).error.kind)
    }

    @Test fun enforcesResponseSizeLimit() {
        val client = CodalDocumentClient(
            CodalHttpTransport { _, _ -> CodalHttpResponse(200, "123456", at, "text/html") },
            maxResponseBytes = 5
        )
        val result = assertIs<ProviderResult.Failure>(client.get("https://www.codal.ir/report"))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
