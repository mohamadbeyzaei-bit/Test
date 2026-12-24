package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant

/**
 * Codal's public pages use Jalali dates. Keep them as validated, zero-padded
 * strings until a single, tested Jalali calendar implementation is selected.
 */
@JvmInline
value class CodalJalaliDate(val value: String) : Comparable<CodalJalaliDate> {
    init {
        require(Regex("""^\d{4}/\d{2}/\d{2}$""").matches(value)) {
            "Codal date must use zero-padded YYYY/MM/DD"
        }
        val month = value.substring(5, 7).toInt()
        val day = value.substring(8, 10).toInt()
        require(month in 1..12) { "Codal month must be between 01 and 12" }
        val maximumDay = if (month <= 6) 31 else 30
        require(day in 1..maximumDay) { "Codal day is outside the month" }
    }

    override fun compareTo(other: CodalJalaliDate): Int = value.compareTo(other.value)
}

data class CodalDisclosureSearchQuery(
    val symbol: String,
    val page: Int = 1,
    val letterTypeCode: Int? = null,
    val fromDate: CodalJalaliDate? = null,
    val throughDate: CodalJalaliDate? = null,
    val includeChildren: Boolean? = null
) {
    init {
        require(symbol.isNotBlank()) { "Codal symbol must not be blank" }
        require(page >= 1) { "Codal page must be positive" }
        require(letterTypeCode == null || letterTypeCode > 0) {
            "Codal letter type code must be positive"
        }
        require(fromDate == null || throughDate == null || throughDate >= fromDate) {
            "Codal date range is reversed"
        }
    }

    val normalizedSymbol: String get() = symbol.trim()
}

data class CodalDisclosureSummary(
    val tracingNumber: Long,
    val symbol: String,
    val title: String,
    val publishedDate: CodalJalaliDate,
    val letterTypeCode: Int?,
    val url: String? = null,
    val publishedDateTime: String? = null
) {
    init {
        require(tracingNumber > 0) { "Codal tracing number must be positive" }
        require(symbol.isNotBlank()) { "Codal symbol must not be blank" }
        require(title.isNotBlank()) { "Codal disclosure title must not be blank" }
        require(letterTypeCode == null || letterTypeCode > 0) {
            "Codal letter type code must be positive"
        }
    }
}

/**
 * Codal v2/q reports Total and Page, but no PageSize or TotalPages field.
 * The controller derives continuation from the number of records actually
 * received across pages rather than assuming a fixed page size.
 */
data class CodalDisclosureSearchPage(
    val total: Int,
    val page: Int,
    val letters: List<CodalDisclosureSummary>,
    val isAttacker: Boolean? = null
) {
    init {
        require(total >= 0) { "Codal total must not be negative" }
        require(page >= 1) { "Codal page must be positive" }
    }
}

fun interface CodalDisclosureSearchProvider {
    fun search(query: CodalDisclosureSearchQuery): ProviderResult<List<CodalDisclosureSummary>>
}

fun interface CodalDisclosureSearchPageProvider {
    fun searchPage(query: CodalDisclosureSearchQuery): ProviderResult<CodalDisclosureSearchPage>
}

data class CodalProviderCapabilities(
    val searchAvailable: Boolean,
    val filingReadAvailable: Boolean,
    val lastSuccessfulCheck: Instant?,
    val unavailableReason: String? = null
) {
    init {
        require(searchAvailable || !unavailableReason.isNullOrBlank()) {
            "Unavailable Codal capabilities must include a reason"
        }
    }
}
