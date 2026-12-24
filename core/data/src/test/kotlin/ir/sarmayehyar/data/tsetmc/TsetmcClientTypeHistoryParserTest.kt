package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcClientTypeHistoryParserTest {
    private val code = TsetmcInsCode("46348559193224090")
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcClientTypeHistoryParser()

    private fun row(date: Int, buyValue: String = "120000", sellValue: String = "70000") = """
        {
          "recDate": $date,
          "insCode": "46348559193224090",
          "buy_I_Volume": 1000,
          "buy_N_Volume": 500,
          "buy_I_Value": $buyValue,
          "buy_N_Value": 80000,
          "buy_I_Count": 20,
          "buy_N_Count": 4,
          "sell_I_Volume": 700,
          "sell_N_Volume": 900,
          "sell_I_Value": $sellValue,
          "sell_N_Value": 110000,
          "sell_I_Count": 12,
          "sell_N_Count": 6
        }
    """.trimIndent()

    @Test
    fun `parses daily client type and derives signed net values`() {
        val payload = """{"clientType":[${row(20261221)}]}"""
        val result = assertIs<ProviderResult.Success<List<TsetmcClientTypeDay>>>(
            parser.parse(payload, code, receivedAt)
        )
        val day = result.value.single()
        assertEquals(LocalDate.parse("2026-12-21"), day.tradingDate)
        assertEquals(BigDecimal("50000"), day.naturalNetValue)
        assertEquals(BigDecimal("-30000"), day.legalNetValue)
        assertEquals(20L, day.naturalBuyCount)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `sorts history chronologically`() {
        val payload = """{"clientType":[${row(20261222)},${row(20261220)}]}"""
        val result = assertIs<ProviderResult.Success<List<TsetmcClientTypeDay>>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(
            listOf(LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-22")),
            result.value.map { it.tradingDate }
        )
    }

    @Test
    fun `accepts a valid empty history as empty not fabricated zeros`() {
        val result = assertIs<ProviderResult.Success<List<TsetmcClientTypeDay>>>(
            parser.parse("""{"clientType":[]}""", code, receivedAt)
        )
        assertEquals(emptyList(), result.value)
    }

    @Test
    fun `rejects wrong instrument code`() {
        val payload = """{"clientType":[${row(20261221).replace("46348559193224090", "12345678901234567")}]}"""
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing numeric field rather than replacing it with zero`() {
        val payload = """{"clientType":[${row(20261221).replace("\"buy_I_Value\": 120000,", "")}]}"""
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects numeric strings in client type metrics and date`() {
        val quotedMetric = row(20261221).replace("\"buy_I_Value\": 120000", "\"buy_I_Value\": \"120000\"")
        val quotedDate = row(20261221).replace("\"recDate\": 20261221", "\"recDate\": \"20261221\"")
        val metricResult = parser.parse("""{"clientType":[$quotedMetric]}""", code, receivedAt)
        val dateResult = parser.parse("""{"clientType":[$quotedDate]}""", code, receivedAt)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(metricResult).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(dateResult).error.kind)
    }

    @Test
    fun `rejects negative natural buy volume`() {
        val invalidRow = row(20261221).replace("\"buy_I_Volume\": 1000", "\"buy_I_Volume\": -1")
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"clientType":[$invalidRow]}""", code, receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects negative natural sell volume`() {
        val invalidRow = row(20261221).replace("\"sell_I_Volume\": 700", "\"sell_I_Volume\": -1")
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"clientType":[$invalidRow]}""", code, receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects negative participant counts`() {
        val invalidRow = row(20261221).replace("\"buy_I_Count\": 20", "\"buy_I_Count\": -1")
        val result = assertIs<ProviderResult.Failure>(
            parser.parse("""{"clientType":[$invalidRow]}""", code, receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects negative values and counts across natural and legal sides`() {
        val invalidFields = listOf(
            "\"buy_I_Volume\": 1000" to "\"buy_I_Volume\": -1",
            "\"buy_N_Volume\": 500" to "\"buy_N_Volume\": -1",
            "\"sell_I_Volume\": 700" to "\"sell_I_Volume\": -1",
            "\"sell_N_Volume\": 900" to "\"sell_N_Volume\": -1",
            "\"buy_I_Value\": 120000" to "\"buy_I_Value\": -1",
            "\"buy_N_Value\": 80000" to "\"buy_N_Value\": -1",
            "\"sell_I_Value\": 70000" to "\"sell_I_Value\": -1",
            "\"sell_N_Value\": 110000" to "\"sell_N_Value\": -1",
            "\"buy_I_Count\": 20" to "\"buy_I_Count\": -1",
            "\"buy_N_Count\": 4" to "\"buy_N_Count\": -1",
            "\"sell_I_Count\": 12" to "\"sell_I_Count\": -1",
            "\"sell_N_Count\": 6" to "\"sell_N_Count\": -1"
        )

        invalidFields.forEach { (valid, invalid) ->
            val invalidRow = row(20261221).replace(valid, invalid)
            val result = parser.parse("""{"clientType":[$invalidRow]}""", code, receivedAt)
            val failure = assertIs<ProviderResult.Failure>(result)
            assertEquals(ProviderFailureKind.INVALID_PAYLOAD, failure.error.kind)
        }
    }

    @Test
    fun `rejects duplicate dates`() {
        val payload = """{"clientType":[${row(20261221)},${row(20261221)}]}"""
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
