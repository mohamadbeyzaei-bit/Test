package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

enum class BacktestSignal { BUY, SELL, HOLD }

/**
 * A point-in-time strategy receives only candles closed at its decision time.
 * Its signal is executed, if possible, at the next candle's open.
 */
fun interface BacktestStrategy {
    fun signal(historyThroughClosedCandle: List<MarketCandle>): BacktestSignal
}

data class BacktestBar(
    val candle: MarketCandle,
    val canBuy: Boolean = true,
    val canSell: Boolean = true,
    val lowerPriceLimit: BigDecimal? = null,
    val upperPriceLimit: BigDecimal? = null
) {
    init {
        require(lowerPriceLimit == null || lowerPriceLimit.signum() > 0)
        require(upperPriceLimit == null || upperPriceLimit.signum() > 0)
        require(lowerPriceLimit == null || upperPriceLimit == null || lowerPriceLimit <= upperPriceLimit)
    }
}

data class BacktestCostModel(
    val buyFeeRate: BigDecimal,
    val sellFeeRate: BigDecimal,
    val slippageBasisPoints: BigDecimal = BigDecimal.ZERO,
    val maxExposureFraction: BigDecimal = BigDecimal.ONE
) {
    init {
        require(buyFeeRate.signum() >= 0 && buyFeeRate < BigDecimal.ONE)
        require(sellFeeRate.signum() >= 0 && sellFeeRate < BigDecimal.ONE)
        require(slippageBasisPoints.signum() >= 0 && slippageBasisPoints < BASIS_POINT_SCALE)
        require(maxExposureFraction.signum() > 0 && maxExposureFraction <= BigDecimal.ONE)
    }

    private companion object {
        val BASIS_POINT_SCALE = BigDecimal("10000")
    }
}

data class BacktestTrade(
    val entryTime: Instant,
    val exitTime: Instant,
    val quantity: Long,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryFee: BigDecimal,
    val exitFee: BigDecimal,
    val grossProfit: BigDecimal,
    val netProfit: BigDecimal
)

data class BacktestEquityPoint(
    val time: Instant,
    val cash: BigDecimal,
    val marketValue: BigDecimal,
    val equity: BigDecimal
)

data class BacktestOpenPosition(
    val entryTime: Instant,
    val quantity: Long,
    val entryPrice: BigDecimal,
    val entryFee: BigDecimal
)

data class BacktestResult(
    val initialCapital: BigDecimal,
    val finalEquity: BigDecimal,
    val totalReturnPercent: BigDecimal,
    val maximumDrawdownPercent: BigDecimal,
    val trades: List<BacktestTrade>,
    val equityCurve: List<BacktestEquityPoint>,
    val skippedOrders: Int,
    val openPosition: BacktestOpenPosition?
)

/**
 * Deterministic long-only backtest. It does not model dividends, corporate
 * actions, taxes beyond configured fees, or partial fills. Inputs must already
 * be point-in-time/corporate-action normalized by the caller.
 */
class BacktestEngine(
    private val initialCapital: BigDecimal,
    private val costs: BacktestCostModel
) {
    init {
        require(initialCapital.signum() > 0)
    }

    fun run(bars: List<BacktestBar>, strategy: BacktestStrategy): BacktestResult {
        require(bars.size >= 2) { "At least two bars are required for next-open execution" }
        val first = bars.first().candle
        require(bars.all { it.candle.instrumentId == first.instrumentId && it.candle.interval == first.interval }) {
            "Backtest bars must belong to one instrument and interval"
        }
        require(bars.all { bar ->
            listOf(bar.candle.open, bar.candle.high, bar.candle.low, bar.candle.close)
                .all { it.signum() > 0 }
        }) { "Backtest execution requires strictly positive OHLC prices" }
        require(bars.zipWithNext().all { (a, b) ->
            b.candle.openTime.isAfter(a.candle.openTime) &&
                !b.candle.openTime.isBefore(a.candle.closeTime)
        }) { "Backtest bars must be chronological and non-overlapping" }

        var cash = initialCapital
        var position: BacktestOpenPosition? = null
        var pendingSignal = BacktestSignal.HOLD
        var skippedOrders = 0
        val trades = mutableListOf<BacktestTrade>()
        val curve = mutableListOf<BacktestEquityPoint>()
        var peakEquity = initialCapital
        var maximumDrawdown = BigDecimal.ZERO

        bars.forEachIndexed { index, bar ->
            val candle = bar.candle
            when (pendingSignal) {
                BacktestSignal.BUY -> {
                    if (position == null) {
                        if (!bar.canBuy || candle.volume <= 0L) {
                            skippedOrders++
                        } else {
                            val execution = applySlippage(candle.open, buy = true)
                            val withinLimits = bar.lowerPriceLimit?.let { execution >= it } != false &&
                                bar.upperPriceLimit?.let { execution <= it } != false
                            if (!withinLimits) {
                                skippedOrders++
                            } else {
                                val budget = cash.multiply(costs.maxExposureFraction)
                                val unitCost = execution.multiply(BigDecimal.ONE.add(costs.buyFeeRate))
                                val quantity = budget.divide(unitCost, 0, RoundingMode.DOWN).longValueExact()
                                if (quantity > 0) {
                                    val principal = execution.multiply(BigDecimal.valueOf(quantity))
                                    val fee = principal.multiply(costs.buyFeeRate)
                                    cash = cash.subtract(principal).subtract(fee)
                                    position = BacktestOpenPosition(candle.openTime, quantity, execution, fee)
                                }
                            }
                        }
                    }
                }
                BacktestSignal.SELL -> {
                    val open = position
                    if (open != null) {
                        if (!bar.canSell || candle.volume <= 0L) {
                            skippedOrders++
                        } else {
                            val execution = applySlippage(candle.open, buy = false)
                            val withinLimits = bar.lowerPriceLimit?.let { execution >= it } != false &&
                                bar.upperPriceLimit?.let { execution <= it } != false
                            if (!withinLimits) {
                                skippedOrders++
                            } else {
                                val grossProceeds = execution.multiply(BigDecimal.valueOf(open.quantity))
                                val exitFee = grossProceeds.multiply(costs.sellFeeRate)
                                cash = cash.add(grossProceeds).subtract(exitFee)
                                val entryPrincipal = open.entryPrice.multiply(BigDecimal.valueOf(open.quantity))
                                val grossProfit = execution.subtract(open.entryPrice)
                                    .multiply(BigDecimal.valueOf(open.quantity))
                                val netProfit = grossProceeds.subtract(exitFee)
                                    .subtract(entryPrincipal).subtract(open.entryFee)
                                trades += BacktestTrade(
                                    open.entryTime, candle.openTime, open.quantity,
                                    open.entryPrice, execution, open.entryFee, exitFee,
                                    grossProfit, netProfit
                                )
                                position = null
                            }
                        }
                    }
                }
                BacktestSignal.HOLD -> Unit
            }
            pendingSignal = BacktestSignal.HOLD

            val marketValue = position?.let {
                candle.close.multiply(BigDecimal.valueOf(it.quantity))
            } ?: BigDecimal.ZERO
            val equity = cash.add(marketValue)
            curve += BacktestEquityPoint(candle.closeTime, cash, marketValue, equity)
            if (equity > peakEquity) peakEquity = equity
            if (peakEquity.signum() > 0) {
                val drawdown = peakEquity.subtract(equity)
                    .divide(peakEquity, 12, RoundingMode.HALF_UP)
                    .multiply(HUNDRED)
                if (drawdown > maximumDrawdown) maximumDrawdown = drawdown
            }

            if (index < bars.lastIndex) {
                pendingSignal = strategy.signal(bars.subList(0, index + 1).map { it.candle })
            }
        }

        val finalEquity = curve.last().equity
        val totalReturn = finalEquity.subtract(initialCapital)
            .divide(initialCapital, 12, RoundingMode.HALF_UP)
            .multiply(HUNDRED)
        return BacktestResult(
            initialCapital, finalEquity, totalReturn, maximumDrawdown,
            trades.toList(), curve.toList(), skippedOrders, position
        )
    }

    private fun applySlippage(price: BigDecimal, buy: Boolean): BigDecimal {
        // Preserve the exact input value and scale when no slippage is configured.
        if (costs.slippageBasisPoints.signum() == 0) return price
        val rate = costs.slippageBasisPoints.divide(BASIS_POINT_SCALE, 12, RoundingMode.HALF_UP)
        val multiplier = if (buy) BigDecimal.ONE.add(rate) else BigDecimal.ONE.subtract(rate)
        return price.multiply(multiplier)
    }

    private companion object {
        val HUNDRED = BigDecimal("100")
        val BASIS_POINT_SCALE = BigDecimal("10000")
    }
}
