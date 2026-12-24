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
import kotlin.test.assertFailsWith

class TsetmcCandleHistoryProviderTest {
    private val insCode = "46348559193224090"
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val now = Instant.parse("2026-12-22T10:01:00Z")

    private val payload = """
        {"closingPriceDaily":[
          {"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000},
          {"insCode":"46348559193224090","dEven":20261220,"priceFirst":100,"priceMax":115,"priceMin":95,"pClosing":110,"qTotTran5J":7000},
          {"insCode":"46348559193224090","dEven":20261219,"priceFirst":90,"priceMax":105,"priceMin":85,"pClosing":100,"qTotTran5J":6000}
        ]}
    """.trimIndent()

    private fun provider(body: String = payload, historyLimit: Int = 0, expectedCount: Int = 4): TsetmcCandleHistoryProvider {
        val transport = TsetmcHttpTransport { url ->
            assertEquals(
                TsetmcEndpoints.dailyClosingPrices(TsetmcInsCode(insCode), expectedCount),
                url
            )
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        }
        return TsetmcCandleHistoryProvider(
            client = TsetmcRawClient(transport),
            historyLimit = historyLimit,
            clock = { now }
        )
    }

    private fun query(
        interval: CandleInterval = CandleInterval.ONE_DAY,
        from: Instant = Instant.parse("2026-12-20T00:00:00Z"),
        until: Instant = Instant.parse("2026-12-22T00:00:00Z"),
        instrument: String = insCode
    ) = CandleQuery(InstrumentId(instrument), interval, from, until)

    @Test
    fun `requests a bounded number of rows based on the requested calendar window`() {
        val longWindow = query(
            from = Instant.parse("2025-08-01T00:00:00Z"),
            until = Instant.parse("2026-12-22T00:00:00Z")
        )
        val expectedRows = 510
        val transport = TsetmcHttpTransport { url ->
            assertEquals(
                TsetmcEndpoints.dailyClosingPrices(TsetmcInsCode(insCode), expectedRows),
                url
            )
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        }
        val result = TsetmcCandleHistoryProvider(
            client = TsetmcRawClient(transport),
            clock = { now }
        ).fetchCandles(longWindow)
        assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(result)
    }

    @Test
    fun `explicit history limit overrides the calculated request count`() {
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            provider(historyLimit = 37, expectedCount = 37).fetchCandles(query())
        )
        assertEquals(2, result.value.size)
    }

    @Test
    fun `maps parsed daily history into bounded provider contract`() {
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            provider().fetchCandles(query())
        )
        assertEquals(2, result.value.size)
        assertEquals(7000L, result.value.first().volume)
        assertEquals(9000L, result.value.last().volume)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `excludes candles that only touch the query boundaries`() {
        val boundaryPayload = """
            {"closingPriceDaily":[
              {"insCode":"46348559193224090","dEven":20261222,"priceFirst":120,"priceMax":135,"priceMin":115,"pClosing":130,"qTotTran5J":10000},
              {"insCode":"46348559193224090","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000},
              {"insCode":"46348559193224090","dEven":20261220,"priceFirst":100,"priceMax":115,"priceMin":95,"pClosing":110,"qTotTran5J":7000}
            ]}
        """.trimIndent()

        // Tehran midnight boundaries: Dec 21 candle opens at from and
        // Dec 22 candle opens exactly at until. Adjacent bars only touch
        // the half-open query interval and must not be included.
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            provider(boundaryPayload, expectedCount = 3).fetchCandles(
                query(
                    from = Instant.parse("2026-12-20T20:30:00Z"),
                    until = Instant.parse("2026-12-21T20:30:00Z")
                )
            )
        )

        assertEquals(1, result.value.size)
        assertEquals(9000L, result.value.single().volume)
        assertEquals(
            Instant.parse("2026-12-20T20:30:00Z"),
            result.value.single().openTime
        )
    }

    @Test
    fun `returns empty successful history when requested window has no bars`() {
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.domain.MarketCandle>>>(
            provider().fetchCandles(
                query(
                    from = Instant.parse("2027-01-01T00:00:00Z"),
                    until = Instant.parse("2027-01-03T00:00:00Z")
                )
            )
        )
        assertEquals(emptyList(), result.value)
    }

    @Test
    fun `query contract rejects reversed and empty date ranges`() {
        assertFailsWith<IllegalArgumentException> {
            query(
                from = Instant.parse("2026-12-22T00:00:00Z"),
                until = Instant.parse("2026-12-21T00:00:00Z")
            )
        }
        assertFailsWith<IllegalArgumentException> {
            query(
                from = Instant.parse("2026-12-21T00:00:00Z"),
                until = Instant.parse("2026-12-21T00:00:00Z")
            )
        }
    }

    @Test
    fun `rejects unsupported interval without calling transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcCandleHistoryProvider(client, clock = { now })
                .fetchCandles(query(interval = CandleInterval.FIVE_MINUTES))
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `rejects non TSETMC instrument identifiers before network call`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport {
            called = true
            TsetmcHttpResponse(200, payload, receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcCandleHistoryProvider(client, clock = { now })
                .fetchCandles(query(instrument = "IRO1TEST0001"))
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, called)
    }

    @Test
    fun `propagates parser failures without converting them to empty history`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("{}").fetchCandles(query())
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `propagates transport failures explicitly`() {
        val client = TsetmcRawClient(TsetmcHttpTransport {
            TsetmcHttpResponse(503, "upstream unavailable", receivedAt)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcCandleHistoryProvider(client, clock = { now }).fetchCandles(query())
        )
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
}
