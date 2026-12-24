package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CodalContractsTest {
    @Test
    fun `validates and orders zero padded Jalali dates lexically`() {
        val start = CodalJalaliDate("1405/01/09")
        val end = CodalJalaliDate("1405/02/01")
        assertEquals(true, end > start)
    }

    @Test
    fun `rejects malformed Jalali date representations`() {
        listOf("1405-01-01", "1405/1/01", "۱۴۰۵/۰۱/۰۱", "1405/13/01", "1405/01/32")
            .forEach { value ->
                assertFailsWith<IllegalArgumentException> { CodalJalaliDate(value) }
            }
        listOf("1405/07/31", "1405/08/31", "1405/12/31").forEach { value ->
            assertFailsWith<IllegalArgumentException> { CodalJalaliDate(value) }
        }
    }

    @Test
    fun `trims symbol without changing original query value`() {
        val query = CodalDisclosureSearchQuery(
            symbol = "  فولاد  ",
            page = 2,
            letterTypeCode = 6,
            fromDate = CodalJalaliDate("1405/01/01"),
            throughDate = CodalJalaliDate("1405/06/31")
        )
        assertEquals("فولاد", query.normalizedSymbol)
        assertEquals("  فولاد  ", query.symbol)
    }

    @Test
    fun `rejects blank symbols and invalid page or type`() {
        assertFailsWith<IllegalArgumentException> { CodalDisclosureSearchQuery("  ") }
        assertFailsWith<IllegalArgumentException> { CodalDisclosureSearchQuery("فولاد", page = 0) }
        assertFailsWith<IllegalArgumentException> {
            CodalDisclosureSearchQuery("فولاد", letterTypeCode = 0)
        }
    }

    @Test
    fun `rejects reversed date range`() {
        assertFailsWith<IllegalArgumentException> {
            CodalDisclosureSearchQuery(
                symbol = "فولاد",
                fromDate = CodalJalaliDate("1405/06/31"),
                throughDate = CodalJalaliDate("1405/01/01")
            )
        }
    }

    @Test
    fun `normalized filing metadata rejects incomplete identity`() {
        assertFailsWith<IllegalArgumentException> {
            CodalDisclosureSummary(
                tracingNumber = 0,
                symbol = "فولاد",
                title = "صورت‌های مالی",
                publishedDate = CodalJalaliDate("1405/07/01"),
                letterTypeCode = 6
            )
        }
        assertFailsWith<IllegalArgumentException> {
            CodalDisclosureSummary(
                tracingNumber = 123,
                symbol = "فولاد",
                title = " ",
                publishedDate = CodalJalaliDate("1405/07/01"),
                letterTypeCode = 6
            )
        }
    }

    @Test
    fun `provider result preserves explicit failures rather than empty success`() {
        val at = Instant.parse("2026-12-22T10:00:00Z")
        val result: ProviderResult<List<CodalDisclosureSummary>> = ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.PROVIDER_UNAVAILABLE,
                message = "Codal is not reachable from this network",
                occurredAt = at,
                retryable = true
            )
        )
        val failure = assertIs<ProviderResult.Failure>(result)
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, failure.error.kind)
    }

    @Test
    fun `unavailable capability requires an explanatory reason`() {
        assertFailsWith<IllegalArgumentException> {
            CodalProviderCapabilities(
                searchAvailable = false,
                filingReadAvailable = false,
                lastSuccessfulCheck = null
            )
        }
    }
}
