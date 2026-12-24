package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.DataQuality
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcMarketSnapshotProviderTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val code = "46348559193224090"

    private fun provider(payload: String): TsetmcMarketSnapshotProvider {
        val transport = TsetmcHttpTransport {
            TsetmcHttpResponse(200, payload, now, "application/json")
        }
        return TsetmcMarketSnapshotProvider(
            client = TsetmcRawClient(transport),
            now = { now },
            maxAgeSeconds = 7200
        )
    }

    @Test
    fun `maps closing price fields into normalized observations`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090",
              "pClosing":3150,"pDrCotVal":3160,"priceFirst":3100,
              "priceYesterday":3000,"priceMin":3050,"priceMax":3200,
              "priceChange":150,"priceChangePercent":5,"zTotTran":12000,
              "lastHEven":123045,"finalLastDate":20261222
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<*>>(
            provider(payload).fetchSnapshot(InstrumentId(code))
        )
        val snapshot = result.value as ir.sarmayehyar.domain.MarketSnapshot
        assertEquals(9, snapshot.observations.size)
        assertEquals("3150", snapshot.observation("closing_price")?.value.toString())
        assertEquals(DataQuality.VALID, snapshot.observation("closing_price")?.quality)
        assertEquals("percent", snapshot.observation("price_change_percent")?.unit)
        assertEquals(DataQuality.VALID, snapshot.observation("trade_count")?.quality)
    }

    @Test
    fun `keeps absent optional values explicitly missing`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,
              "lastHEven":123045,"finalLastDate":20261222
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<*>>(
            provider(payload).fetchSnapshot(InstrumentId(code))
        )
        val snapshot = result.value as ir.sarmayehyar.domain.MarketSnapshot
        assertEquals(DataQuality.MISSING, snapshot.observation("last_trade_price")?.quality)
        assertEquals(null, snapshot.observation("last_trade_price")?.value)
        assertEquals(DataQuality.MISSING, snapshot.observation("trade_count")?.quality)
    }

    @Test
    fun `rejects missing provider event timestamp instead of inventing receipt time`() {
        val payload = """
            {"closingPriceInfo":{"insCode":"46348559193224090","pClosing":3150}}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(
            provider(payload).fetchSnapshot(InstrumentId(code))
        )
        assertEquals("TSETMC closing-price event timestamp is missing or invalid", result.error.message)
    }

    @Test
    fun `rejects non TSETMC instrument without calling transport`() {
        var calls = 0
        val client = TsetmcRawClient(TsetmcHttpTransport {
            calls++
            TsetmcHttpResponse(200, "{}", now)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcMarketSnapshotProvider(client, now = { now })
                .fetchSnapshot(InstrumentId("instrument-1"))
        )
        assertEquals(0, calls)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
