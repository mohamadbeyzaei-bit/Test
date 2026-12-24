package ir.sarmayehyar.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min

enum class AperLookback(val sessions: Int) {
    ONE_YEAR(250),
    TWO_YEARS(500),
    FULL_HISTORY(0)
}

data class AperPeakMatch(
    val instrumentId: InstrumentId,
    val price: Double,
    val peakPrice: Double,
    val peakDate: LocalDate,
    val gapPercent: Double
)

/**
 * Accuracy-compatible peak scan. A peak is the highest adjusted high in a
 * centered 21-session window (10 sessions on either side). The current price
 * must be at or below that peak and no more than 7% below it.
 */
object AperPeakScanner {
    private const val MINIMUM_HISTORY = 25
    private const val PEAK_SIDE_SESSIONS = 10
    private const val MAXIMUM_GAP_PERCENT = 7.0
    private val marketZone = ZoneId.of("Asia/Tehran")

    fun evaluate(
        candles: List<MarketCandle>,
        currentPrice: Double? = null,
        lookback: AperLookback = AperLookback.TWO_YEARS
    ): AperPeakMatch? {
        val history = candles.asSequence()
            .filter { it.volume > 0L }
            .sortedBy { it.closeTime }
            .toList()
        if (history.size < MINIMUM_HISTORY) return null

        val instrumentId = history.first().instrumentId
        if (history.any { it.instrumentId != instrumentId || it.interval != CandleInterval.ONE_DAY }) return null
        if (history.zipWithNext().any { (a, b) ->
                !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
            }) return null

        val selected = if (lookback.sessions > 0) history.takeLast(lookback.sessions) else history
        if (selected.size < MINIMUM_HISTORY) return null

        val rawClose = selected.map { it.close.toDouble() }
        val adjustedHigh = MutableList(selected.size) { 0.0 }
        var factor = 1.0
        for (index in selected.indices.reversed()) {
            val candle = selected[index]
            val open = candle.open.toDouble()
            val high = candle.high.toDouble()
            val low = candle.low.toDouble()
            val close = rawClose[index]
            val previousClose = candle.previousClose?.toDouble()
            if (listOf(open, high, low, close).any { !it.isFinite() || it <= 0.0 } ||
                high < low || high < max(open, close) || low > min(open, close)
            ) return null
            adjustedHigh[index] = high * factor
            if (index > 0 && previousClose != null && previousClose > 0.0 && rawClose[index - 1] > 0.0) {
                factor *= previousClose / rawClose[index - 1]
            }
            if (!factor.isFinite() || factor <= 0.0 || !adjustedHigh[index].isFinite()) return null
        }

        val lastClose = rawClose.last() * (adjustedHigh.last() / selected.last().high.toDouble())
        val price = currentPrice?.takeIf { it.isFinite() && it > 0.0 } ?: lastClose
        if (!price.isFinite() || price <= 0.0) return null

        val peaks = (PEAK_SIDE_SESSIONS until selected.size - PEAK_SIDE_SESSIONS)
            .asSequence()
            .filter { index ->
                val candidate = adjustedHigh[index]
                candidate > 0.0 && (index - PEAK_SIDE_SESSIONS..index + PEAK_SIDE_SESSIONS)
                    .all { adjustedHigh[it] <= candidate }
            }
            .map { index -> index to adjustedHigh[index] }
            .filter { (_, peak) ->
                peak >= price && price >= peak * (1.0 - MAXIMUM_GAP_PERCENT / 100.0)
            }
            // Accuracy selects the lowest qualifying peak when several qualify.
            .sortedBy { it.second }
            .firstOrNull()
            ?: return null

        val (peakIndex, peakPrice) = peaks
        val gap = (1.0 - price / peakPrice) * 100.0
        if (!gap.isFinite() || gap !in 0.0..MAXIMUM_GAP_PERCENT) return null
        return AperPeakMatch(
            instrumentId = instrumentId,
            price = price,
            peakPrice = peakPrice,
            peakDate = selected[peakIndex].openTime.atZone(marketZone).toLocalDate(),
            gapPercent = gap
        )
    }
}
