package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.FiscalQuarter
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodalQuarterlyFinancialsClientTest {
    private val at = Instant.parse("2026-12-24T10:00:00Z")

    private fun filing(
        tracing: Long,
        periodEnd: String,
        published: String,
        symbol: String = "فولاد",
        type: Int? = 6,
        durationMonths: Int? = null
    ): CodalDisclosureSummary {
        val normalized = periodEnd.map { ch ->
            when (ch) {
                in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                else -> ch
            }
        }.joinToString("")
        val duration = durationMonths ?: when (normalized.substring(5, 7)) {
            "03" -> 3
            "06" -> 6
            "09" -> 9
            "12" -> 12
            else -> 3
        }
        return CodalDisclosureSummary(
            tracingNumber = tracing,
            symbol = symbol,
            title = "اطلاعات و صورت‌های مالی میان‌دوره‌ای $duration ماهه منتهی به $periodEnd",
            publishedDate = CodalJalaliDate(published),
            letterTypeCode = type,
            url = "https://www.codal.ir/Reports/Decision.aspx?LetterSerial=$tracing"
        )
    }

    private fun page(number: Int, total: Int, rows: List<CodalDisclosureSummary>) =
        CodalDisclosureSearchPage(total = total, page = number, letters = rows)

    private fun sheet(net: String, eps: String, shares: String = "100", unit: String = "مبالغ به ریال") =
        CodalStatementSheet(
            sheetId = 1,
            cells = listOf(
                CodalStatementCell(0, 0, 0, "درآمدهای عملیاتی"),
                CodalStatementCell(0, 0, 1, "۱۰۰۰"),
                CodalStatementCell(0, 1, 0, "سود (زیان) عملیاتی"),
                CodalStatementCell(0, 1, 1, "۵۰۰"),
                CodalStatementCell(0, 2, 0, "سود (زیان) خالص دوره"),
                CodalStatementCell(0, 2, 1, net),
                CodalStatementCell(0, 3, 0, "سود (زیان) پایه هر سهم"),
                CodalStatementCell(0, 3, 1, eps),
                CodalStatementCell(0, 4, 0, "میانگین موزون تعداد سهام"),
                CodalStatementCell(0, 4, 1, shares),
                CodalStatementCell(0, 5, 0, unit)
            )
        )

    @Test
    fun searchesEightDistinctPeriodsAndLoadsEachIncomeStatementFromCodal() {
        val firstRows = listOf(
            filing(1, "1403/06/31", "1403/07/20"),
            filing(2, "1403/09/30", "1403/10/20"),
            filing(3, "1403/12/30", "1404/01/20"),
            filing(4, "1404/03/31", "1404/04/20"),
            filing(5, "1404/06/31", "1404/07/20")
        )
        val secondRows = listOf(
            filing(6, "1404/09/30", "1404/10/20"),
            filing(7, "1404/12/29", "1405/01/20"),
            filing(8, "1405/03/31", "1405/04/20"),
            filing(9, "۱۴۰۵/۰۶/۳۱", "1405/07/20")
        )
        val queries = mutableListOf<CodalDisclosureSearchQuery>()
        val search = CodalDisclosureSearchPageProvider { query ->
            queries += query
            ProviderResult.Success(
                if (query.page == 1) page(1, 9, firstRows) else page(2, 9, secondRows),
                at
            )
        }
        val loadedUrls = mutableListOf<String>()
        val cumulativeNet = listOf("200", "300", "400", "150", "300", "450", "600", "180", "360")
        val cumulativeEps = listOf("6", "9", "12", "3", "6", "9", "12", "4", "8")
        var sheetIndex = 0
        val loader = CodalStatementSheetLoader { url, sheetId ->
            loadedUrls += url
            assertEquals(1, sheetId)
            val index = sheetIndex++
            ProviderResult.Success(sheet(cumulativeNet[index], cumulativeEps[index], if (index >= 6) "90" else "100"), at)
        }

        val result = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(search, loader).loadEightQuarters(" فولاد ")
        )
        val history = result.value

        assertEquals(2, queries.size)
        assertEquals(6, queries.first().letterTypeCode)
        assertEquals(false, queries.first().includeChildren)
        assertEquals("فولاد", queries.first().symbol)
        assertEquals(9, history.reports.size)
        assertEquals(8, history.displayReports.size)
        assertEquals(9, loadedUrls.size)
        assertTrue(history.hasRequestedConsecutivePeriods)
        assertTrue(history.isComplete)
        assertEquals(9, history.analysis.consecutiveQuarterCount)
        assertEquals(BigDecimal("180"), history.analysis.points.last().standaloneNetProfit)
        assertEquals(BigDecimal("2"), history.analysis.points.last().standaloneEarningsPerShare)
        assertEquals(BigDecimal("33.33333333333333"), history.analysis.latestEpsYearOverYearGrowthPercent)
        assertEquals(true, history.analysis.canSlimQuarterlyEpsGrowthPass)
        assertEquals("RIAL", history.displayReports.first().financials?.amountUnit)
        assertEquals("1405/06/31", history.reports.last().periodEnd.value)
    }

    @Test
    fun ignoresNonQuarterPeriodsWrongSymbolsAndNonFinancialFilingTypes() {
        val rows = listOf(
            filing(1, "1405/05/30", "1405/06/10"),
            filing(2, "1405/06/31", "1405/07/10", symbol = "فملی"),
            filing(3, "1405/06/31", "1405/07/11", type = 1),
            filing(4, "1405/06/31", "1405/07/12")
        )
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(1, 4, rows), at) },
            CodalStatementSheetLoader { _, _ -> ProviderResult.Success(sheet("100", "2"), at) }
        ).load("فولاد", requiredQuarters = 2)
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(result).value
        assertEquals(1, history.reports.size)
        assertEquals(FiscalQuarter(1405, 2), history.reports.single().period)
    }

    @Test
    fun preservesSheetFailuresAndDoesNotInventFinancialValues() {
        val rows = listOf(filing(1, "1405/06/31", "1405/07/10"))
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(1, 1, rows), at) },
            CodalStatementSheetLoader { _, _ ->
                ProviderResult.Failure(
                    ir.sarmayehyar.data.provider.ProviderFailure(
                        ir.sarmayehyar.data.provider.ProviderFailureKind.NETWORK,
                        "offline", at, true
                    )
                )
            }
        ).load("فولاد", requiredQuarters = 2)
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(result).value
        assertEquals(1, history.failedSheetCount)
        assertNull(history.reports.single().financials)
        assertFalse(history.isComplete)
        assertNull(history.analysis.latestEpsYearOverYearGrowthPercent)
    }

    @Test
    fun rejectsUnexpectedSearchPageNumberAndDoesNotReadSheets() {
        var sheetCalls = 0
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(2, 1, listOf(filing(1, "1405/06/31", "1405/07/10"))), at) },
            CodalStatementSheetLoader { _, _ -> sheetCalls++; ProviderResult.Success(sheet("1", "1"), at) }
        ).load("فولاد")
        assertIs<ProviderResult.Failure>(result)
        assertEquals(0, sheetCalls)
    }

    @Test
    fun detectsMissingUrlAndMissingFinancialRowsWithoutSubstitutingZero() {
        val noUrl = filing(1, "1405/06/31", "1405/07/10").copy(url = null)
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(1, 1, listOf(noUrl)), at) },
            CodalStatementSheetLoader { _, _ -> error("must not be called") }
        ).load("فولاد", requiredQuarters = 2)
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(result).value
        assertEquals("Codal filing has no report URL", history.reports.single().sheetFailure)
        assertNull(history.reports.single().financials)
    }

    @Test
    fun missingFinancialRowsRemainUnknownInsteadOfBecomingZero() {
        val rows = listOf(filing(1, "1405/06/31", "1405/07/10"))
        val emptySheet = CodalStatementSheet(
            sheetId = 1,
            cells = listOf(CodalStatementCell(0, 0, 0, "شرح"))
        )
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(1, 1, rows), at) },
            CodalStatementSheetLoader { _, _ -> ProviderResult.Success(emptySheet, at) }
        ).load("فولاد", requiredQuarters = 2)
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(result).value
        assertNull(history.reports.single().financials)
        assertEquals("No recognized income-statement rows were found", history.reports.single().sheetFailure)
        assertFalse(history.isComplete)
    }


    @Test
    fun convertsSynchronousSearchProviderExceptionIntoProviderFailure() {
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { throw IllegalStateException("search transport crashed") },
            CodalStatementSheetLoader { _, _ -> error("sheet must not be requested") },
            clock = { at }
        ).load("فولاد")

        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals("Codal search request failed", failure.error.message)
    }

    @Test
    fun preservesSynchronousSheetExceptionAsFailedReportAndContinuesHistory() {
        val rows = listOf(
            filing(1, "1405/03/31", "1405/04/10"),
            filing(2, "1405/06/31", "1405/07/10")
        )
        var sheetCalls = 0
        val result = CodalQuarterlyFinancialsClient(
            CodalDisclosureSearchPageProvider { ProviderResult.Success(page(1, 2, rows), at) },
            CodalStatementSheetLoader { _, _ ->
                sheetCalls++
                if (sheetCalls == 1) throw IllegalStateException("sheet transport crashed")
                ProviderResult.Success(sheet("200", "4"), at)
            },
            clock = { at }
        ).load("فولاد", requiredQuarters = 2)

        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(result).value
        assertEquals(2, history.reports.size)
        assertEquals(1, history.failedSheetCount)
        assertEquals("Codal statement sheet request failed", history.reports.first().sheetFailure)
        assertTrue(history.reports.last().financials != null)
    }


    @Test
    fun doesNotReuseOlderQuarterForLatestCanSlimWhenLatestSheetFails() {
        val rows = listOf(
            filing(1, "1403/06/31", "1403/07/20"),
            filing(2, "1403/09/30", "1403/10/20"),
            filing(3, "1403/12/30", "1404/01/20"),
            filing(4, "1404/03/31", "1404/04/20"),
            filing(5, "1404/06/31", "1404/07/20"),
            filing(6, "1404/09/30", "1404/10/20"),
            filing(7, "1404/12/29", "1405/01/20"),
            filing(8, "1405/03/31", "1405/04/20"),
            filing(9, "1405/06/31", "1405/07/20")
        )
        var sheetIndex = 0
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { url, _ ->
                    sheetIndex++
                    if (url.endsWith("LetterSerial=9")) {
                        ProviderResult.Failure(
                            ir.sarmayehyar.data.provider.ProviderFailure(
                                ir.sarmayehyar.data.provider.ProviderFailureKind.NETWORK,
                                "latest sheet unavailable", at, true
                            )
                        )
                    } else {
                        ProviderResult.Success(
                            sheet("100", if (url.endsWith("LetterSerial=4")) "1" else "2"),
                            at
                        )
                    }
                }
            ).loadEightQuarters("فولاد")
        ).value

        assertEquals(9, sheetIndex)
        assertEquals(FiscalQuarter(1405, 1), history.analysis.points.last().period)
        assertEquals(BigDecimal("1"), history.analysis.points.first {
            it.period == FiscalQuarter(1404, 1)
        }.standaloneEarningsPerShare)
        assertEquals(BigDecimal("2"), history.analysis.points.last().standaloneEarningsPerShare)
        assertNull(history.analysis.latestEpsYearOverYearGrowthPercent)
        assertNull(history.analysis.canSlimQuarterlyEpsGrowthPass)
        assertFalse(history.isComplete)
    }

    @Test
    fun selectsNewestPublishedFilingWhenCodalReturnsAmendmentsForSameQuarter() {
        val rows = listOf(
            filing(1, "1405/03/31", "1405/04/10"),
            filing(2, "1405/03/31", "1405/04/15"),
            filing(3, "1405/06/31", "1405/07/10"),
            filing(4, "1405/09/30", "1405/10/10")
        )
        val loadedUrls = mutableListOf<String>()
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { url, _ ->
                    loadedUrls += url
                    ProviderResult.Success(sheet("100", "2"), at)
                }
            ).load("فولاد", requiredQuarters = 2)
        ).value

        assertEquals(3, history.reports.size)
        assertEquals(2L, history.reports.first().filing.tracingNumber)
        assertTrue(loadedUrls.first().endsWith("LetterSerial=2"))
    }


    @Test
    fun scansRemainingSearchPagesForNewerAmendmentsAfterEnoughPeriodsAreFound() {
        val firstPageRows = listOf(
            filing(1, "1403/06/31", "1403/07/20"),
            filing(2, "1403/09/30", "1403/10/20"),
            filing(3, "1403/12/30", "1404/01/20"),
            filing(4, "1404/03/31", "1404/04/20"),
            filing(5, "1404/06/31", "1404/07/20"),
            filing(6, "1404/09/30", "1404/10/20"),
            filing(7, "1404/12/29", "1405/01/20"),
            filing(8, "1405/03/31", "1405/04/20"),
            filing(9, "1405/06/31", "1405/07/20")
        )
        val amendment = filing(10, "1405/06/31", "1405/08/01")
        val requestedPages = mutableListOf<Int>()
        val loadedUrls = mutableListOf<String>()
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider { query ->
                    requestedPages += query.page
                    ProviderResult.Success(
                        if (query.page == 1) page(1, 10, firstPageRows)
                        else page(2, 10, listOf(amendment)),
                        at
                    )
                },
                CodalStatementSheetLoader { url, _ ->
                    loadedUrls += url
                    ProviderResult.Success(sheet("100", "2"), at)
                }
            ).loadEightQuarters("فولاد")
        ).value

        assertEquals(listOf(1, 2), requestedPages)
        assertEquals(9, history.reports.size)
        assertEquals(10L, history.reports.last().filing.tracingNumber)
        assertTrue(loadedUrls.any { it.endsWith("LetterSerial=10") })
        assertFalse(loadedUrls.any { it.endsWith("LetterSerial=9") })
    }



    @Test
    fun doesNotMarkHistoryCompleteWhenSearchPageLimitLeavesResultsUnread() {
        val rows = listOf(
            filing(1, "1403/06/31", "1403/07/20"),
            filing(2, "1403/09/30", "1403/10/20"),
            filing(3, "1403/12/30", "1404/01/20"),
            filing(4, "1404/03/31", "1404/04/20"),
            filing(5, "1404/06/31", "1404/07/20"),
            filing(6, "1404/09/30", "1404/10/20"),
            filing(7, "1404/12/29", "1405/01/20"),
            filing(8, "1405/03/31", "1405/04/20"),
            filing(9, "1405/06/31", "1405/07/20")
        )
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider { query ->
                    ProviderResult.Success(page(query.page, 10, rows), at)
                },
                CodalStatementSheetLoader { _, _ -> ProviderResult.Success(sheet("100", "2"), at) },
                maxSearchPages = 1
            ).loadEightQuarters("فولاد")
        ).value

        assertEquals(1, history.searchPagesRead)
        assertEquals(10, history.searchTotal)
        assertTrue(history.searchError?.contains("page limit") == true)
        assertFalse(history.isComplete)
    }

    @Test
    fun validatesEsfand30AgainstJalaliLeapYears() {
        val rows = listOf(
            filing(1, "1405/12/28", "1406/01/10"),
            filing(2, "1404/12/29", "1405/01/10"),
            filing(3, "1403/12/30", "1404/01/10"),
            filing(4, "1404/12/30", "1405/01/11")
        )
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { _, _ ->
                    ProviderResult.Success(sheet("100", "2"), at)
                }
            ).load("فولاد", requiredQuarters = 2)
        ).value

        assertEquals(2, history.reports.size)
        assertEquals(listOf(FiscalQuarter(1403, 4), FiscalQuarter(1404, 4)), history.reports.map { it.period })
        assertFalse(history.reports.any { it.filing.tracingNumber == 1L || it.filing.tracingNumber == 4L })
    }

    @Test
    fun breaksSamePublicationDateAmendmentTieByHigherTracingNumber() {
        val rows = listOf(
            filing(11, "1405/03/31", "1405/04/15"),
            filing(12, "1405/03/31", "1405/04/15"),
            filing(13, "1405/06/31", "1405/07/10"),
            filing(14, "1405/09/30", "1405/10/10")
        )
        val loadedUrls = mutableListOf<String>()
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { url, _ ->
                    loadedUrls += url
                    ProviderResult.Success(sheet("100", "2"), at)
                }
            ).load("فولاد", requiredQuarters = 2)
        ).value

        assertEquals(12L, history.reports.first().filing.tracingNumber)
        assertTrue(loadedUrls.first().endsWith("LetterSerial=12"))
    }

    @Test
    fun mapsCumulativePeriodsAgainstIssuerFiscalYearInsteadOfCalendarMonth() {
        val rows = listOf(
            filing(1, "1404/06/31", "1404/07/20", symbol = "وثنو", durationMonths = 12),
            filing(2, "1404/09/30", "1404/10/20", symbol = "وثنو", durationMonths = 3),
            filing(3, "1404/12/29", "1405/01/20", symbol = "وثنو", durationMonths = 6),
            filing(4, "1405/03/31", "1405/04/20", symbol = "وثنو", durationMonths = 9),
            filing(5, "1405/06/31", "1405/07/20", symbol = "وثنو", durationMonths = 12)
        )
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { _, _ -> ProviderResult.Success(sheet("100", "2"), at) }
            ).load("وثنو", requiredQuarters = 4)
        ).value

        assertEquals(
            listOf(
                FiscalQuarter(1404, 4),
                FiscalQuarter(1405, 1),
                FiscalQuarter(1405, 2),
                FiscalQuarter(1405, 3),
                FiscalQuarter(1405, 4)
            ),
            history.reports.map { it.period }
        )
        assertTrue(history.hasRequestedConsecutivePeriods)
        assertEquals(FiscalQuarter(1405, 4), history.analysis.points.last().period)
    }

    @Test
    fun rejectsNonMonthEndDatesAndInconsistentFiscalAnchors() {
        val rows = listOf(
            filing(1, "1405/12/28", "1406/01/10", durationMonths = 12),
            filing(2, "1405/05/31", "1405/06/10", durationMonths = 3),
            filing(3, "1405/06/31", "1405/07/10", durationMonths = 6),
            filing(4, "1405/06/31", "1405/07/11", durationMonths = 6)
        )
        val history = assertIs<ProviderResult.Success<CodalQuarterlyFinancialHistory>>(
            CodalQuarterlyFinancialsClient(
                CodalDisclosureSearchPageProvider {
                    ProviderResult.Success(page(1, rows.size, rows), at)
                },
                CodalStatementSheetLoader { _, _ -> ProviderResult.Success(sheet("100", "2"), at) }
            ).load("فولاد", requiredQuarters = 2)
        ).value

        assertEquals(listOf(4L), history.reports.map { it.filing.tracingNumber })
        assertEquals(listOf(FiscalQuarter(1405, 2)), history.reports.map { it.period })
    }

}
