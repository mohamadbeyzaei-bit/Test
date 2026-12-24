package ir.sarmayehyar.data.codal

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class CodalSearchUrlTest {
    @Test fun buildsEncodedSearchUrlAndOptionalFilters() {
        val url = CodalSearchUrl.build(
            CodalDisclosureSearchQuery(
                symbol = " فولاد ",
                page = 2,
                letterTypeCode = 6,
                fromDate = CodalJalaliDate("1405/01/01"),
                throughDate = CodalJalaliDate("1405/06/31"),
                includeChildren = false
            )
        )
        // Query normalization trims surrounding whitespace before URL encoding.
        assertContains(url, "Symbol=%D9%81%D9%88%D9%84%D8%A7%D8%AF")
        assertContains(url, "PageNumber=2")
        assertContains(url, "LetterType=6")
        assertContains(url, "FromDate=1405%2F01%2F01")
        assertContains(url, "ToDate=1405%2F06%2F31")
        assertContains(url, "Childs=false")
    }

    @Test fun omitsUnspecifiedFilters() {
        val url = CodalSearchUrl.build(CodalDisclosureSearchQuery("فولاد"))
        assertFalse(url.contains("LetterType="))
        assertFalse(url.contains("FromDate="))
    }
}
