package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class CodalDisclosureSearchParserTest {
    private val at = Instant.parse("2026-12-22T10:00:00Z")

    @Test fun parsesLettersAndNormalizesPersianDateDigits() {
        val payload = """{
          "Total":1,"Page":1,"IsAttacker":false,"Letters":[{
            "TracingNo":1563609,"Symbol":"فولاد","Title":"صورت‌های مالی سالانه",
            "PublishDateTime":"۱۴۰۵/۰۴/۲۲ ۱۲:۲۶:۳۱","LetterType":6,"LetterCode":"ن-۱۰"
          }]
        }"""
        val result = assertIs<ProviderResult.Success<List<CodalDisclosureSummary>>>(
            CodalDisclosureSearchParser().parse(payload, at)
        )
        assertEquals(1, result.value.size)
        assertEquals(1563609L, result.value.single().tracingNumber)
        assertEquals("فولاد", result.value.single().symbol)
        assertEquals(CodalJalaliDate("1405/04/22"), result.value.single().publishedDate)
        assertEquals("۱۴۰۵/۰۴/۲۲ ۱۲:۲۶:۳۱", result.value.single().publishedDateTime)
        assertEquals(6, result.value.single().letterTypeCode)
    }

    @Test fun parsesWrappedCaseInsensitiveEnvelopeAndPreservesReportUrl() {
        val payload = """callback({"Data":{"letters":[{"tracingno":1563609,"symbol":"فولاد","lettertitle":"صورت مالی","sentdatetime":"۱۴۰۵/۰۴/۲۲ ۱۲:۲۶:۳۱","letterurl":"/Reports/Decision.aspx?LetterSerial=123","lettertype":6}],"total":1,"page":1}});"""
        val result = assertIs<ProviderResult.Success<List<CodalDisclosureSummary>>>(
            CodalDisclosureSearchParser().parse(payload, at)
        )
        assertEquals("/Reports/Decision.aspx?LetterSerial=123", result.value.single().url)
        assertEquals("فولاد", result.value.single().symbol)
    }

    @Test fun parsesAntiXssiPrefix() {
        val payload = """)]}',
          {"Total":1,"Page":1,"Letters":[{"TracingNo":1563609,"Symbol":"فولاد","Title":"گزارش","PublishDateTime":"1405/04/22"}]}
        """
        val result = assertIs<ProviderResult.Success<List<CodalDisclosureSummary>>>(
            CodalDisclosureSearchParser().parse(payload, at)
        )
        assertEquals(1, result.value.size)
    }

    @Test fun preservesPaginationMetadataWithoutAssumingPageSize() {
        val payload = """{"Total":41,"Page":2,"IsAttacker":false,"Letters":[
          {"TracingNo":1563609,"Symbol":"فولاد","Title":"گزارش دوم","PublishDateTime":"1405/04/22"}
        ]}"""
        val result = assertIs<ProviderResult.Success<CodalDisclosureSearchPage>>(
            CodalDisclosureSearchParser().parsePage(payload, at)
        )
        assertEquals(41, result.value.total)
        assertEquals(2, result.value.page)
        assertEquals(1, result.value.letters.size)
        assertEquals(false, result.value.isAttacker)
    }

    @Test fun validEmptySearchIsNotAnError() {
        val result = assertIs<ProviderResult.Success<CodalDisclosureSearchPage>>(
            CodalDisclosureSearchParser().parsePage("""{"Total":0,"Page":1,"Letters":[]}""", at)
        )
        assertEquals(emptyList(), result.value.letters)
        assertEquals(0, result.value.total)
    }

    @Test fun malformedRowsInvalidateWholePayloadInsteadOfBeingSilentlyDropped() {
        val result = assertIs<ProviderResult.Failure>(
            CodalDisclosureSearchParser().parse(
                """{"Total":1,"Page":1,"Letters":[{"TracingNo":0,"Symbol":"فولاد","Title":"x","PublishDateTime":"1405/01/01"}]}""",
                at
            )
        )
        assertEquals(false, result.error.retryable)
    }

    @Test fun missingPaginationMetadataIsRejected() {
        val result = assertIs<ProviderResult.Failure>(
            CodalDisclosureSearchParser().parsePage("""{"Letters":[]}""", at)
        )
        assertEquals(false, result.error.retryable)
    }
}
