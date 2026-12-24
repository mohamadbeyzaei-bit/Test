package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class CodalReferenceDataClientTest {
    private val at = Instant.parse("2026-12-24T10:00:00Z")

    @Test fun parsesCompanyCatalogAndNormalizesCommonFields() {
        val client = CodalReferenceDataClient(CodalRawClient(
            CodalHttpTransport { _, _ ->
                CodalHttpResponse(200, """[{"Symbol":"فولاد","CompanyName":"فولاد مبارکه اصفهان","ISIC":"271010","CompanyId":12}]""", at, "application/json")
            }, minRequestIntervalMillis = 0
        ))
        val result = assertIs<ProviderResult.Success<List<CodalReferenceEntry>>>(client.companies())
        assertEquals("فولاد مبارکه اصفهان", result.value.single().name)
        assertEquals("فولاد", result.value.single().symbol)
        assertEquals("271010", result.value.single().industryCode)
    }

    @Test fun parsesWrappedCatalogRows() {
        val client = CodalReferenceDataClient(CodalRawClient(
            CodalHttpTransport { _, _ ->
                CodalHttpResponse(200, """{"Data":[{"CategoryId":6,"CategoryName":"صورت‌های مالی"}]}""", at, "application/json")
            }, minRequestIntervalMillis = 0
        ))
        val result = assertIs<ProviderResult.Success<List<CodalReferenceEntry>>>(client.categories())
        assertEquals("6", result.value.single().code)
        assertEquals("صورت‌های مالی", result.value.single().name)
    }

    @Test fun parsesPersianFinancialYearsAndEncodesSymbol() {
        var requested = ""
        val client = CodalReferenceDataClient(CodalRawClient(
            CodalHttpTransport { url, _ ->
                requested = url
                CodalHttpResponse(200, """["۱۴۰۵/۱۲/۲۹","1404/12/29"]""", at, "application/json")
            }, minRequestIntervalMillis = 0
        ))
        val result = assertIs<ProviderResult.Success<List<CodalJalaliDate>>>(client.financialYears(" فولاد "))
        assertEquals(listOf(CodalJalaliDate("1405/12/29"), CodalJalaliDate("1404/12/29")), result.value)
        kotlin.test.assertTrue(requested.endsWith("Symbol=%D9%81%D9%88%D9%84%D8%A7%D8%AF"))
    }

    @Test fun rejectsMalformedReferencePayloadAndBlankFinancialYearSymbol() {
        val client = CodalReferenceDataClient(CodalRawClient(
            CodalHttpTransport { _, _ -> CodalHttpResponse(200, """[{"Symbol":"فولاد"}]""", at, "application/json") },
            minRequestIntervalMillis = 0
        ))
        assertIs<ProviderResult.Failure>(client.companies())
        assertIs<ProviderResult.Failure>(client.financialYears(" "))
    }
}
