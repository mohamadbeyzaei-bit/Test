package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CumulativeQuarterlyFinancials
import ir.sarmayehyar.domain.FiscalQuarter
import ir.sarmayehyar.domain.QuarterlyProfitabilityAnalysis
import ir.sarmayehyar.domain.QuarterlyProfitabilityAnalyzer
import java.math.BigDecimal
import java.time.Instant

fun interface CodalStatementSheetLoader {
    fun load(reportUrl: String, sheetId: Int): ProviderResult<CodalStatementSheet>
}

data class CodalQuarterlyFinancialReport(
    val period: FiscalQuarter,
    val periodEnd: CodalJalaliDate,
    val filing: CodalDisclosureSummary,
    val financials: CumulativeQuarterlyFinancials?,
    val sheetReceivedAt: Instant?,
    val sheetFailure: String? = null
)

data class CodalQuarterlyFinancialHistory(
    val symbol: String,
    val requestedQuarterCount: Int,
    val reports: List<CodalQuarterlyFinancialReport>,
    val searchPagesRead: Int,
    val searchTotal: Int,
    val searchError: String?,
    val receivedAt: Instant
) {
    val displayReports: List<CodalQuarterlyFinancialReport>
        get() = reports.takeLast(requestedQuarterCount)

    val analysis: QuarterlyProfitabilityAnalysis
        get() {
            val calculated = QuarterlyProfitabilityAnalyzer.analyze(
                reports.mapNotNull { it.financials },
                requestedQuarterCount
            )
            // A failed latest sheet must not make CAN SLIM display a pass from
            // an older quarter as though it were the latest reported quarter.
            val latestReportedPeriod = reports.maxOfOrNull { it.period }
            return if (calculated.points.lastOrNull()?.period == latestReportedPeriod) calculated
            else calculated.copy(
                latestRevenueYearOverYearGrowthPercent = null,
                latestOperatingProfitYearOverYearGrowthPercent = null,
                latestNetProfitYearOverYearGrowthPercent = null,
                latestEpsYearOverYearGrowthPercent = null,
                canSlimQuarterlyEpsGrowthPass = null
            )
        }

    val hasRequestedConsecutivePeriods: Boolean
        get() = reports.map { it.period }.sorted().takeLast(requestedQuarterCount + 1)
            .let { periods ->
                periods.size == requestedQuarterCount + 1 &&
                    periods.zipWithNext().all { (left, right) -> right.ordinal - left.ordinal == 1 }
            }

    val isComplete: Boolean
        get() {
            if (searchError != null) return false
            val requestedReports = displayReports
            val requestedPoints = analysis.points.takeLast(requestedQuarterCount)
            return hasRequestedConsecutivePeriods &&
                reports.size >= requestedQuarterCount + 1 &&
                requestedReports.size == requestedQuarterCount &&
                requestedPoints.size == requestedQuarterCount &&
                requestedPoints.map { it.period } == requestedReports.map { it.period } &&
                requestedPoints.all { point ->
                    point.standaloneNetProfit != null && point.standaloneEarningsPerShare != null
                }
        }

    val failedSheetCount: Int get() = reports.count { it.sheetFailure != null }
}

/**
 * Loads real interim/annual financial-statement filings from Codal. LetterType=6
 * is queried explicitly; report periods are identified from the title, not from
 * publication dates. Sheet 1 is the income-statement sheet used by the source app.
 */
class CodalQuarterlyFinancialsClient(
    private val search: CodalDisclosureSearchPageProvider,
    private val sheets: CodalStatementSheetLoader,
    private val maxSearchPages: Int = 20,
    private val sheetId: Int = 1,
    private val clock: () -> Instant = Instant::now
) {
    init {
        require(maxSearchPages in 1..100)
        require(sheetId in 0..1000)
    }

    fun loadEightQuarters(symbol: String): ProviderResult<CodalQuarterlyFinancialHistory> =
        load(symbol, QuarterlyProfitabilityAnalyzer.DEFAULT_REQUIRED_QUARTERS)

    fun load(symbol: String, requiredQuarters: Int = 8): ProviderResult<CodalQuarterlyFinancialHistory> {
        val normalizedSymbol = symbol.trim()
        if (normalizedSymbol.isEmpty() || requiredQuarters !in 2..16) {
            return invalid("Invalid symbol or requested quarter count")
        }

        val selected = linkedMapOf<FiscalQuarter, Pair<CodalJalaliDate, CodalDisclosureSummary>>()
        val periodCandidates = mutableListOf<Triple<CodalJalaliDate, Int, CodalDisclosureSummary>>()
        val seenTracingNumbers = HashSet<Long>()
        var pageNumber = 1
        var searchPagesRead = 0
        var searchTotal = 0
        var receivedAt = clock()
        var searchError: String? = null

        while (pageNumber <= maxSearchPages) {
            val query = CodalDisclosureSearchQuery(
                symbol = normalizedSymbol,
                page = pageNumber,
                letterTypeCode = FINANCIAL_STATEMENT_LETTER_TYPE,
                includeChildren = false
            )
            when (val response = safeSearchPage(query)) {
                is ProviderResult.Failure -> {
                    searchError = response.error.message
                    if (selected.isEmpty()) return response
                    break
                }
                is ProviderResult.Success -> {
                    val page = response.value
                    receivedAt = response.receivedAt
                    searchPagesRead++
                    if (page.page != pageNumber) {
                        searchError = "Codal returned an unexpected page number"
                        break
                    }
                    searchTotal = page.total
                    page.letters.forEach { filing ->
                        seenTracingNumbers.add(filing.tracingNumber)
                        if (!filing.symbol.trim().equals(normalizedSymbol, ignoreCase = true)) return@forEach
                        if (filing.letterTypeCode != FINANCIAL_STATEMENT_LETTER_TYPE) return@forEach
                        val periodEnd = extractPeriodEnd(filing.title) ?: return@forEach
                        val durationMonths = extractPeriodDurationMonths(filing.title) ?: return@forEach
                        if (!periodEnd.hasValidCalendarDay()) return@forEach
                        periodCandidates += Triple(periodEnd, durationMonths, filing)
                    }
                    if (page.letters.isEmpty() || seenTracingNumbers.size >= page.total) break
                    pageNumber++
                }
            }
        }

        // Prefer an explicit 12-month filing to establish the issuer's fiscal
        // year-end month. If none is present, infer it only when the observed
        // period titles agree on a single most-common fiscal-year end.
        val fiscalEndMonthCandidates = periodCandidates.map { (end, duration, _) ->
            val month = end.value.substring(5, 7).toInt()
            (month - 1 + (12 - duration)) % 12 + 1
        }
        val anchorSource = periodCandidates.filter { it.second == 12 }
            .map { it.first.value.substring(5, 7).toInt() }
            .ifEmpty { fiscalEndMonthCandidates }
        val anchorCounts = anchorSource.groupingBy { it }.eachCount()
        val highestAnchorCount = anchorCounts.values.maxOrNull()
        val winningAnchors = anchorCounts.filterValues { it == highestAnchorCount }.keys
        val fiscalYearEndMonth = winningAnchors.singleOrNull()

        if (fiscalYearEndMonth != null) {
            periodCandidates.forEach { (periodEnd, durationMonths, filing) ->
                val period = periodEnd.toFiscalQuarter(durationMonths, fiscalYearEndMonth)
                    ?: return@forEach
                val existing = selected[period]
                val isNewerFiling = existing == null ||
                    filing.publishedDate > existing.second.publishedDate ||
                    (filing.publishedDate == existing.second.publishedDate &&
                        filing.tracingNumber > existing.second.tracingNumber)
                if (isNewerFiling) selected[period] = periodEnd to filing
            }
        } else if (periodCandidates.isNotEmpty()) {
            searchError = "Codal fiscal-year end could not be inferred consistently"
        }

        // A partial page scan must never be presented as a complete financial history.
        if (seenTracingNumbers.size < searchTotal && searchError == null) {
            searchError = "Codal search page limit reached before all results were read"
        }

        if (selected.isEmpty()) {
            return ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.NOT_FOUND,
                    searchError ?: "No Codal quarterly financial statements were found",
                    receivedAt,
                    false
                )
            )
        }

        val filings = selected.entries
            .sortedBy { it.key }
            .takeLast(requiredQuarters + 1)
        val reports = filings.map { (period, pair) ->
            val (periodEnd, filing) = pair
            val url = filing.url
            if (url.isNullOrBlank()) {
                CodalQuarterlyFinancialReport(
                    period, periodEnd, filing, null, null, "Codal filing has no report URL"
                )
            } else {
                when (val sheet = safeLoadSheet(url, sheetId)) {
                    is ProviderResult.Failure -> CodalQuarterlyFinancialReport(
                        period, periodEnd, filing, null, null, sheet.error.message
                    )
                    is ProviderResult.Success -> {
                        receivedAt = maxOf(receivedAt, sheet.receivedAt)
                        val unit = detectAmountUnit(sheet.value)
                        val financials = CumulativeQuarterlyFinancials(
                            period = period,
                            revenue = sheet.value.findNumericValue(REVENUE_LABEL),
                            operatingProfit = sheet.value.findNumericValue(OPERATING_PROFIT_LABEL),
                            netProfit = sheet.value.findNumericValue(NET_PROFIT_LABEL),
                            earningsPerShare = sheet.value.findNumericValue(EPS_LABEL),
                            weightedAverageShares = sheet.value.findNumericValue(WEIGHTED_AVERAGE_SHARES_LABEL),
                            amountUnit = unit
                        )
                        val hasAnyMetric = financials.revenue != null ||
                            financials.operatingProfit != null ||
                            financials.netProfit != null ||
                            financials.earningsPerShare != null
                        CodalQuarterlyFinancialReport(
                            period = period,
                            periodEnd = periodEnd,
                            filing = filing,
                            financials = financials.takeIf { hasAnyMetric },
                            sheetReceivedAt = sheet.receivedAt,
                            sheetFailure = if (hasAnyMetric) null else "No recognized income-statement rows were found"
                        )
                    }
                }
            }
        }

        return ProviderResult.Success(
            CodalQuarterlyFinancialHistory(
                symbol = normalizedSymbol,
                requestedQuarterCount = requiredQuarters,
                reports = reports,
                searchPagesRead = searchPagesRead,
                searchTotal = searchTotal,
                searchError = searchError,
                receivedAt = receivedAt
            ),
            receivedAt
        )
    }

    private fun safeSearchPage(query: CodalDisclosureSearchQuery): ProviderResult<CodalDisclosureSearchPage> =
        try {
            search.searchPage(query)
        } catch (_: Exception) {
            ProviderResult.Failure(
                ProviderFailure(ProviderFailureKind.UNKNOWN, "Codal search request failed", clock(), false)
            )
        }

    private fun safeLoadSheet(url: String, requestedSheetId: Int): ProviderResult<CodalStatementSheet> =
        try {
            sheets.load(url, requestedSheetId)
        } catch (_: Exception) {
            ProviderResult.Failure(
                ProviderFailure(ProviderFailureKind.UNKNOWN, "Codal statement sheet request failed", clock(), false)
            )
        }

    private fun extractPeriodEnd(title: String): CodalJalaliDate? {
        val normalized = normalizeDigits(title)
        val match = PERIOD_END.find(normalized) ?: return null
        return try {
            CodalJalaliDate(match.groupValues[1].replace('-', '/'))
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun extractPeriodDurationMonths(title: String): Int? {
        val normalized = normalizeDigits(title)
        val match = PERIOD_DURATION.find(normalized) ?: return null
        return match.groupValues[1].toIntOrNull()?.takeIf { it in setOf(3, 6, 9, 12) }
    }

    /**
     * Codal periods are cumulative from each issuer's own fiscal-year start.
     * The end month alone cannot identify a quarter: e.g. a 12-month filing
     * ending in Shahrivar is Q4, not Q2. Project the period end to the issuer's
     * fiscal-year end using the duration stated in the filing title.
     */
    private fun CodalJalaliDate.hasValidCalendarDay(): Boolean {
        val year = value.substring(0, 4).toIntOrNull() ?: return false
        val month = value.substring(5, 7).toIntOrNull() ?: return false
        val day = value.substring(8, 10).toIntOrNull() ?: return false
        if (month !in 1..12 || day < 1) return false
        val maximumDay = when (month) {
            in 1..6 -> 31
            in 7..11 -> 30
            12 -> if (isLeapJalaliYear(year)) 30 else 29
            else -> return false
        }
        return day == maximumDay
    }

    private fun CodalJalaliDate.toFiscalQuarter(
        durationMonths: Int,
        fiscalYearEndMonth: Int
    ): FiscalQuarter? {
        if (durationMonths !in setOf(3, 6, 9, 12) || fiscalYearEndMonth !in 1..12) return null
        val month = value.substring(5, 7).toIntOrNull() ?: return null
        val year = value.substring(0, 4).toIntOrNull() ?: return null
        val remainingMonths = 12 - durationMonths
        val fiscalEndMonthIndex = year * 12 + (month - 1) + remainingMonths
        val derivedFiscalEndMonth = Math.floorMod(fiscalEndMonthIndex, 12) + 1
        if (derivedFiscalEndMonth != fiscalYearEndMonth) return null
        val fiscalYear = Math.floorDiv(fiscalEndMonthIndex, 12)
        return try {
            FiscalQuarter(fiscalYear, durationMonths / 3)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Jalali leap-year calculation using the established break-year algorithm.
     * This distinguishes Esfand 29 from Esfand 30 without assuming a fixed
     * four-year cycle, which is not valid across the full Persian calendar.
     */
    private fun isLeapJalaliYear(year: Int): Boolean {
        val breaks = intArrayOf(
            -61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181,
            1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178
        )
        if (year < breaks.first() || year >= breaks.last()) return false

        var previousBreak = breaks.first()
        var jump = 0
        for (nextBreak in breaks.drop(1)) {
            jump = nextBreak - previousBreak
            if (year < nextBreak) break
            previousBreak = nextBreak
        }

        var yearOffset = year - previousBreak
        if (jump - yearOffset < 6) {
            yearOffset = yearOffset - jump + ((jump + 4) / 33) * 33
        }
        var leap = ((yearOffset + 1) % 33 - 1) % 4
        if (leap == -1) leap = 4
        return leap == 0
    }

    private fun detectAmountUnit(sheet: CodalStatementSheet): String? {
        val text = normalizeDigits(sheet.cells.joinToString(" ") { it.value })
            .replace('\u200c', ' ')
        return when {
            Regex("""میلیون\s*ریال""").containsMatchIn(text) -> "MILLION_RIAL"
            Regex("""هزار\s*ریال""").containsMatchIn(text) -> "THOUSAND_RIAL"
            Regex("""میلیون\s*تومان""").containsMatchIn(text) -> "MILLION_TOMAN"
            Regex("""هزار\s*تومان""").containsMatchIn(text) -> "THOUSAND_TOMAN"
            Regex("""تومان""").containsMatchIn(text) -> "TOMAN"
            Regex("""ریال""").containsMatchIn(text) -> "RIAL"
            else -> null
        }
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(
                when (ch) {
                    in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                    in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                    else -> ch
                }
            )
        }
    }.replace('\u200c', ' ').replace('\u064a', '\u06cc').replace('\u0643', '\u06a9')

    private fun invalid(message: String) = ProviderResult.Failure(
        ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD, message, clock(), false)
    )

    private companion object {
        const val FINANCIAL_STATEMENT_LETTER_TYPE = 6
        val PERIOD_END = Regex(
            """(?:منتهی\s*(?:به|بر)|پایان\s*دوره)\s*([0-9۰-۹٠-٩]{4}[/\-][0-9۰-۹٠-٩]{2}[/\-][0-9۰-۹٠-٩]{2})"""
        )
        val PERIOD_DURATION = Regex("""([0-9]{1,2})\s*ماهه""")
        val REVENUE_LABEL = Regex("""درآمد(?:های)?\s+عملیاتی""")
        val OPERATING_PROFIT_LABEL = Regex("""سود\s*(?:\(\s*زیان\s*\)\s*)?عملیاتی""")
        val NET_PROFIT_LABEL = Regex("""سود\s*(?:\(\s*زیان\s*\)\s*)?خالص(?:\s+دوره)?""")
        val WEIGHTED_AVERAGE_SHARES_LABEL = Regex("""میانگین\s+موزون\s+تعداد\s+سهام""")
        val EPS_LABEL = Regex("""سود\s*(?:\(\s*زیان\s*\)\s*)?(?:پایه\s+)?هر\s+سهم""")
    }
}
