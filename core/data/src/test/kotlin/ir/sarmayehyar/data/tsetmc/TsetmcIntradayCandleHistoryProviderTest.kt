package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcIntradayCandleHistoryProviderTest {
    private val code = TsetmcInsCode("46348559193224090")
    private val instrument = InstrumentId(code.value)
    private val receivedAt = Instant.parse("2026-12-23T06:10:00Z")
    private val date = java.time.LocalDate.parse("2026-12-23")
    private val payload = """{"tradeHistory":[
      {"insCode":"46348559193224090","hEven":90200,"pTran":103,"qTitTran":7,"canceled":false},
      {"insCode":"46348559193224090","hEven":90000,"pTran":100,"qTitTran":10,"canceled":false},
      {"insCode":"46348559193224090","hEven":90400,"pTran":98,"qTitTran":3,"canceled":false},
      {"insCode":"46348559193224090","hEven":90100,"pTran":111,"qTitTran":9,"canceled":true}
    ]}"""

    private fun query(
        interval: CandleInterval = CandleInterval.FIVE_MINUTES,
        from: Instant = Instant.parse("2026-12-23T05:30:00Z"),
        until: Instant = Instant.parse("2026-12-23T06:00:00Z")
    ) = CandleQuery(instrument, interval, from, until)

    @Test
    fun `aggregates detailed trades into intraday bars for requested date`() {
        var calls = 0
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            calls++
            assertEquals(TsetmcEndpoints.tradeHistory(code, date, false), url)
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            TsetmcIntradayCandleHistoryProvider(client).fetchCandles(query())
        )
        assertEquals(1, calls)
        assertEquals(1, result.value.size)
        val candle = result.value.single()
        assertEquals(CandleInterval.FIVE_MINUTES, candle.interval)
        assertEquals(java.math.BigDecimal("100"), candle.open)
        assertEquals(java.math.BigDecimal("98"), candle.close)
        assertEquals(java.math.BigDecimal("103"), candle.high)
        assertEquals(java.math.BigDecimal("98"), candle.low)
        assertEquals(20L, candle.volume)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `probes each calendar date sequentially and accepts empty holiday response`() {
        val secondDate = date.plusDays(1)
        val requested = mutableListOf<String>()
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            requested += url
            val body = if (url.endsWith("20261223/false")) payload else """{"tradeHistory":[]}"""
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            TsetmcIntradayCandleHistoryProvider(client).fetchCandles(
                query(until = Instant.parse("2026-12-24T06:00:00Z"))
            )
        )
        assertEquals(
            listOf(
                TsetmcEndpoints.tradeHistory(code, date, false),
                TsetmcEndpoints.tradeHistory(code, secondDate, false)
            ),
            requested
        )
        assertEquals(1, result.value.size)
    }

    @Test
    fun `rejects calendar windows above the configured safety cap without network calls`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcIntradayCandleHistoryProvider(client, maxCalendarDays = 3).fetchCandles(
                query(
                    from = Instant.parse("2026-12-01T05:30:00Z"),
                    until = Instant.parse("2026-12-05T06:00:00Z")
                )
            )
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `rejects daily interval without network calls`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcIntradayCandleHistoryProvider(client).fetchCandles(
                query(interval = CandleInterval.ONE_DAY)
            )
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `propagates upstream errors rather than treating failures as holidays`() {
        val client = TsetmcRawClient(TsetmcHttpTransport {
            TsetmcHttpResponse(503, "upstream unavailable", receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcIntradayCandleHistoryProvider(client).fetchCandles(query())
        )
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
    @Test
    fun `fetches one trade tape and derives all three intervals`() {
        var calls = 0
        val client = TsetmcRawClient(TsetmcHttpTransport { url ->
            calls++
            assertEquals(TsetmcEndpoints.tradeHistory(code, date, false), url)
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        })
        val result = assertIs<ProviderResult.Success<Map<CandleInterval, List<ir.sarmayehyar.domain.MarketCandle>>>>(
            TsetmcIntradayCandleHistoryProvider(client).fetchIntervals(
                instrument,
                Instant.parse("2026-12-23T05:30:00Z"),
                Instant.parse("2026-12-23T06:00:00Z"),
                setOf(CandleInterval.FIVE_MINUTES, CandleInterval.ONE_HOUR, CandleInterval.THREE_HOURS)
            )
        )
        assertEquals(1, calls)
        assertEquals(1, result.value.getValue(CandleInterval.FIVE_MINUTES).size)
        assertEquals(1, result.value.getValue(CandleInterval.ONE_HOUR).size)
        assertEquals(1, result.value.getValue(CandleInterval.THREE_HOURS).size)
        assertEquals(receivedAt, result.receivedAt)
    }

}
