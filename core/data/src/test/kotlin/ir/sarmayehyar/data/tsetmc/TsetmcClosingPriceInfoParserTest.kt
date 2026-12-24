package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.ProviderInstrumentStatus
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcClosingPriceInfoParserTest {
    private val code = TsetmcInsCode("46348559193224090")
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcClosingPriceInfoParser()

    @Test
    fun `parses closing and last price plus trading state observation`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090",
              "pClosing":3150,
              "pDrCotVal":3160,
              "priceFirst":3100,
              "priceYesterday":3000,
              "priceMin":3050,
              "priceMax":3200,
              "priceChange":150,
              "priceChangePercent":5,
              "zTotTran":12000,
              "lastHEven":123045,
              "finalLastDate":20261221,
              "instrumentState":{"cEtaval":"A ","cEtavalTitle":"مجاز"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(BigDecimal("3150"), result.value.closingPrice)
        assertEquals(BigDecimal("3160"), result.value.lastTradePrice)
        assertEquals(BigDecimal("5"), result.value.priceChangePercent)
        assertEquals(BigDecimal("12000"), result.value.tradeCount)
        assertEquals("مجاز", result.value.instrumentStatus)
        assertEquals("A ", result.value.instrumentStatusCode)
        assertEquals(ProviderInstrumentStatus.ACTIVE, result.value.normalizedStatus)
        assertEquals(receivedAt, result.value.statusObservedAt)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `normalizes numeric InsCode without floating point rounding`() {
        val payload = """{"closingPriceInfo":{"insCode":4.634855919322409E16,"pClosing":3150}}"""
        val result = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(code, result.value.insCode)
        assertEquals(BigDecimal("3150"), result.value.closingPrice)
    }

    @Test
    fun `preserves missing optional values as null`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090",
              "pClosing":3150,
              "instrumentState":null
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(null, result.value.lastTradePrice)
        assertEquals(null, result.value.tradeCount)
        assertEquals(null, result.value.instrumentStatus)
        assertEquals(null, result.value.statusObservedAt)
        assertEquals(ProviderInstrumentStatus.UNKNOWN, result.value.normalizedStatus)
    }

    @Test
    fun `parses halted status observation without requiring last trade time`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090",
              "pClosing":3150,
              "instrumentState":{"cEtaval":"IS","cEtavalTitle":"ممنوع-متوقف"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(null, result.value.lastTradeDate)
        assertEquals(null, result.value.lastTradeTime)
        assertEquals(ProviderInstrumentStatus.HALTED, result.value.normalizedStatus)
        assertEquals(receivedAt, result.value.statusObservedAt)
    }

    @Test
    fun `rejects malformed instrument state instead of silently dropping it`() {
        val malformedState = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","pClosing":100,"instrumentState":"مجاز"}}""",
            code, receivedAt
        )
        val malformedTitle = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","pClosing":100,"instrumentState":{"cEtavalTitle":{}}}}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformedState).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformedTitle).error.kind)
    }

    @Test
    fun `rejects another instrument code`() {
        val payload = """
            {"closingPriceInfo":{"insCode":"12345678901234567","pClosing":100}}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects no price data and inverted daily range`() {
        val noPrice = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","zTotTran":0}}""",
            code, receivedAt
        )
        val inverted = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","priceMin":200,"priceMax":100}}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(noPrice).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(inverted).error.kind)
    }

    @Test
    fun `rejects negative market prices and trade counts while preserving zero`() {
        val negativePrice = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","pClosing":-1}}""",
            code, receivedAt
        )
        val negativeTradeCount = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","pClosing":0,"zTotTran":-1}}""",
            code, receivedAt
        )
        val zeroValues = parser.parse(
            """{"closingPriceInfo":{"insCode":"46348559193224090","pClosing":0,"zTotTran":0}}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negativePrice).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negativeTradeCount).error.kind)
        val acceptedZero = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(zeroValues)
        assertEquals(BigDecimal.ZERO, acceptedZero.value.closingPrice)
        assertEquals(BigDecimal.ZERO, acceptedZero.value.tradeCount)
    }

    @Test
    fun `accepts numeric strings in price count and timestamp fields`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090",
              "pClosing":"3150",
              "pDrCotVal":"3160.5",
              "zTotTran":"12",
              "lastHEven":"123045",
              "finalLastDate":"20261221"
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<TsetmcClosingPriceInfo>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(BigDecimal("3150"), result.value.closingPrice)
        assertEquals(BigDecimal("3160.5"), result.value.lastTradePrice)
        assertEquals(BigDecimal("12"), result.value.tradeCount)
        assertEquals(123045, result.value.lastTradeTime)
        assertEquals(20261221, result.value.lastTradeDate)
    }

    @Test
    fun `rejects fractional trade counts`() {
        val payload = """
            {"closingPriceInfo":{"insCode":"46348559193224090","pClosing":100,"zTotTran":12.5}}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects malformed numeric field`() {
        val payload = """
            {"closingPriceInfo":{"insCode":"46348559193224090","pClosing":"not-a-price"}}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
