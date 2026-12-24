package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure scoring rules for the Accuracy Flow Focus hunter. Historical OHLC prices
 * are adjusted backward using each session's previous-close ratio before indicators
 * and returns are calculated. Deliberately excludes exit-quality and individual-shareholder percentage
 * metrics: those are separate analytics and must never affect hunter ranking.
 */
enum class HunterHorizon(val resistanceLookback: Int, val minimumHistory: Int) {
    SHORT(10, 15), SWING(20, 25), POSITIONAL(60, 65)
}

enum class HunterMode { ALL, BELOW_PEAK_ZONE, ABOVE_PEAK }

enum class HunterRisk(val minimumTurnoverRial: Double, val stopLossPercent: Double) {
    LOW(500_000_000_000.0, 3.0),
    MEDIUM(200_000_000_000.0, 5.0),
    HIGH(50_000_000_000.0, 8.0)
}

data class HunterFlow(
    val individualBuyVolume: Long,
    val individualSellVolume: Long,
    val individualBuyCount: Int,
    val individualSellCount: Int,
    val individualBuyValueRial: BigDecimal = BigDecimal.ZERO,
    val individualSellValueRial: BigDecimal = BigDecimal.ZERO
) {
    init {
        require(individualBuyVolume >= 0 && individualSellVolume >= 0)
        require(individualBuyCount >= 0 && individualSellCount >= 0)
        require(individualBuyValueRial.signum() >= 0 && individualSellValueRial.signum() >= 0)
    }

    /**
     * The current TSETMC snapshot has receipt time but no source event time.
     * A zero-volume response is therefore not evidence of a valid observation.
     * Counts and volumes must also agree for each side; one-sided trading is
     * allowed, but a non-zero volume without participants is not.
     */
    fun isUsableObservation(): Boolean {
        val hasAnyVolume = individualBuyVolume > 0 || individualSellVolume > 0
        val buyConsistent = (individualBuyVolume > 0) == (individualBuyCount > 0)
        val sellConsistent = (individualSellVolume > 0) == (individualSellCount > 0)
        val buyValueConsistent = (individualBuyVolume > 0) == (individualBuyValueRial.signum() > 0)
        val sellValueConsistent = (individualSellVolume > 0) == (individualSellValueRial.signum() > 0)
        return hasAnyVolume && buyConsistent && sellConsistent &&
            buyValueConsistent && sellValueConsistent
    }
}

data class HunterScoreBreakdown(
    val flow: Double,
    val volume: Double,
    val relativeStrength: Double,
    val breakout: Double,
    val rsiMacd: Double,
    val ichimoku: Double,
    val turnover: Double,
    val fundamentalNeutral: Double = 50.0
) {
    fun weightedTotal(): Int = (
        flow * 0.25 +
            volume * 0.12 +
            relativeStrength * 0.12 +
            breakout * 0.12 +
            rsiMacd * 0.12 +
            ichimoku * 0.10 +
            turnover * 0.10 +
            fundamentalNeutral * 0.07
        ).roundToInt().coerceIn(0, 100)
}

data class HunterDataProvenance(
    val marketWatchReceivedAt: Instant,
    val marketWatchEventDate: Int?,
    val marketWatchEventTime: Int?,
    val candlesReceivedAt: Instant,
    val clientFlowReceivedAt: Instant,
    val clientFlowTradingDate: LocalDate
)

data class StockHunterCandidate(
    val instrumentId: InstrumentId,
    val symbol: String,
    val asOf: Instant,
    val lastPrice: Double,
    val turnoverRial: Double,
    val returnOneWeekPercent: Double?,
    val returnOneMonthPercent: Double?,
    val returnThreeMonthsPercent: Double?,
    val returnSixMonthsPercent: Double?,
    val peak50Sessions: Double,
    val gapToPeakPercent: Double,
    val buyerPower: Double?,
    val netIndividualMoneyRial: Double,
    val volumeRatio: Double,
    val rsi14: Double,
    val resistance: Double,
    val compressedBelowResistance: Boolean,
    val breakoutConfirmed: Boolean,
    val score: Int,
    val breakdown: HunterScoreBreakdown,
    val suggestedStopPrice: Double,
    val validSignal: Boolean,
    val provenance: HunterDataProvenance? = null
)

data class HunterInput(
    val instrumentId: InstrumentId,
    val symbol: String,
    val candles: List<MarketCandle>,
    val flow: HunterFlow,
    val turnoverRial: Double,
    /** Live market-watch price; when absent, use the latest completed candle's price. */
    val currentMarketPrice: Double? = null,
    val averageDailyTurnoverRial20: Double?,
    val marketAverageOneMonthReturnPercent: Double?,
    val horizon: HunterHorizon,
    val risk: HunterRisk,
    val mode: HunterMode = HunterMode.ALL
)

object StockHunterScoring {
    private const val EPSILON = 1e-9
    private const val MINIMUM_RETURN_HISTORY_SESSIONS = 121

    fun evaluate(input: HunterInput): StockHunterCandidate? {
        // Never score malformed numeric inputs. BigDecimal.toDouble() can
        // overflow to Infinity, while NaN can silently bypass ordinary comparisons.
        if (!input.turnoverRial.isFinite() || input.turnoverRial <= 0.0) return null
        if (input.currentMarketPrice?.let { !it.isFinite() || it <= 0.0 } == true) return null
        if (input.marketAverageOneMonthReturnPercent?.isFinite() == false) return null
        if (input.averageDailyTurnoverRial20?.isFinite() == false) return null

        // Never turn a missing/zero or internally inconsistent client-flow
        // response into a neutral score. The endpoint exposes receipt time only,
        // not an exchange event timestamp, so observation validity is essential.
        if (!input.flow.isUsableObservation()) return null

        // Accuracy's history adapter excludes zero-volume placeholder/halt rows.
        val candles = input.candles.filter { it.volume > 0 }.sortedBy { it.closeTime }
        if (input.symbol.isBlank() || candles.size < max(MINIMUM_RETURN_HISTORY_SESSIONS, input.horizon.minimumHistory)) return null
        if (candles.any { it.instrumentId != input.instrumentId || it.interval != CandleInterval.ONE_DAY }) return null
        if (candles.zipWithNext().any { (a, b) ->
                !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
            }) return null
        if (candles.any { candle ->
                val open = candle.open.toDouble()
                val high = candle.high.toDouble()
                val low = candle.low.toDouble()
                val close = candle.close.toDouble()
                val volume = candle.volume.toDouble()
                !open.isFinite() || !high.isFinite() || !low.isFinite() ||
                    !close.isFinite() || !volume.isFinite() ||
                    open <= 0.0 || high <= 0.0 || low <= 0.0 || close <= 0.0 ||
                    high < low || high < max(open, close) || low > min(open, close)
            }) return null

        val rawClose = candles.map { it.close.toDouble() }
        val rawHigh = candles.map { it.high.toDouble() }
        val rawLow = candles.map { it.low.toDouble() }
        // Match Accuracy.adjusted(): walk backward and apply each session's
        // previous-close ratio to all earlier OHLC prices.
        val close = MutableList(candles.size) { 0.0 }
        val high = MutableList(candles.size) { 0.0 }
        val low = MutableList(candles.size) { 0.0 }
        var adjustmentFactor = 1.0
        for (index in candles.indices.reversed()) {
            close[index] = rawClose[index] * adjustmentFactor
            high[index] = rawHigh[index] * adjustmentFactor
            low[index] = rawLow[index] * adjustmentFactor
            if (index > 0) {
                val previousClose = candles[index].previousClose?.toDouble()
                val priorRawClose = rawClose[index - 1]
                if (previousClose != null && previousClose > 0.0 && priorRawClose > 0.0) {
                    adjustmentFactor *= previousClose / priorRawClose
                }
            }
        }
        if (!adjustmentFactor.isFinite() ||
            close.any { !it.isFinite() || it <= 0.0 } ||
            high.any { !it.isFinite() || it <= 0.0 } ||
            low.any { !it.isFinite() || it <= 0.0 }
        ) return null

        val volume = candles.map { it.volume.toDouble() }
        if (volume.any { !it.isFinite() || it <= 0.0 }) return null
        val lastIndex = candles.lastIndex
        // Match Accuracy's current-price selection: pDrCotVal first, then pClosing.
        // The latest bar's adjustment factor is 1, so its reported trade price is
        // already on the current price basis.
        val rawLastTradePrice = candles[lastIndex].lastTradePrice?.toDouble()
        if (rawLastTradePrice != null && !rawLastTradePrice.isFinite()) return null
        val historicalLastTradePrice = rawLastTradePrice?.takeIf { it > 0.0 }
        if (historicalLastTradePrice != null) {
            val latestLow = candles[lastIndex].low.toDouble()
            val latestHigh = candles[lastIndex].high.toDouble()
            if (historicalLastTradePrice < latestLow || historicalLastTradePrice > latestHigh) return null
        }
        // A live market-watch quote belongs to the current session, not the last completed candle.
        val last = input.currentMarketPrice ?: historicalLastTradePrice ?: close[lastIndex]
        val resistanceEnd = lastIndex - 3
        val resistanceStart = max(0, resistanceEnd - input.horizon.resistanceLookback)
        if (resistanceEnd <= resistanceStart) return null
        val resistance = high.subList(resistanceStart, resistanceEnd).maxOrNull() ?: return null
        val peak50 = high.subList(lastIndex - 50, lastIndex).maxOrNull() ?: return null
        if (resistance <= 0.0 || peak50 <= 0.0) return null

        val gap = (1.0 - last / peak50) * 100.0
        val inZone = gap >= 0.0 && gap <= 7.0
        val abovePeak = gap < 0.0 && gap >= -3.0
        val nearResistance = last >= resistance * 0.93
        val rsi = rsi(close, 14)
        if (input.turnoverRial < input.risk.minimumTurnoverRial) return null
        if (input.risk == HunterRisk.LOW && rsi > 70.0) return null
        val selected = when (input.mode) {
            HunterMode.BELOW_PEAK_ZONE -> inZone
            HunterMode.ABOVE_PEAK -> abovePeak
            HunterMode.ALL -> nearResistance || inZone || reversal(last, close, high, rsi)
        }
        if (!selected) return null

        val buy = input.flow.individualBuyVolume.toDouble()
        val sell = input.flow.individualSellVolume.toDouble()
        val buyValue = input.flow.individualBuyValueRial.toDouble()
        val sellValue = input.flow.individualSellValueRial.toDouble()
        val totalValue = buyValue + sellValue
        val buyerPower = averagePerBuyer(buy, input.flow.individualBuyCount)
            ?.let { buyAverage -> averagePerBuyer(sell, input.flow.individualSellCount)?.let { sellAverage ->
                if (sellAverage > 0) buyAverage / sellAverage else null
            } }
        // Score real natural-person traded value; participant power remains volume per buyer.
        var flowScore = if (totalValue > 0.0)
            clamp(50.0 + (buyValue - sellValue) / totalValue * 50.0)
        else 50.0
        if (buyerPower != null) flowScore = clamp(flowScore + clamp((buyerPower - 1.0) * 12.0, -20.0, 20.0))

        val volumeAverage = average(volume.subList(lastIndex - 20, lastIndex))
        val volumeRatio = if (volumeAverage > 0) volume[lastIndex] / volumeAverage else 0.0
        val returns1w = returnPercent(close, 5, last)
        val returns1m = returnPercent(close, 20, last)
        val returns3m = returnPercent(close, 60, last)
        val returns6m = returnPercent(close, 120, last)
        // Accuracy's Flow Focus uses simple averages of the last 12 and 26 closes here.
        val ema12 = average(close.takeLast(12))
        val ema26 = average(close.takeLast(26))
        val macdScore = if (ema26 > 0) clamp(50.0 + (ema12 / ema26 - 1.0) * 900.0) else 50.0
        val momentumScore = clamp((rsi - 30.0) * 2.5) * 0.5 + macdScore * 0.5
        val tenkan = (high.takeLast(9).maxOrNull()!! + low.takeLast(9).minOrNull()!!) / 2.0
        val kijun = (high.takeLast(26).maxOrNull()!! + low.takeLast(26).minOrNull()!!) / 2.0
        val spanA = (tenkan + kijun) / 2.0
        val spanB = (high.takeLast(52).maxOrNull()!! + low.takeLast(52).minOrNull()!!) / 2.0
        val cloudTop = max(spanA, spanB)
        // Accuracy uses current traded value divided by the previous 20-session
        // average traded value. If that history is unavailable, use neutral 50.
        val historicalTurnoverAverage = input.averageDailyTurnoverRial20?.takeIf { it > 0.0 }
            ?: averagePreviousTurnoverRial20(candles)
        val turnoverRatio = historicalTurnoverAverage?.let { input.turnoverRial / it }
        val turnoverScore = turnoverRatio?.let { clamp(50.0 + (it - 1.0) * 25.0) } ?: 50.0
        val breakoutRatio = last / resistance
        val cloudRatio = if (cloudTop > 0.0) last / cloudTop else 1.0
        val breakout = last >= resistance * 1.02
        val compression = (lastIndex - 3 until lastIndex).all { high[it] <= resistance * 1.005 }
        val netMoney = buyValue - sellValue
        val suggestedStopPrice = last * (1.0 - input.risk.stopLossPercent / 100.0)

        // Finite source values do not guarantee finite derived values: division,
        // averaging, and subtraction can still overflow Double. Reject
        // such candidates rather than ranking or formatting fabricated infinities.
        val derivedMetrics = listOfNotNull(
            last, resistance, peak50, gap, rsi, volumeRatio,
            returns1w, returns1m, returns3m, returns6m,
            buyValue, sellValue, totalValue, buyerPower, flowScore, ema12, ema26, macdScore, momentumScore,
            tenkan, kijun, spanA, spanB, cloudTop, turnoverRatio,
            breakoutRatio, cloudRatio, netMoney, suggestedStopPrice
        )
        if (derivedMetrics.any { !it.isFinite() }) return null

        // Validate raw score expressions before clamping. coerceIn() can turn
        // positive/negative infinity into an apparently valid 100/0 score.
        val relativeStrengthRaw = input.marketAverageOneMonthReturnPercent?.let { benchmark ->
            50.0 + ((returns1m ?: 0.0) - benchmark) * 5.0
        } ?: 50.0
        val volumeRaw = 50.0 + ln(max(volumeRatio, 0.05)) * 28.0
        val breakoutRaw = 50.0 + (breakoutRatio - 1.0) * 500.0
        val ichimokuRaw = if (cloudTop > 0) 50.0 + (cloudRatio - 1.0) * 350.0 else 50.0
        val rawScores = listOf(
            flowScore, volumeRaw, relativeStrengthRaw, breakoutRaw,
            momentumScore, ichimokuRaw, turnoverScore
        )
        if (rawScores.any { !it.isFinite() }) return null

        val breakdown = HunterScoreBreakdown(
            flow = flowScore,
            volume = clamp(volumeRaw),
            // Without a verified market-index series, keep relative strength neutral.
            relativeStrength = clamp(relativeStrengthRaw),
            breakout = clamp(breakoutRaw),
            rsiMacd = momentumScore,
            ichimoku = clamp(ichimokuRaw),
            turnover = turnoverScore
        )
        val score = breakdown.weightedTotal()
        val validSignal = breakout && compression && volumeRatio >= 1.5 &&
            netMoney > 0.0 && (buyerPower ?: 0.0) > 1.0

        return StockHunterCandidate(
            instrumentId = input.instrumentId,
            symbol = input.symbol,
            asOf = candles.last().closeTime,
            lastPrice = last,
            turnoverRial = input.turnoverRial,
            returnOneWeekPercent = returns1w,
            returnOneMonthPercent = returns1m,
            returnThreeMonthsPercent = returns3m,
            returnSixMonthsPercent = returns6m,
            peak50Sessions = peak50,
            gapToPeakPercent = gap,
            buyerPower = buyerPower,
            netIndividualMoneyRial = netMoney,
            volumeRatio = volumeRatio,
            rsi14 = rsi,
            resistance = resistance,
            compressedBelowResistance = compression,
            breakoutConfirmed = breakout,
            score = score,
            breakdown = breakdown,
            suggestedStopPrice = suggestedStopPrice,
            validSignal = validSignal
        )
    }

    private fun reversal(currentPrice: Double, close: List<Double>, high: List<Double>, currentRsi: Double): Boolean {
        val peak = high.takeLast(60).maxOrNull() ?: return false
        val pastRsi = (0..9).mapNotNull { offset ->
            if (close.size - offset >= 15) rsi(close.dropLast(offset), 14) else null
        }.minOrNull() ?: return false
        return currentPrice <= peak * 0.9 && pastRsi < 40.0 &&
            currentRsi > pastRsi && close.last() > average(close.takeLast(5))
    }

    private fun averagePerBuyer(volume: Double, count: Int): Double? =
        if (count > 0 && volume > 0) volume / count else null

    private fun returnPercent(values: List<Double>, periods: Int, currentPrice: Double): Double? {
        if (values.size <= periods || values[values.lastIndex - periods] <= 0) return null
        return (currentPrice / values[values.lastIndex - periods] - 1.0) * 100.0
    }

    private fun average(values: List<Double>): Double =
        if (values.isEmpty()) 0.0 else values.average()

    /** Uses exactly the previous 20 completed daily candles; partial baselines stay unavailable. */
    private fun averagePreviousTurnoverRial20(candles: List<MarketCandle>): Double? {
        if (candles.size < 20) return null
        val previousTwenty = candles.takeLast(20)
        val values = previousTwenty.map { it.tradedValueRial ?: return null }
        if (values.any { it.signum() <= 0 }) return null
        val total = values.fold(BigDecimal.ZERO) { sum, value -> sum.add(value) }
        val average = total.divide(BigDecimal.valueOf(20L), java.math.MathContext.DECIMAL128).toDouble()
        return average.takeIf { it.isFinite() && it > 0.0 }
    }

    private fun rsi(values: List<Double>, period: Int): Double {
        var gains = 0.0
        var losses = 0.0
        for (index in 1 until values.size) {
            val delta = values[index] - values[index - 1]
            val divisor = min(index, period).toDouble()
            gains += (max(delta, 0.0) - gains) / divisor
            losses += (max(-delta, 0.0) - losses) / divisor
        }
        return if (gains + losses <= EPSILON) 50.0 else 100.0 * gains / (gains + losses)
    }

    private fun clamp(value: Double, lower: Double = 0.0, upper: Double = 100.0): Double =
        value.coerceIn(lower, upper)
}
