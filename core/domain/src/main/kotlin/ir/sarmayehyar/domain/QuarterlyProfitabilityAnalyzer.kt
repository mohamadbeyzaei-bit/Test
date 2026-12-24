package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.math.MathContext

data class FiscalQuarter(val year: Int, val quarter: Int) : Comparable<FiscalQuarter> {
    init { require(year in 1300..1600); require(quarter in 1..4) }
    val ordinal: Int get() = year * 4 + quarter - 1
    override fun compareTo(other: FiscalQuarter): Int = ordinal.compareTo(other.ordinal)
    fun previousYearQuarter(): FiscalQuarter = FiscalQuarter(year - 1, quarter)
}

data class CumulativeQuarterlyFinancials(
    val period: FiscalQuarter,
    val revenue: BigDecimal? = null,
    val operatingProfit: BigDecimal? = null,
    val netProfit: BigDecimal? = null,
    /** Reported cumulative EPS; only Q1 is directly a standalone quarter. */
    val earningsPerShare: BigDecimal? = null,
    /** Cumulative weighted-average shares, where disclosed by the statement. */
    val weightedAverageShares: BigDecimal? = null,
    val amountUnit: String? = null
)

data class QuarterlyFinancialPoint(
    val period: FiscalQuarter,
    val cumulative: CumulativeQuarterlyFinancials,
    val standaloneRevenue: BigDecimal?,
    val standaloneOperatingProfit: BigDecimal?,
    val standaloneNetProfit: BigDecimal?,
    val standaloneEarningsPerShare: BigDecimal?
)

data class QuarterlyProfitabilityAnalysis(
    val points: List<QuarterlyFinancialPoint>,
    val consecutiveQuarterCount: Int,
    val hasEightConsecutiveQuarters: Boolean,
    val latestRevenueYearOverYearGrowthPercent: BigDecimal?,
    val latestOperatingProfitYearOverYearGrowthPercent: BigDecimal?,
    val latestNetProfitYearOverYearGrowthPercent: BigDecimal?,
    val latestEpsYearOverYearGrowthPercent: BigDecimal?,
    val canSlimQuarterlyEpsGrowthPass: Boolean?
)

object QuarterlyProfitabilityAnalyzer {
    const val DEFAULT_REQUIRED_QUARTERS = 8
    val CAN_SLIM_MINIMUM_EPS_GROWTH_PERCENT: BigDecimal = BigDecimal("25")

    fun analyze(
        reports: List<CumulativeQuarterlyFinancials>,
        requiredQuarters: Int = DEFAULT_REQUIRED_QUARTERS
    ): QuarterlyProfitabilityAnalysis {
        require(requiredQuarters >= 2)
        require(reports.map { it.period }.distinct().size == reports.size) {
            "Quarterly financial reports must contain at most one report per fiscal quarter"
        }
        val byPeriod = reports.associateBy { it.period }
        val ordered = byPeriod.values.sortedBy { it.period }
        val points = ordered.map { current ->
            val previous = if (current.period.quarter == 1) null
                else byPeriod[FiscalQuarter(current.period.year, current.period.quarter - 1)]
            val netProfit = standalone(current.netProfit, previous?.netProfit, current, previous)
            QuarterlyFinancialPoint(
                period = current.period,
                cumulative = current,
                standaloneRevenue = standalone(current.revenue, previous?.revenue, current, previous),
                standaloneOperatingProfit = standalone(current.operatingProfit, previous?.operatingProfit, current, previous),
                standaloneNetProfit = netProfit,
                standaloneEarningsPerShare = standaloneEps(current, previous, netProfit)
            )
        }
        val latestRun = consecutiveRunFromLatest(ordered)
        val latest = points.lastOrNull()
        val priorYear = latest?.let { point -> points.firstOrNull { it.period == point.period.previousYearQuarter() } }
        val comparableUnits = latest != null && priorYear != null &&
            latest.cumulative.amountUnit != null &&
            latest.cumulative.amountUnit == priorYear.cumulative.amountUnit
        val revenueGrowth = if (comparableUnits) latest?.standaloneRevenue?.let { current ->
            priorYear?.standaloneRevenue?.let { previous -> growthPercent(current, previous) }
        } else null
        val operatingProfitGrowth = if (comparableUnits) latest?.standaloneOperatingProfit?.let { current ->
            priorYear?.standaloneOperatingProfit?.let { previous -> growthPercent(current, previous) }
        } else null
        val netGrowth = if (comparableUnits) latest?.standaloneNetProfit?.let { current ->
            priorYear?.standaloneNetProfit?.let { previous -> growthPercent(current, previous) }
        } else null
        val epsGrowth = latest?.standaloneEarningsPerShare?.let { current ->
            priorYear?.standaloneEarningsPerShare?.let { previous -> growthPercent(current, previous) }
        }
        return QuarterlyProfitabilityAnalysis(
            points = points,
            consecutiveQuarterCount = latestRun,
            hasEightConsecutiveQuarters = latestRun >= requiredQuarters,
            latestRevenueYearOverYearGrowthPercent = revenueGrowth,
            latestOperatingProfitYearOverYearGrowthPercent = operatingProfitGrowth,
            latestNetProfitYearOverYearGrowthPercent = netGrowth,
            latestEpsYearOverYearGrowthPercent = epsGrowth,
            canSlimQuarterlyEpsGrowthPass = epsGrowth?.let { it >= CAN_SLIM_MINIMUM_EPS_GROWTH_PERCENT }
        )
    }

    private fun standaloneEps(
        current: CumulativeQuarterlyFinancials,
        previous: CumulativeQuarterlyFinancials?,
        standaloneNetProfit: BigDecimal?
    ): BigDecimal? {
        if (current.period.quarter == 1) {
            current.earningsPerShare?.let { return it }
            return calculateEps(current.netProfit, current.weightedAverageShares, current.amountUnit)
        }
        val currentAverage = current.weightedAverageShares ?: return null
        val previousAverage = previous?.weightedAverageShares ?: return null
        val quarterShares = currentAverage.multiply(BigDecimal.valueOf(current.period.quarter.toLong()))
            .subtract(previousAverage.multiply(BigDecimal.valueOf((current.period.quarter - 1).toLong())))
        if (quarterShares.signum() <= 0) return null
        val profit = standaloneNetProfit ?: return null
        return calculateEps(profit, quarterShares, current.amountUnit)
    }

    private fun calculateEps(
        profit: BigDecimal?,
        shares: BigDecimal?,
        unit: String?
    ): BigDecimal? {
        if (profit == null || shares == null || shares.signum() <= 0) return null
        val rialMultiplier = when (unit) {
            "RIAL" -> BigDecimal.ONE
            "THOUSAND_RIAL" -> BigDecimal("1000")
            "MILLION_RIAL" -> BigDecimal("1000000")
            "TOMAN" -> BigDecimal("10")
            "THOUSAND_TOMAN" -> BigDecimal("10000")
            "MILLION_TOMAN" -> BigDecimal("10000000")
            else -> return null
        }
        return profit.multiply(rialMultiplier).divide(shares, MathContext.DECIMAL64)
    }

    private fun standalone(
        current: BigDecimal?,
        previousValue: BigDecimal?,
        currentReport: CumulativeQuarterlyFinancials,
        previousReport: CumulativeQuarterlyFinancials?
    ): BigDecimal? = when {
        current == null -> null
        currentReport.period.quarter == 1 -> current
        previousReport == null || previousValue == null -> null
        currentReport.amountUnit == null || currentReport.amountUnit != previousReport.amountUnit -> null
        else -> current.subtract(previousValue)
    }

    private fun growthPercent(current: BigDecimal, previous: BigDecimal): BigDecimal? {
        if (previous.signum() <= 0) return null
        return current.subtract(previous).multiply(BigDecimal("100")).divide(previous, MathContext.DECIMAL64)
    }

    private fun consecutiveRunFromLatest(reports: List<CumulativeQuarterlyFinancials>): Int {
        if (reports.isEmpty()) return 0
        var count = 1
        for (index in reports.lastIndex downTo 1) {
            if (reports[index].period.ordinal - reports[index - 1].period.ordinal != 1) break
            count++
        }
        return count
    }
}
