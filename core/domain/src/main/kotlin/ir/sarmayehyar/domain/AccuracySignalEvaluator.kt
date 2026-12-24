package ir.sarmayehyar.domain

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

/** Accuracy-compatible, deterministic signal evaluation over explicitly supplied daily OHLC data. */
enum class SignalPriceUnit { IRR, IRT }
enum class SignalStrategy { HUNT, APER, FUNDAMENTAL, OTHER }
enum class SignalSource { SCANNER, MANUAL, APP }
enum class SignalOutcome { WIN, LOSS, AMBIGUOUS, PENDING, EXPIRED }

data class AccuracySignal(
    val id: String,
    val createdAt: OffsetDateTime,
    val symbol: String,
    val strategy: SignalStrategy,
    val source: SignalSource,
    val entryPrice: Double,
    val priceUnit: SignalPriceUnit,
    val takeProfit: Double? = null,
    val stopLoss: Double? = null,
    val maxHoldingSessions: Int? = 10,
) {
    init {
        require(id.isNotBlank()) { "Signal id must not be blank" }
        require(symbol.isNotBlank()) { "Symbol must not be blank" }
        require(entryPrice.isFinite() && entryPrice > 0.0) { "Entry price must be positive" }
        require(takeProfit == null || (takeProfit.isFinite() && takeProfit > 0.0))
        require(stopLoss == null || (stopLoss.isFinite() && stopLoss > 0.0))
        require(maxHoldingSessions == null || maxHoldingSessions > 0)
    }
}

data class DailyOhlc(
    val symbol: String,
    val date: LocalDate,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val priceUnit: SignalPriceUnit,
) {
    init {
        require(symbol.isNotBlank())
        require(listOf(open, high, low, close).all(Double::isFinite))
        require(low > 0.0 && high >= low)
        require(open in low..high && close in low..high) { "OHLC values must fit within low/high range" }
    }
}

data class SignalEvaluation(
    val signalId: String,
    val outcome: SignalOutcome,
    val sessionsChecked: Int,
    val resolvedDate: LocalDate? = null,
    val lastDate: LocalDate? = null,
    val lastClose: Double? = null,
    val returnPct: Double? = null,
)

data class AccuracyGroupSummary(
    val signals: Int,
    val wins: Int,
    val losses: Int,
    val winRatePct: Double?,
    val averageReturnPct: Double?,
    val pending: Int,
    val ambiguous: Int,
    val expired: Int,
)

/**
 * The evaluator deliberately does not infer intraday ordering from daily candles.
 * If TP and SL occur in one candle, the result is AMBIGUOUS.
 */
object AccuracySignalEvaluator {
    fun evaluate(signal: AccuracySignal, observations: List<DailyOhlc>): SignalEvaluation {
        val symbol = signal.symbol.trim().uppercase(Locale.ROOT)
        val history = observations
            .asSequence()
            .filter { it.symbol.trim().uppercase(Locale.ROOT) == symbol }
            .filter { it.date >= signal.createdAt.toLocalDate() }
            .filter { it.priceUnit == signal.priceUnit }
            .sortedBy { it.date }
            .toList()

        require(history.map { it.date }.distinct().size == history.size) {
            "Duplicate daily price date for $symbol"
        }

        if (history.isEmpty()) return SignalEvaluation(signal.id, SignalOutcome.PENDING, 0)

        for (candle in history) {
            val hitTakeProfit = signal.takeProfit != null && candle.high >= signal.takeProfit
            val hitStopLoss = signal.stopLoss != null && candle.low <= signal.stopLoss
            if (hitTakeProfit && hitStopLoss) {
                return result(signal, SignalOutcome.AMBIGUOUS, history.size, candle.date, candle.close)
            }
            if (hitTakeProfit) {
                return result(signal, SignalOutcome.WIN, history.size, candle.date, signal.takeProfit!!)
            }
            if (hitStopLoss) {
                return result(signal, SignalOutcome.LOSS, history.size, candle.date, signal.stopLoss!!)
            }
        }

        val last = history.last()
        val outcome = if (signal.maxHoldingSessions != null && history.size >= signal.maxHoldingSessions) {
            SignalOutcome.EXPIRED
        } else {
            SignalOutcome.PENDING
        }
        return SignalEvaluation(
            signalId = signal.id,
            outcome = outcome,
            sessionsChecked = history.size,
            lastDate = last.date,
            lastClose = last.close,
            returnPct = percentReturn(signal.entryPrice, last.close),
        )
    }

    fun evaluateAll(
        signals: List<AccuracySignal>,
        observations: List<DailyOhlc>,
    ): List<SignalEvaluation> {
        require(signals.map { it.id }.distinct().size == signals.size) {
            "Duplicate signal id found; ledger must remain unambiguous"
        }
        return signals.map { evaluate(it, observations) }
    }

    fun summarize(results: List<SignalEvaluation>): AccuracyGroupSummary {
        val wins = results.count { it.outcome == SignalOutcome.WIN }
        val losses = results.count { it.outcome == SignalOutcome.LOSS }
        val decided = wins + losses
        val returns = results.mapNotNull { it.returnPct }
        return AccuracyGroupSummary(
            signals = results.size,
            wins = wins,
            losses = losses,
            winRatePct = if (decided == 0) null else round(wins * 100.0 / decided, 2),
            averageReturnPct = if (returns.isEmpty()) null else round(returns.average(), 4),
            pending = results.count { it.outcome == SignalOutcome.PENDING },
            ambiguous = results.count { it.outcome == SignalOutcome.AMBIGUOUS },
            expired = results.count { it.outcome == SignalOutcome.EXPIRED },
        )
    }

    private fun result(
        signal: AccuracySignal,
        outcome: SignalOutcome,
        sessions: Int,
        date: LocalDate,
        valuationPrice: Double,
    ) = SignalEvaluation(
        signalId = signal.id,
        outcome = outcome,
        sessionsChecked = sessions,
        resolvedDate = date,
        lastClose = valuationPrice,
        returnPct = percentReturn(signal.entryPrice, valuationPrice),
    )

    private fun percentReturn(entry: Double, value: Double) = round((value / entry - 1.0) * 100.0, 4)

    private fun round(value: Double, places: Int): Double {
        val scale = Math.pow(10.0, places.toDouble())
        return kotlin.math.round(value * scale) / scale
    }
}
