package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.MarketCandle
import ir.sarmayehyar.domain.MarketSnapshot
import ir.sarmayehyar.domain.CandleInterval
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.DateTimeException

enum class ProviderFailureKind { NETWORK, TIMEOUT, RATE_LIMITED, UNAUTHORIZED, NOT_FOUND, INVALID_PAYLOAD, PROVIDER_UNAVAILABLE, UNKNOWN }

data class ProviderFailure(val kind: ProviderFailureKind, val message: String, val occurredAt: Instant, val retryable: Boolean) {
    init { require(message.isNotBlank()) { "Provider failure message must not be blank" } }
}

sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T, val receivedAt: Instant) : ProviderResult<T>
    data class Failure(val error: ProviderFailure) : ProviderResult<Nothing>
}

fun interface MarketSnapshotProvider { fun fetchSnapshot(instrumentId: InstrumentId): ProviderResult<MarketSnapshot> }

/** Provider-neutral trading-state assessment, separate from price snapshots. */
fun interface InstrumentTradingStatusProvider {
    fun fetchTradingAssessment(instrumentId: InstrumentId): ProviderResult<InstrumentTradingAssessment>
}

data class CandleQuery(val instrumentId: InstrumentId, val interval: CandleInterval, val from: Instant, val until: Instant) {
    init { require(until.isAfter(from)) { "Candle query until must be after from" } }
}

fun interface CandleHistoryProvider { fun fetchCandles(query: CandleQuery): ProviderResult<List<MarketCandle>> }

/** Normalized daily natural/legal client activity; raw provider payloads stay outside this contract. */
data class ClientTypeDailyActivity(
    val tradingDate: LocalDate,
    val naturalBuyVolume: BigDecimal, val legalBuyVolume: BigDecimal,
    val naturalSellVolume: BigDecimal, val legalSellVolume: BigDecimal,
    val naturalBuyValue: BigDecimal, val legalBuyValue: BigDecimal,
    val naturalSellValue: BigDecimal, val legalSellValue: BigDecimal,
    val naturalBuyCount: Long, val legalBuyCount: Long,
    val naturalSellCount: Long, val legalSellCount: Long
) {
    init {
        require(listOf(naturalBuyVolume, legalBuyVolume, naturalSellVolume, legalSellVolume,
            naturalBuyValue, legalBuyValue, naturalSellValue, legalSellValue).all { it.signum() >= 0 })
        require(listOf(naturalBuyCount, legalBuyCount, naturalSellCount, legalSellCount).all { it >= 0 })
    }
    val naturalNetValue: BigDecimal get() = naturalBuyValue.subtract(naturalSellValue)
    val legalNetValue: BigDecimal get() = legalBuyValue.subtract(legalSellValue)
    val naturalNetVolume: BigDecimal get() = naturalBuyVolume.subtract(naturalSellVolume)
    val legalNetVolume: BigDecimal get() = legalBuyVolume.subtract(legalSellVolume)

    /** Average shares per natural-person buyer divided by average shares per seller. */
    val naturalBuyerPower: BigDecimal?
        get() {
            val averageBuy = averagePerParticipant(naturalBuyVolume, naturalBuyCount) ?: return null
            val averageSell = averagePerParticipant(naturalSellVolume, naturalSellCount) ?: return null
            if (averageSell.signum() <= 0) return null
            return averageBuy.divide(averageSell, java.math.MathContext.DECIMAL64)
        }

    private fun averagePerParticipant(volume: BigDecimal, count: Long): BigDecimal? =
        if (count > 0 && volume.signum() > 0)
            volume.divide(BigDecimal.valueOf(count), java.math.MathContext.DECIMAL64)
        else null
}

data class ClientTypeHistoryQuery(val instrumentId: InstrumentId, val fromDate: LocalDate, val throughDate: LocalDate) {
    init { require(!throughDate.isBefore(fromDate)) { "Client history end date must not precede start date" } }
}

fun interface ClientTypeHistoryProvider {
    fun fetchClientTypeHistory(query: ClientTypeHistoryQuery): ProviderResult<List<ClientTypeDailyActivity>>
}

data class InstrumentSearchResult(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?
) {
    init {
        require(symbol.isNotBlank()) { "Instrument symbol must not be blank" }
        require(fullName.isNotBlank()) { "Instrument full name must not be blank" }
    }
}

data class InstrumentSearchQuery(val text: String) {
    init { require(text.isNotBlank()) { "Instrument search query must not be blank" } }
}


/** One row from TSETMC's bulk market-watch snapshot. All money values are Rial. */
data class MarketWatchQuote(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val marketFlow: Int?,
    val lastTradePrice: BigDecimal?,
    val closingPrice: BigDecimal?,
    val previousClose: BigDecimal?,
    val firstPrice: BigDecimal?,
    val minimumPrice: BigDecimal?,
    val maximumPrice: BigDecimal?,
    val tradedVolume: BigDecimal?,
    val tradedValueRial: BigDecimal?,
    val tradeCount: Long?,
    val baseVolume: Long?,
    val eventDate: Int?,
    val eventTime: Int?,
    val receivedAt: Instant
) {
    init {
        require(symbol.isNotBlank() && fullName.isNotBlank())
        require(listOf(lastTradePrice, closingPrice, previousClose, firstPrice,
            minimumPrice, maximumPrice, tradedVolume, tradedValueRial)
            .filterNotNull().all { it.signum() >= 0 })
        require(tradeCount == null || tradeCount >= 0)
        require(baseVolume == null || baseVolume >= 0)
        require(minimumPrice == null || maximumPrice == null || minimumPrice <= maximumPrice) {
            "Market-watch minimum price exceeds maximum price"
        }
        require(eventDate == null || isValidEventDate(eventDate)) {
            "Market-watch event date must be a valid YYYYMMDD date"
        }
        require(eventTime == null || isValidEventTime(eventTime)) {
            "Market-watch event time must be a valid HHmmss time"
        }
    }
}

private fun isValidEventDate(value: Int): Boolean {
    if (value !in 19000101..29991231) return false
    return try {
        val year = value / 10000
        val month = (value / 100) % 100
        val day = value % 100
        LocalDate.of(year, month, day)
        true
    } catch (_: DateTimeException) {
        false
    }
}

private fun isValidEventTime(value: Int): Boolean {
    if (value !in 0..235959) return false
    val normalized = value.toString().padStart(6, '0')
    val hour = normalized.substring(0, 2).toInt()
    val minute = normalized.substring(2, 4).toInt()
    val second = normalized.substring(4, 6).toInt()
    return hour in 0..23 && minute in 0..59 && second in 0..59
}

data class MarketWatchQuery(
    val market: Int = 0,
    val hEven: Int = 0,
    val refId: Int = 0,
    val withBestLimits: Boolean = false,
    val showTraded: Boolean = false
) {
    init {
        require(market >= 0 && hEven >= 0 && refId >= 0)
    }
}

fun interface MarketWatchProvider {
    fun fetchMarketWatch(query: MarketWatchQuery): ProviderResult<List<MarketWatchQuote>>
}

fun interface InstrumentSearchProvider {
    fun search(query: InstrumentSearchQuery): ProviderResult<List<InstrumentSearchResult>>
}

data class InstrumentDetails(
    val instrumentId: InstrumentId,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?,
    val marketFlow: Int?,
    val totalShares: BigDecimal?,
    val baseVolume: Long?,
    val eps: BigDecimal?,
    val sectorPe: BigDecimal?,
    val priceToSales: BigDecimal?,
    val sectorName: String?,
    val minimumPriceLimit: BigDecimal?,
    val maximumPriceLimit: BigDecimal?,
    val dataDate: Int?
) {
    init {
        require(symbol.isNotBlank()) { "Instrument symbol must not be blank" }
        require(fullName.isNotBlank()) { "Instrument full name must not be blank" }
        require(marketFlow == null || marketFlow >= 0) { "Market flow must not be negative" }
        require(totalShares == null || totalShares.signum() >= 0) { "Total shares must not be negative" }
        require(baseVolume == null || baseVolume >= 0) { "Base volume must not be negative" }
        require(minimumPriceLimit == null || minimumPriceLimit.signum() >= 0)
        require(maximumPriceLimit == null || maximumPriceLimit.signum() >= 0)
        require(minimumPriceLimit == null || maximumPriceLimit == null ||
            minimumPriceLimit <= maximumPriceLimit) { "Minimum price limit exceeds maximum" }
    }
}

fun interface InstrumentDetailsProvider {
    fun fetchDetails(instrumentId: InstrumentId): ProviderResult<InstrumentDetails>
}
