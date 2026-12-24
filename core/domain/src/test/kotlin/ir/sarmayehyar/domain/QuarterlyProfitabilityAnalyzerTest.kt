package ir.sarmayehyar.domain

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class QuarterlyProfitabilityAnalyzerTest {
    private fun report(year: Int, quarter: Int, net: String?, eps: String?, shares: String? = "100", unit: String? = "RIAL") =
        CumulativeQuarterlyFinancials(
            period = FiscalQuarter(year, quarter),
            netProfit = net?.let(::BigDecimal),
            earningsPerShare = eps?.let(::BigDecimal),
            weightedAverageShares = shares?.let(::BigDecimal),
            amountUnit = unit
        )

    @Test
    fun rejectsDuplicateFiscalPeriodsInsteadOfSilentlySelectingAnArbitraryReport() {
        assertFailsWith<IllegalArgumentException> {
            QuarterlyProfitabilityAnalyzer.analyze(listOf(
                report(1405, 2, "200", "2"),
                report(1405, 2, "250", "2.5")
            ))
        }
    }

    @Test
    fun derivesStandaloneQuartersAndYearOverYearCanSlimEpsGrowthFromEightPeriods() {
        val reports = listOf(
            report(1403, 3, "300", "9"),
            report(1403, 4, "400", "12"),
            report(1404, 1, "150", "3"),
            report(1404, 2, "300", "6"),
            report(1404, 3, "450", "9"),
            report(1404, 4, "600", "12"),
            report(1405, 1, "180", "4", "90"),
            report(1405, 2, "360", "8", "90")
        )
        val result = QuarterlyProfitabilityAnalyzer.analyze(reports)
        assertEquals(8, result.points.size)
        assertEquals(8, result.consecutiveQuarterCount)
        assertTrue(result.hasEightConsecutiveQuarters)
        assertEquals(BigDecimal("150"), result.points[3].standaloneNetProfit)
        assertEquals(BigDecimal("180"), result.points[7].standaloneNetProfit)
        assertEquals(BigDecimal("2"), result.points[7].standaloneEarningsPerShare)
        assertEquals(BigDecimal("20"), result.latestNetProfitYearOverYearGrowthPercent)
        assertEquals(BigDecimal("33.33333333333333"), result.latestEpsYearOverYearGrowthPercent)
        assertEquals(true, result.canSlimQuarterlyEpsGrowthPass)
    }

    @Test
    fun doesNotInventStandaloneQuarterWhenPreviousCumulativePeriodIsMissing() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1404, 1, "100", "2"),
            report(1404, 3, "400", "8")
        ))
        assertNull(result.points.last().standaloneNetProfit)
        assertNull(result.points.last().standaloneEarningsPerShare)
        assertFalse(result.hasEightConsecutiveQuarters)
        assertNull(result.latestEpsYearOverYearGrowthPercent)
        assertNull(result.canSlimQuarterlyEpsGrowthPass)
    }

    @Test
    fun doesNotReportGrowthAgainstZeroOrNegativePriorPeriod() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1404, 2, "0", "0"),
            report(1405, 2, "100", "5")
        ))
        assertNull(result.latestNetProfitYearOverYearGrowthPercent)
        assertNull(result.latestEpsYearOverYearGrowthPercent)
        assertNull(result.canSlimQuarterlyEpsGrowthPass)
    }

    @Test
    fun latestConsecutiveRunIsMeasuredIndependentlyOfOlderGaps() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1403, 1, "10", "1"),
            report(1403, 3, "30", "3"),
            report(1403, 4, "40", "4"),
            report(1404, 1, "12", "2")
        ))
        assertEquals(3, result.consecutiveQuarterCount)
        assertFalse(result.hasEightConsecutiveQuarters)
    }

    @Test
    fun amountGrowthIsSuppressedWhenCodalStatementUnitsChange() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1404, 1, "100", "2", "100", "THOUSAND_RIAL"),
            report(1404, 2, "250", "4", "100", "MILLION_RIAL"),
            report(1405, 1, "120", "3", "100", "MILLION_RIAL"),
            report(1405, 2, "300", "6", "100", "MILLION_RIAL")
        ))
        assertNull(result.points[1].standaloneNetProfit)
        assertNull(result.latestNetProfitYearOverYearGrowthPercent)
        assertEquals(BigDecimal("1800000"), result.points[3].standaloneEarningsPerShare)
    }

    @Test
    fun canSlimCUsesLatestQuarterAgainstSameQuarterLastYearWithoutEightQuarterHistory() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1404, 1, "100", "1"),
            report(1404, 2, "500", "5"),
            report(1405, 1, "100", "1"),
            report(1405, 2, "600", "6")
        ))
        assertFalse(result.hasEightConsecutiveQuarters)
        assertEquals(BigDecimal("25"), result.latestEpsYearOverYearGrowthPercent)
        assertEquals(true, result.canSlimQuarterlyEpsGrowthPass)
    }

    @Test
    fun canSlimCRejectsGrowthBelowTwentyFivePercent() {
        val result = QuarterlyProfitabilityAnalyzer.analyze(listOf(
            report(1404, 1, "100", "1"),
            report(1404, 2, "500", "5"),
            report(1405, 1, "100", "1"),
            report(1405, 2, "599", "5.99")
        ))
        assertEquals(false, result.canSlimQuarterlyEpsGrowthPass)
    }
}
