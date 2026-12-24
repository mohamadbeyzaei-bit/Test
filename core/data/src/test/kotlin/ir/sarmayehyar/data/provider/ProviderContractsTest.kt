package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketObservation
import ir.sarmayehyar.domain.MarketSnapshot
import ir.sarmayehyar.domain.DataQuality
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class ProviderContractsTest {
    private val instrument = InstrumentId("IRO1TEST0001")
    private val now = Instant.parse("2026-12-22T10:00:00Z")

    @Test
    fun `client activity exposes net volumes and natural buyer power`() {
        val activity = ClientTypeDailyActivity(
            tradingDate = java.time.LocalDate.parse("2026-12-22"),
            naturalBuyVolume = BigDecimal("1200"), legalBuyVolume = BigDecimal("100"),
            naturalSellVolume = BigDecimal("400"), legalSellVolume = BigDecimal("300"),
            naturalBuyValue = BigDecimal("120000"), legalBuyValue = BigDecimal("10000"),
            naturalSellValue = BigDecimal("40000"), legalSellValue = BigDecimal("30000"),
            naturalBuyCount = 12, legalBuyCount = 1, naturalSellCount = 8, legalSellCount = 3
        )
        assertEquals(BigDecimal("800"), activity.naturalNetVolume)
        assertEquals(BigDecimal("-200"), activity.legalNetVolume)
        assertEquals(BigDecimal("80000"), activity.naturalNetValue)
        assertEquals(BigDecimal("-20000"), activity.legalNetValue)
        assertEquals(BigDecimal("2"), activity.naturalBuyerPower)
    }

    @Test
    fun `natural buyer power is unavailable without valid participants on both sides`() {
        val activity = ClientTypeDailyActivity(
            tradingDate = java.time.LocalDate.parse("2026-12-22"),
            naturalBuyVolume = BigDecimal("100"), legalBuyVolume = BigDecimal.ZERO,
            naturalSellVolume = BigDecimal.ZERO, legalSellVolume = BigDecimal.ZERO,
            naturalBuyValue = BigDecimal("1000"), legalBuyValue = BigDecimal.ZERO,
            naturalSellValue = BigDecimal.ZERO, legalSellValue = BigDecimal.ZERO,
            naturalBuyCount = 1, legalBuyCount = 0, naturalSellCount = 0, legalSellCount = 0
        )
        assertEquals(null, activity.naturalBuyerPower)
    }

    @Test
    fun `provider success carries value and receive timestamp`() {
        val snapshot = MarketSnapshot(
            instrumentId = instrument,
            snapshotTime = now.minusSeconds(1),
            receivedTime = now,
            source = "fixture",
            observations = listOf(
                MarketObservation(
                    instrumentId = instrument,
                    metric = "last_price",
                    value = BigDecimal.ZERO,
                    unit = "IRR",
                    eventTime = now.minusSeconds(1),
                    receivedTime = now,
                    source = "fixture",
                    quality = DataQuality.VALID
                )
            )
        )
        val result: ProviderResult<MarketSnapshot> = ProviderResult.Success(snapshot, now)
        val success = assertIs<ProviderResult.Success<MarketSnapshot>>(result)
        assertEquals(now, success.receivedAt)
        assertEquals(BigDecimal.ZERO, success.value.observation("last_price")?.value)
    }

    @Test
    fun `provider failure is explicit and never masquerades as a zero value`() {
        val result: ProviderResult<String> = ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.TIMEOUT,
                message = "Provider timed out",
                occurredAt = now,
                retryable = true
            )
        )
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.TIMEOUT, failure.error.kind)
        assertEquals(true, failure.error.retryable)
    }

    @Test
    fun `rejects blank provider failure message`() {
        assertFailsWith<IllegalArgumentException> {
            ProviderFailure(ProviderFailureKind.UNKNOWN, " ", now, false)
        }
    }

    @Test
    fun `rejects empty candle query interval`() {
        assertFailsWith<IllegalArgumentException> {
            CandleQuery(instrument, CandleInterval.ONE_DAY, now, now)
        }
    }

    @Test
    fun `rejects reversed candle query interval`() {
        assertFailsWith<IllegalArgumentException> {
            CandleQuery(instrument, CandleInterval.ONE_DAY, now, now.minusSeconds(1))
        }
    }

    @Test
    fun `accepts a bounded candle query`() {
        val query = CandleQuery(
            instrument,
            CandleInterval.FIVE_MINUTES,
            now.minusSeconds(600),
            now
        )
        assertEquals(CandleInterval.FIVE_MINUTES, query.interval)
    }
    @Test
    fun `market watch quote rejects impossible calendar dates`() {
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventDate = 20260230) }
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventDate = 20261301) }
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventDate = 20260015) }
    }

    @Test
    fun `market watch quote rejects impossible clock times`() {
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventTime = 126060) }
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventTime = 240000) }
        assertFailsWith<IllegalArgumentException> { marketWatchQuote(eventTime = 123060) }
    }

    @Test
    fun `market watch quote accepts valid compact time and leap day`() {
        val quote = marketWatchQuote(eventDate = 20240229, eventTime = 93000)
        assertEquals(20240229, quote.eventDate)
        assertEquals(93000, quote.eventTime)
    }

    private fun marketWatchQuote(eventDate: Int? = null, eventTime: Int? = null) =
        MarketWatchQuote(
            instrumentId = instrument,
            symbol = "TEST",
            fullName = "Test instrument",
            marketFlow = null,
            lastTradePrice = null,
            closingPrice = null,
            previousClose = null,
            firstPrice = null,
            minimumPrice = null,
            maximumPrice = null,
            tradedVolume = null,
            tradedValueRial = null,
            tradeCount = null,
            baseVolume = null,
            eventDate = eventDate,
            eventTime = eventTime,
            receivedAt = now
        )

}
