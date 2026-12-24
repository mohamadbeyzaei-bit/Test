package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class CodalStatementSheetParserTest {
    private val parser = CodalStatementSheetParser()

    private fun html(sheet: String = """
        {"sheets":[
          {"tables":[{"cells":[
            {"rowSequence":0,"columnSequence":0,"value":"جمع کل دارایی‌ها"},
            {"rowSequence":0,"columnSequence":1,"value":"۱٬۲۳۴٬۵۶۷"},
            {"rowSequence":1,"columnSequence":0,"value":"سود (زیان) خالص دوره"},
            {"rowSequence":1,"columnSequence":1,"value":"(۲۵۰٬۰۰۰)"}
          ]}]},
          {"tables":[{"cells":[
            {"rowSequence":0,"columnSequence":0,"value":"سود خالص"},
            {"rowSequence":0,"columnSequence":1,"value":"۹۹۹"}
          ]}]}
        ]}
    """.trimIndent()) = "<html><script>var datasource = $sheet;</script></html>"

    @Test fun parsesSheetCellsAndPersianFinancialNumbers() {
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(
            parser.parse(html(), 0, Instant.EPOCH)
        )
        assertEquals(BigDecimal("1234567"), result.value.findNumericValue(Regex("^جمع کل دارایی‌ها$")))
        assertEquals(BigDecimal("-250000"), result.value.findNumericValue(Regex("^سود \\(زیان\\) خالص دوره$")))
    }

    @Test fun selectsRequestedSheetIndex() {
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(
            parser.parse(html(), 1, Instant.EPOCH)
        )
        assertEquals(BigDecimal("999"), result.value.findNumericValue(Regex("^سود خالص$")))
    }

    @Test fun handlesBracesInsideQuotedJavascriptStrings() {
        val source = """{"sheets":[{"tables":[{"cells":[{"rowSequence":0,"columnSequence":0,"value":"label } { value"},{"rowSequence":0,"columnSequence":1,"value":"42"}]}]}]}"""
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(parser.parse(html(source), 0))
        assertEquals(BigDecimal("42"), result.value.findNumericValue(Regex("label")))
    }

    @Test fun cellsFromDifferentTablesAreNotJoinedAcrossRows() {
        val source = """{"sheets":[{"tables":[
          {"cells":[{"rowSequence":0,"columnSequence":0,"value":"سود خالص"}]},
          {"cells":[{"rowSequence":0,"columnSequence":1,"value":"777"}]}
        ]}]}"""
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(parser.parse(html(source), 0))
        assertNull(result.value.findNumericValue(Regex("^سود خالص$")))
    }


    @Test fun extractsAllComparativeNumericColumnsInSourceOrder() {
        val source = """{"sheets":[{"tables":[{"cells":[
          {"rowSequence":0,"columnSequence":0,"value":"سود خالص"},
          {"rowSequence":0,"columnSequence":1,"value":"۱٬۲۰۰"},
          {"rowSequence":0,"columnSequence":2,"value":"۹۵۰"},
          {"rowSequence":0,"columnSequence":3,"value":"—"},
          {"rowSequence":0,"columnSequence":4,"value":"(۳۰۰)"}
        ]}]}]}"""
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(parser.parse(html(source), 0))
        assertEquals(
            listOf(BigDecimal("1200"), BigDecimal("950"), BigDecimal("-300")),
            result.value.findNumericValues(Regex("^سود خالص$"))
        )
        assertEquals(BigDecimal("1200"), result.value.findNumericValue(Regex("^سود خالص$")))
    }

    @Test fun addsOrReplacesSheetIdOnValidatedReportUrl() {
        assertEquals(
            "https://www.codal.ir/Reports/Decision.aspx?LetterSerial=abc&sheetId=1",
            CodalDocumentUrl.sheet("https://www.codal.ir/Reports/Decision.aspx?LetterSerial=abc&sheetId=0", 1)
        )
        assertNull(CodalDocumentUrl.sheet("https://example.com/report", 0))
        assertNull(CodalDocumentUrl.sheet("https://www.codal.ir/report", 1001))
    }

    @Test fun missingLabelRemainsNull() {
        val result = assertIs<ProviderResult.Success<CodalStatementSheet>>(parser.parse(html(), 0))
        assertNull(result.value.findNumericValue(Regex("^EPS$")))
    }

    @Test fun duplicateCellCoordinatesAreRejectedAsAmbiguous() {
        val source = """{"sheets":[{"tables":[{"cells":[
          {"rowSequence":0,"columnSequence":0,"value":"سود خالص"},
          {"rowSequence":0,"columnSequence":0,"value":"۹۹۹"}
        ]}]}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(html(source), 0))
    }

    @Test fun malformedOrMissingDatasourceIsRejected() {
        assertIs<ProviderResult.Failure>(parser.parse("<html>no datasource</html>", 0))
        assertIs<ProviderResult.Failure>(parser.parse("<script>var datasource = {bad};</script>", 0))
        assertIs<ProviderResult.Failure>(parser.parse(html(), 3))
    }

    @Test fun rejectsOversizedInputAndInvalidSheetIndex() {
        assertIs<ProviderResult.Failure>(parser.parse(html(), -1))
        assertIs<ProviderResult.Failure>(parser.parse("x".repeat(8 * 1024 * 1024 + 1), 0))
    }
}
