package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CodalStatementSheetClientTest {
    private val at = Instant.parse("2026-12-24T08:00:00Z")

    @Test
    fun loadsRequestedComparativeSheetAndPreservesNumericValue() {
        val html = """<html><script>var datasource = {"sheets":[
            {"tables":[{"cells":[{"rowSequence":0,"columnSequence":0,"value":"عنوان"},{"rowSequence":0,"columnSequence":1,"value":"۱"}]}]},
            {"tables":[{"cells":[{"rowSequence":0,"columnSequence":0,"value":"سود خالص"},{"rowSequence":0,"columnSequence":1,"value":"۱۲۳۴۵"}]}]}
        ]};</script></html>"""
        var requestedUrl: String? = null
        val documents = CodalDocumentClient(CodalHttpTransport { url, _ ->
            requestedUrl = url
            CodalHttpResponse(200, html, at, "text/html")
        })
        val client = CodalStatementSheetClient(documents)

        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(
            client.loadSheet("https://www.codal.ir/Reports/Decision.aspx?LetterSerial=abc", 1)
        )

        assertTrue(requestedUrl.orEmpty().contains("sheetId=1"))
        assertEquals(java.math.BigDecimal("12345"), result.value.findNumericValue(Regex("^سود خالص$")))
        assertEquals(at, result.receivedAt)
    }

    @Test
    fun rejectsInvalidReportUrlBeforeMakingNetworkRequest() {
        var calls = 0
        val documents = CodalDocumentClient(CodalHttpTransport { _, _ ->
            calls++
            CodalHttpResponse(200, "<html/>", at, "text/html")
        })
        val result = CodalStatementSheetClient(documents)
            .loadSheet("https://example.com/report", 0)

        assertIs<ProviderResult.Failure>(result)
        assertEquals(0, calls)
    }
}
