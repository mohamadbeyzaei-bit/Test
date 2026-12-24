package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ClientTypeHistoryQuery
import ir.sarmayehyar.data.provider.InstrumentSearchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.MarketSnapshot
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Offline cross-adapter contract test. A single instrument and receipt instant
 * are shared across all feeds to catch identity/provenance drift at the boundary.
 */
class TsetmcMarketDataIntegrationContractTest {
    private val code = "46348559193224090"
    private val instrumentId = InstrumentId(code)
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")

    private val searchPayload = """{"instrumentSearch":[{"insCode":"$code","lVal18AFC":"فولاد","lVal30":"فولاد مباركه اصفهان","cIsin":"IRO1FOLD0009","flowTitle":"بازار بورس"}]}"""
    private val detailsPayload = """{"instrumentInfo":{"insCode":"$code","lVal18AFC":"فولاد","lVal30":"فولاد مباركه اصفهان","cIsin":"IRO1FOLD0009","flowTitle":"بازار بورس","flow":1}}"""
    private val snapshotPayload = """{"closingPriceInfo":{"insCode":"$code","pClosing":3150,"pDrCotVal":3160,"priceFirst":3100,"priceYesterday":3000,"priceMin":3050,"priceMax":3200,"priceChange":150,"priceChangePercent":5,"zTotTran":12000,"lastHEven":123045,"finalLastDate":20261222}}"""
    private val candlesPayload = """{"closingPriceDaily":[{"insCode":"$code","dEven":20261221,"priceFirst":110,"priceMax":125,"priceMin":105,"pClosing":120,"qTotTran5J":9000,"qTotCap":50000000000}]}"""
    private val activityPayload = """{"clientType":[{"recDate":20261222,"insCode":"$code","buy_I_Volume":1000,"buy_N_Volume":500,"buy_I_Value":120000,"buy_N_Value":80000,"buy_I_Count":20,"buy_N_Count":4,"sell_I_Volume":700,"sell_N_Volume":900,"sell_I_Value":70000,"sell_N_Value":110000,"sell_I_Count":12,"sell_N_Count":6}]}"""
    private val currentClientTypePayload = """{"clientType":{"buy_I_Volume":1000,"buy_N_Volume":500,"sell_I_Volume":700,"sell_N_Volume":900,"buy_CountI":20,"buy_CountN":4,"sell_CountI":12,"sell_CountN":6}}"""
    private val bestLimitsPayload = """{"bestLimits":[{"number":1,"zOrdMeDem":12,"zOrdMeOf":8,"pMeDem":3150,"pMeOf":3160,"qTitMeDem":120000,"qTitMeOf":90000}]}"""

    private fun sharedClient(): TsetmcRawClient = TsetmcRawClient(TsetmcHttpTransport { url ->
        val body = when {
            url.contains("GetInstrumentSearch/") -> searchPayload
            url.contains("GetInstrumentInfo/") -> detailsPayload
            url.contains("GetClosingPriceInfo/") -> snapshotPayload
            url.contains("GetClosingPriceDailyList/") -> candlesPayload
            url.contains("GetClientTypeHistory/") -> activityPayload
            url.contains("GetClientType/") -> currentClientTypePayload
            url.contains("/BestLimits/") -> bestLimitsPayload
            else -> error("Unexpected endpoint in integration test: $url")
        }
        TsetmcHttpResponse(200, body, receivedAt, "application/json")
    })

    @Test
    fun `all market adapters preserve instrument identity and common receipt provenance`() {
        val client = sharedClient()
        val search = assertIs<ProviderResult.Success<List<ir.sarmayehyar.data.provider.InstrumentSearchResult>>>(
            TsetmcInstrumentSearchProvider(client).search(InstrumentSearchQuery("فولاد"))
        )
        val details = assertIs<ProviderResult.Success<ir.sarmayehyar.data.provider.InstrumentDetails>>(
            TsetmcInstrumentDetailsProvider(client).fetchDetails(instrumentId)
        )
        val snapshot = assertIs<ProviderResult.Success<MarketSnapshot>>(
            TsetmcMarketSnapshotProvider(client, now = { receivedAt }, maxAgeSeconds = 7200)
                .fetchSnapshot(instrumentId)
        )
        val candles = assertIs<ProviderResult.Success<List<MarketCandle>>>(
            TsetmcCandleHistoryProvider(client).fetchCandles(
                CandleQuery(
                    instrumentId,
                    CandleInterval.ONE_DAY,
                    Instant.parse("2026-12-21T00:00:00Z"),
                    Instant.parse("2026-12-22T00:00:00Z")
                )
            )
        )
        val currentClientType = assertIs<ProviderResult.Success<TsetmcClientTypeSnapshot>>(
            TsetmcCurrentClientTypeProvider(client).fetchCurrentClientType(instrumentId)
        )
        val bestLimits = assertIs<ProviderResult.Success<TsetmcBestLimitsFeed>>(
            TsetmcBestLimitsProvider(client).fetchBestLimits(instrumentId)
        )
        val tradingStatus = assertIs<ProviderResult.Success<ir.sarmayehyar.domain.InstrumentTradingAssessment>>(
            TsetmcTradingStatusProvider(client, now = { receivedAt }, maxAgeSeconds = 7200)
                .fetchTradingAssessment(instrumentId)
        )
        val activity = assertIs<ProviderResult.Success<List<ir.sarmayehyar.data.provider.ClientTypeDailyActivity>>>(
            TsetmcClientTypeHistoryProvider(client).fetchClientTypeHistory(
                ClientTypeHistoryQuery(
                    instrumentId,
                    LocalDate.parse("2026-12-22"),
                    LocalDate.parse("2026-12-22")
                )
            )
        )

        assertEquals(instrumentId, search.value.single().instrumentId)
        assertEquals(instrumentId, details.value.instrumentId)
        assertEquals(instrumentId, snapshot.value.instrumentId)
        assertEquals(instrumentId, candles.value.single().instrumentId)
        assertEquals(LocalDate.parse("2026-12-22"), activity.value.single().tradingDate)
        assertEquals(instrumentId, bestLimits.value.instrumentId)
        assertEquals(1, bestLimits.value.updates.single().levelNumber)
        assertEquals(20L, currentClientType.value.naturalBuyCount)
        assertEquals(instrumentId, tradingStatus.value.instrumentId)

        listOf(search.receivedAt, details.receivedAt, snapshot.receivedAt,
            candles.receivedAt, activity.receivedAt, currentClientType.receivedAt,
            bestLimits.receivedAt, tradingStatus.receivedAt).forEach { assertEquals(receivedAt, it) }

        assertTrue(snapshot.value.observations.all { it.instrumentId == instrumentId })
        assertTrue(snapshot.value.observations.all { it.source == snapshot.value.source })
        assertTrue(snapshot.value.observations.all { it.receivedTime == receivedAt })
        assertEquals("TSETMC", candles.value.single().source)
        assertEquals(java.math.BigDecimal("50000000000"), candles.value.single().tradedValueRial)
    }
}
