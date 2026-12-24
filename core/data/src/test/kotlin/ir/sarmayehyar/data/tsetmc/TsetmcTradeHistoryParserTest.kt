package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith

class TsetmcTradeHistoryParserTest {
    private val parser = TsetmcTradeHistoryParser()
    private val code = TsetmcInsCode("12345678901234567")
    private val date = LocalDate.parse("2026-12-23")
    private val receivedAt = Instant.parse("2026-12-23T12:00:00Z")
    private val instrument = InstrumentId(code.value)

    @Test
    fun `parses detailed trades and excludes cancelled rows`() {
        val payload = """{"tradeHistory":[
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":false},
            {"hEven":90100,"pTran":110,"qTitTran":20,"canceled":true},
            {"hEven":90200,"pTran":105,"qTitTran":5,"canceled":false}
        ]}"""
        val result = assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
            parser.parse(payload, code, date, receivedAt)
        )
        assertEquals(2, result.value.size)
        assertEquals(BigDecimal("100"), result.value.first().price)
        assertEquals(BigDecimal("105"), result.value.last().price)
    }

    @Test
    fun `rejects a trade row carrying a different instrument code`() {
        val payload = """{"tradeHistory":[{"insCode":"99999999999999999","hEven":90000,"pTran":100,"qTitTran":10,"canceled":false}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(payload, code, date, receivedAt))
    }

    @Test
    fun `fails closed when cancellation flag is missing`() {
        val payload = """{"tradeHistory":[{"hEven":90000,"pTran":100,"qTitTran":10}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(payload, code, date, receivedAt))
    }

    @Test
    fun `rejects invalid time price and volume`() {
        val badTime = """{"tradeHistory":[{"hEven":250000,"pTran":100,"qTitTran":10,"canceled":false}]}"""
        val badPrice = """{"tradeHistory":[{"hEven":90000,"pTran":0,"qTitTran":10,"canceled":false}]}"""
        val badVolume = """{"tradeHistory":[{"hEven":90000,"pTran":100,"qTitTran":0,"canceled":false}]}"""
        assertIs<ProviderResult.Failure>(parser.parse(badTime, code, date, receivedAt))
        assertIs<ProviderResult.Failure>(parser.parse(badPrice, code, date, receivedAt))
        assertIs<ProviderResult.Failure>(parser.parse(badVolume, code, date, receivedAt))
    }

    @Test
    fun `aggregates five minute candles with chronological OHLCV`() {
        val payload = """{"tradeHistory":[
            {"hEven":90430,"pTran":103,"qTitTran":7,"canceled":false},
            {"hEven":90000,"pTran":100,"qTitTran":10,"canceled":false},
            {"hEven":90400,"pTran":98,"qTitTran":3,"canceled":false},
            {"hEven":91000,"pTran":105,"qTitTran":4,"canceled":false}
        ]}"""
        val trades = assertIs<ProviderResult.Success<List<TsetmcTradeHistoryParser.Trade>>>(
            parser.parse(payload, code, date, receivedAt)
        ).value
        val candles = parser.toCandles(trades, instrument, CandleInterval.FIVE_MINUTES)
        assertEquals(2, candles.size)
        assertEquals(BigDecimal("100"), candles[0].open)
        assertEquals(BigDecimal("103"), candles[0].close)
        assertEquals(BigDecimal("103"), candles[0].high)
        assertEquals(BigDecimal("98"), candles[0].low)
        assertEquals(20L, candles[0].volume)
        assertEquals("TSETMC_TRADE_HISTORY", candles[0].source)
    }

    @Test
    fun `supports independent hourly and three hour buckets`() {
        val trades = listOf(
            trade("2026-12-23T09:05:00+03:30", "100", 1),
            trade("2026-12-23T10:05:00+03:30", "101", 2),
            trade("2026-12-23T12:05:00+03:30", "102", 3)
        )
        val hourly = parser.toCandles(trades, instrument, CandleInterval.ONE_HOUR)
        val threeHourly = parser.toCandles(trades, instrument, CandleInterval.THREE_HOURS)
        assertEquals(3, hourly.size)
        assertEquals(2, threeHourly.size)
        assertEquals(3L, threeHourly.first().volume)
        assertEquals(3L, threeHourly.last().volume)
    }

    @Test
    fun `rejects daily and unsupported intervals for trade aggregation`() {
        assertFailsWith<IllegalArgumentException> {
            parser.toCandles(emptyList(), instrument, CandleInterval.ONE_DAY)
        }
    }

    private fun trade(time: String, price: String, volume: Long) =
        TsetmcTradeHistoryParser.Trade(
            Instant.parse(time).atZone(ZoneId.of("Asia/Tehran")).toInstant(),
            BigDecimal(price),
            volume
        )
}
