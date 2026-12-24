package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcDailyCandlesParserTest {
    private val code = TsetmcInsCode("46348559193224090")
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcDailyCandlesParser()

    @Test
    fun `parses daily OHLCV and sorts chronologically`() {
        val payload = """
            {"closingPriceDaily":[
              {"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"pDrCotVal":122,"priceYesterday":115,"qTotTran5J":9000,"qTotCap":123456789000},
              {"insCode":"46348559193224090","dEven":20261220,"priceFirst":100,"priceMax":115,"priceMin":95,"pClosing":110,"qTotTran5J":7000}
            ]}
        """.trimIndent()

        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(2, result.value.size)
        val first = result.value.first()
        assertEquals(CandleInterval.ONE_DAY, first.interval)
        assertEquals(BigDecimal("100"), first.open)
        assertEquals(BigDecimal("115"), first.high)
        assertEquals(BigDecimal("95"), first.low)
        assertEquals(BigDecimal("110"), first.close)
        assertEquals(null, first.lastTradePrice)
        assertEquals(7000L, first.volume)
        assertEquals(null, first.previousClose)
        assertEquals(
            java.time.LocalDate.parse("2026-12-20").atStartOfDay(ZoneId.of("Asia/Tehran")).toInstant(),
            first.openTime
        )
        assertEquals(BigDecimal("115"), result.value.last().previousClose)
        assertEquals(BigDecimal("122"), result.value.last().lastTradePrice)
        assertEquals(BigDecimal("123456789000"), result.value.last().tradedValueRial)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `preserves zero volume and zero prices as reported halt placeholders`() {
        val payload = """
            {"closingPriceDaily":[
              {"insCode":"46348559193224090","dEven":20261221,"priceFirst":0,"priceMax":0,"priceMin":0,"pClosing":0,"qTotTran5J":0}
            ]}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            parser.parse(payload, code, receivedAt)
        )
        assertEquals(BigDecimal.ZERO, result.value.single().close)
        assertEquals(0L, result.value.single().volume)
        assertEquals(null, result.value.single().previousClose)
    }

    @Test
    fun `rejects daily rows dated after response receipt time`() {
        val future = """
            {"closingPriceDaily":[
              {"insCode":"46348559193224090","dEven":20261223,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}
            ]}
        """.trimIndent()

        val result = assertIs<ProviderResult.Failure>(parser.parse(future, code, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing envelope malformed numbers and invalid OHLC range`() {
        val missing = parser.parse("{}", code, receivedAt)
        val malformed = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":"x","priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val invalidRange = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":130,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(missing).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformed).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(invalidRange).error.kind)
    }

    @Test
    fun `rejects instrument mismatch and duplicate dates`() {
        val mismatch = parser.parse(
            """{"closingPriceDaily":[{"insCode":"12345678901234567","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val duplicate = parser.parse(
            """{"closingPriceDaily":[
              {"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000},
              {"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}
            ]}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(mismatch).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(duplicate).error.kind)
    }

    @Test
    fun `rejects numeric strings in daily candle fields`() {
        val quotedPrice = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":"110","priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val quotedDate = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":"20261221","priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val quotedVolume = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":"9000"}]}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedPrice).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedDate).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedVolume).error.kind)
    }

    @Test
    fun `rejects malformed optional previous close and last trade price`() {
        val malformedPreviousClose = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"priceYesterday":"bad","pDrCotVal":122,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val malformedLastTradePrice = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"priceYesterday":115,"pDrCotVal":"bad","qTotTran5J":9000}]}""",
            code, receivedAt
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(malformedPreviousClose).error.kind
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(malformedLastTradePrice).error.kind
        )
    }

    @Test
    fun `rejects malformed and negative reported traded value`() {
        val malformed = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000,"qTotCap":"bad"}]}""",
            code, receivedAt
        )
        val negative = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000,"qTotCap":-1}]}""",
            code, receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformed).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negative).error.kind)
    }

    @Test
    fun `rejects negative reported last trade price`() {
        val negativeLastTrade = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"pDrCotVal":-1,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(negativeLastTrade).error.kind
        )
    }

    @Test
    fun `rejects negative OHLC prices and negative volume`() {
        val negativePrice = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":-1,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000}]}""",
            code, receivedAt
        )
        val negativeVolume = parser.parse(
            """{"closingPriceDaily":[{"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":-1}]}""",
            code, receivedAt
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(negativePrice).error.kind
        )
        assertEquals(
            ProviderFailureKind.INVALID_PAYLOAD,
            assertIs<ProviderResult.Failure>(negativeVolume).error.kind
        )
    }

}
