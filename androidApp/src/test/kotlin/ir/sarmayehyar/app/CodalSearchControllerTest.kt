package ir.sarmayehyar.app

import ir.sarmayehyar.data.codal.CodalDisclosureSearchPage
import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.codal.CodalDisclosureSummary
import ir.sarmayehyar.data.codal.CodalJalaliDate
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodalSearchControllerTest {
    private class FakeGateway : CodalSearchGateway {
        val pending = mutableListOf<Pair<CodalDisclosureSearchQuery, (ProviderResult<CodalDisclosureSearchPage>) -> Unit>>()
        override fun searchPage(query: CodalDisclosureSearchQuery, callback: (ProviderResult<CodalDisclosureSearchPage>) -> Unit) {
            pending += query to callback
        }
    }

    private fun filing(id: Long, symbol: String = "فولاد") = CodalDisclosureSummary(
        tracingNumber = id, symbol = symbol, title = "گزارش $id",
        publishedDate = CodalJalaliDate("1405/04/22"), letterTypeCode = 6
    )
    private fun page(number: Int, total: Int, vararg rows: CodalDisclosureSummary) =
        CodalDisclosureSearchPage(total, number, rows.toList())

    @Test fun newerSearchCannotBeOverwrittenByOlderResponse() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        controller.search("فملی")
        gateway.pending[0].second(ProviderResult.Success(page(1, 1, filing(1)), Instant.EPOCH))
        assertTrue(state.loading)
        gateway.pending[1].second(ProviderResult.Success(page(1, 1, filing(2, "فملی")), Instant.EPOCH))
        assertEquals("فملی", state.rows.single().symbol)
    }

    @Test fun responsePageMustMatchRequestedPageAndPreservesExistingRows() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 3, filing(1)), Instant.EPOCH))
        controller.loadNextPage()
        assertEquals(2, gateway.pending[1].first.page)
        gateway.pending[1].second(ProviderResult.Success(page(3, 3, filing(2)), Instant.EPOCH))
        assertEquals(listOf(1L), state.rows.map { it.tracingNumber })
        assertEquals(1, state.page)
        assertFalse(state.loadingMore)
        assertEquals("شماره صفحه پاسخ کدال با درخواست مطابقت ندارد", state.error)
        assertTrue(state.hasNextPage)
    }

    @Test fun nextPageAppendsRowsAndRequestsIncrementedPage() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        assertEquals(1, gateway.pending[0].first.page)
        gateway.pending[0].second(ProviderResult.Success(page(1, 41, filing(1), filing(2)), Instant.EPOCH))
        assertTrue(state.hasNextPage)
        controller.loadNextPage()
        assertEquals(2, gateway.pending[1].first.page)
        assertTrue(state.loadingMore)
        gateway.pending[1].second(ProviderResult.Success(page(2, 41, filing(3), filing(4)), Instant.EPOCH))
        assertEquals(listOf(1L, 2L, 3L, 4L), state.rows.map { it.tracingNumber })
        assertEquals(2, state.page)
        assertFalse(state.loadingMore)
    }

    @Test fun continuationUsesActualReceivedCountsAndHandlesShortFinalPage() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 5, filing(1), filing(2), filing(3)), Instant.EPOCH))
        assertTrue(state.hasNextPage)
        assertEquals(3, state.receivedCount)
        controller.loadNextPage()
        gateway.pending[1].second(ProviderResult.Success(page(2, 5, filing(4), filing(5)), Instant.EPOCH))
        assertFalse(state.hasNextPage)
        assertEquals(5, state.receivedCount)
    }

    @Test fun emptyPageStopsContinuationEvenWhenTotalClaimsMore() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 100, filing(1)), Instant.EPOCH))
        assertTrue(state.hasNextPage)
        controller.loadNextPage()
        gateway.pending[1].second(ProviderResult.Success(page(2, 100), Instant.EPOCH))
        assertFalse(state.hasNextPage)
        assertEquals(1, state.receivedCount)
    }

    @Test fun duplicateRowsAcrossPagesDoNotPrematurelyEndPagination() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 3, filing(1), filing(2)), Instant.EPOCH))
        assertEquals(2, state.receivedCount)
        assertTrue(state.hasNextPage)

        controller.loadNextPage()
        gateway.pending[1].second(ProviderResult.Success(page(2, 3, filing(2)), Instant.EPOCH))
        assertEquals(2, state.rows.size)
        assertEquals(2, state.receivedCount)
        assertTrue(state.hasNextPage)

        controller.loadNextPage()
        gateway.pending[2].second(ProviderResult.Success(page(3, 3, filing(3)), Instant.EPOCH))
        assertEquals(listOf(1L, 2L, 3L), state.rows.map { it.tracingNumber })
        assertEquals(3, state.receivedCount)
        assertFalse(state.hasNextPage)
    }

    @Test fun duplicateTracingNumbersAreDeduplicated() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 41, filing(1)), Instant.EPOCH))
        controller.loadNextPage()
        gateway.pending[1].second(ProviderResult.Success(page(2, 41, filing(1), filing(2)), Instant.EPOCH))
        assertEquals(listOf(1L, 2L), state.rows.map { it.tracingNumber })
    }

    @Test fun failedNextPagePreservesRowsAndCanBeRetried() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 41, filing(1)), Instant.EPOCH))
        controller.loadNextPage()
        gateway.pending[1].second(ProviderResult.Failure(
            ProviderFailure(ProviderFailureKind.NETWORK, "شبکه قطع شد", Instant.EPOCH, true)
        ))
        assertEquals(1, state.rows.size)
        assertEquals(1, state.page)
        assertFalse(state.loadingMore)
        assertEquals("شبکه قطع شد", state.error)
        controller.loadNextPage()
        assertEquals(3, gateway.pending.size)
        assertEquals(2, gateway.pending[2].first.page)
    }

    @Test fun blocksDuplicateConcurrentAndBeyondLastPageRequests() {
        val gateway = FakeGateway()
        val controller = CodalSearchController(gateway) {}
        controller.search("فولاد")
        controller.loadNextPage()
        assertEquals(1, gateway.pending.size)
        gateway.pending[0].second(ProviderResult.Success(page(1, 1, filing(1)), Instant.EPOCH))
        controller.loadNextPage()
        assertEquals(1, gateway.pending.size)
    }

    @Test fun invalidateAndDisposeDiscardPendingResponses() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        controller.invalidate()
        gateway.pending[0].second(ProviderResult.Success(page(1, 1, filing(1)), Instant.EPOCH))
        assertTrue(state.rows.isEmpty())
        controller.search("فولاد")
        controller.dispose()
        val before = state
        gateway.pending[1].second(ProviderResult.Success(page(1, 1, filing(2)), Instant.EPOCH))
        assertEquals(before, state)
    }

    @Test fun synchronousGatewayFailureEndsLoadingAndCanBeRetried() {
        val gateway = object : CodalSearchGateway {
            override fun searchPage(
                query: CodalDisclosureSearchQuery,
                callback: (ProviderResult<CodalDisclosureSearchPage>) -> Unit
            ) {
                throw IllegalStateException("transport unavailable")
            }
        }
        var state = CodalSearchUiState()
        CodalSearchController(gateway) { state = it }.search("فولاد")
        assertFalse(state.loading)
        assertFalse(state.loadingMore)
        assertEquals("دریافت اطلاعات کدال ناموفق بود", state.error)
    }

    @Test fun repeatedGatewayCallbackIsAppliedOnlyOnce() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        CodalSearchController(gateway) { state = it }.search("فولاد")
        val response = ProviderResult.Success(page(1, 1, filing(1)), Instant.EPOCH)
        gateway.pending.single().second(response)
        val completed = state
        gateway.pending.single().second(ProviderResult.Success(page(1, 2, filing(2)), Instant.EPOCH))
        assertEquals(completed, state)
        assertEquals(listOf(1L), state.rows.map { it.tracingNumber })
    }

    @Test fun paginationStopsAtSafetyLimitWhenProviderRepeatsDuplicateRows() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        val controller = CodalSearchController(gateway) { state = it }
        controller.search("فولاد")
        gateway.pending[0].second(ProviderResult.Success(page(1, 1000, filing(1)), Instant.EPOCH))
        for (requestedPage in 2..100) {
            assertTrue(state.hasNextPage)
            controller.loadNextPage()
            assertEquals(requestedPage, gateway.pending.last().first.page)
            gateway.pending.last().second(
                ProviderResult.Success(page(requestedPage, 1000, filing(1)), Instant.EPOCH)
            )
        }
        assertFalse(state.hasNextPage)
        assertEquals(100, state.page)
        assertEquals(1, state.receivedCount)
    }

    @Test fun blankSymbolDoesNotCallGateway() {
        val gateway = FakeGateway()
        var state = CodalSearchUiState()
        CodalSearchController(gateway) { state = it }.search("  ")
        assertTrue(gateway.pending.isEmpty())
        assertEquals("نماد معتبر نیست", state.error)
    }
}
