package ir.sarmayehyar.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

data class MacdSnapshot(val line: Double, val signal: Double, val histogram: Double)
data class BollingerBands(val middle: Double, val upper: Double, val lower: Double)

/** Pure deterministic indicators. Inputs are ordered oldest to newest. */
object TechnicalIndicators {
    fun ema(values: List<Double>, period: Int): Double? {
        if (period <= 0 || values.size < period || !validPrices(values)) return null
        return emaSeries(values, period).lastOrNull()
    }

    /** Wilder RSI. A flat window returns 50; one-sided movement returns 0 or 100. */
    fun rsi(closes: List<Double>, period: Int = 14): Double? {
        if (period <= 0 || closes.size < period + 1 || !validPrices(closes)) return null
        var averageGain = 0.0
        var averageLoss = 0.0
        for (index in 1..period) {
            val change = closes[index] - closes[index - 1]
            averageGain += max(change, 0.0)
            averageLoss += max(-change, 0.0)
        }
        averageGain /= period
        averageLoss /= period
        for (index in period + 1 until closes.size) {
            val change = closes[index] - closes[index - 1]
            averageGain = (averageGain * (period - 1) + max(change, 0.0)) / period
            averageLoss = (averageLoss * (period - 1) + max(-change, 0.0)) / period
            if (!averageGain.isFinite() || !averageLoss.isFinite()) return null
        }
        if (averageGain <= 0.0 && averageLoss <= 0.0) return 50.0
        if (averageLoss <= 0.0) return 100.0
        if (averageGain <= 0.0) return 0.0
        val relativeStrength = averageGain / averageLoss
        val result = 100.0 - 100.0 / (1.0 + relativeStrength)
        return result.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
    }

    /** On-balance volume, anchored at zero for the supplied history. */
    fun onBalanceVolume(closes: List<Double>, volumes: List<Double>): Double? {
        if (closes.size < 2 || closes.size != volumes.size) return null
        if (!validPrices(closes) || volumes.any { !it.isFinite() || it < 0.0 }) return null
        var result = 0.0
        for (index in 1 until closes.size) {
            result += when {
                closes[index] > closes[index - 1] -> volumes[index]
                closes[index] < closes[index - 1] -> -volumes[index]
                else -> 0.0
            }
            if (!result.isFinite()) return null
        }
        return result
    }

    /** Volume-weighted typical price over the most recent candle window. */
    fun vwap(candles: List<MarketCandle>, period: Int = 20): Double? {
        if (period <= 0 || candles.size < period) return null
        val window = candles.takeLast(period)
        val instrument = window.first().instrumentId
        val interval = window.first().interval
        if (window.any { it.instrumentId != instrument || it.interval != interval }) return null
        if (window.zipWithNext().any { (a, b) ->
                !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
            }) return null
        var weightedPrice = 0.0
        var totalVolume = 0.0
        for (candle in window) {
            val high = candle.high.toDouble()
            val low = candle.low.toDouble()
            val close = candle.close.toDouble()
            val volume = candle.volume.toDouble()
            if (listOf(high, low, close, volume).any { !it.isFinite() } ||
                high <= 0.0 || low <= 0.0 || close <= 0.0 || volume < 0.0 ||
                high < low || close !in low..high) return null
            val typicalPrice = (high + low + close) / 3.0
            weightedPrice += typicalPrice * volume
            totalVolume += volume
            if (!weightedPrice.isFinite() || !totalVolume.isFinite()) return null
        }
        if (totalVolume <= 0.0) return null
        val result = weightedPrice / totalVolume
        return result.takeIf { it.isFinite() && it > 0.0 }
    }

    fun macd(closes: List<Double>, fastPeriod: Int = 12, slowPeriod: Int = 26, signalPeriod: Int = 9): MacdSnapshot? {
        if (fastPeriod <= 0 || slowPeriod <= fastPeriod || signalPeriod <= 0) return null
        if (closes.size < slowPeriod + signalPeriod - 1 || !validPrices(closes)) return null
        val fast = emaSeries(closes, fastPeriod)
        val slow = emaSeries(closes, slowPeriod)
        val line = closes.indices.mapNotNull { i ->
            val f = fast.getOrNull(i)
            val s = slow.getOrNull(i)
            if (f == null || s == null) null else f - s
        }
        if (line.size < signalPeriod) return null
        val signal = emaSeries(line, signalPeriod).lastOrNull() ?: return null
        val macdLine = line.last()
        val histogram = macdLine - signal
        if (!macdLine.isFinite() || !signal.isFinite() || !histogram.isFinite()) return null
        return MacdSnapshot(macdLine, signal, histogram)
    }

    fun bollingerBands(closes: List<Double>, period: Int = 20, standardDeviations: Double = 2.0): BollingerBands? {
        if (period <= 0 || closes.size < period || !validPrices(closes)) return null
        if (!standardDeviations.isFinite() || standardDeviations < 0.0) return null
        val window = closes.takeLast(period)
        val middle = window.average()
        val variance = window.sumOf { (it - middle) * (it - middle) } / period
        val offset = standardDeviations * sqrt(variance)
        val upper = middle + offset
        val lower = middle - offset
        if (!middle.isFinite() || !upper.isFinite() || !lower.isFinite()) return null
        return BollingerBands(middle, upper, lower)
    }

    /** Wilder ATR; requires period + 1 candles for the first true range. */
    fun averageTrueRange(candles: List<MarketCandle>, period: Int = 14): Double? {
        if (period <= 0 || candles.size < period + 1) return null
        val first = candles.first()
        if (candles.any { it.instrumentId != first.instrumentId || it.interval != first.interval }) return null
        if (candles.zipWithNext().any { (a, b) ->
                !b.closeTime.isAfter(a.closeTime) || b.openTime.isBefore(a.closeTime)
            }) return null
        val ranges = ArrayList<Double>(candles.size - 1)
        for (i in 1 until candles.size) {
            val current = candles[i]
            val previousClose = candles[i - 1].close.toDouble()
            val open = current.open.toDouble()
            val high = current.high.toDouble()
            val low = current.low.toDouble()
            val close = current.close.toDouble()
            if (listOf(previousClose, open, high, low, close).any { !it.isFinite() || it <= 0.0 }) return null
            if (high < low || high < max(open, close) || low > minOf(open, close)) return null
            val tr = max(high - low, max(abs(high - previousClose), abs(low - previousClose)))
            if (!tr.isFinite() || tr < 0.0) return null
            ranges += tr
        }
        var atr = ranges.take(period).average()
        if (!atr.isFinite()) return null
        for (i in period until ranges.size) {
            atr = (atr * (period - 1) + ranges[i]) / period
            if (!atr.isFinite()) return null
        }
        return atr
    }

    private fun emaSeries(values: List<Double>, period: Int): List<Double?> {
        if (period <= 0 || values.size < period) return emptyList()
        val result = MutableList<Double?>(values.size) { null }
        var previous = values.take(period).average()
        result[period - 1] = previous
        val alpha = 2.0 / (period + 1.0)
        for (i in period until values.size) {
            previous += (values[i] - previous) * alpha
            if (!previous.isFinite()) return emptyList()
            result[i] = previous
        }
        return result
    }

    private fun validPrices(values: List<Double>) = values.all { it.isFinite() && it > 0.0 }
}
