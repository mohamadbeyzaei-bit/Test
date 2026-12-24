package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.InstrumentTradingCondition
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcTradingStatusProviderTest {
    private val now = Instant.parse("2026-12-22T10:00:00Z")
    private val code = InstrumentId("46348559193224090")

    private fun provider(payload: String, receivedAt: Instant = now, maxAgeSeconds: Long = 300): TsetmcTradingStatusProvider {
        val client = TsetmcRawClient(TsetmcHttpTransport {
            TsetmcHttpResponse(200, payload, receivedAt, "application/json")
        })
        return TsetmcTradingStatusProvider(client, now = { now }, maxAgeSeconds = maxAgeSeconds)
    }

    @Test
    fun `explicit halt is assessed even without last trade timestamp`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,
              "instrumentState":{"cEtaval":"IS","cEtavalTitle":"ممنوع-متوقف"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<InstrumentTradingAssessment>>(provider(payload).fetchTradingAssessment(code))
        assertEquals(InstrumentTradingCondition.HALTED, result.value.condition)
        assertEquals(null, result.value.evidenceTime)
        assertEquals(now, result.value.statusObservedAt)
    }

    @Test
    fun `zero trade count is no trades using receipt observation not fake event time`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,"zTotTran":0,
              "instrumentState":{"cEtaval":"A ","cEtavalTitle":"مجاز"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<InstrumentTradingAssessment>>(provider(payload).fetchTradingAssessment(code))
        assertEquals(InstrumentTradingCondition.NO_TRADES, result.value.condition)
        assertEquals(null, result.value.evidenceTime)
        assertEquals(now, result.value.activityObservedAt)
    }

    @Test
    fun `positive trade count is trading when observed freshly`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,"zTotTran":25,
              "instrumentState":{"cEtaval":"A ","cEtavalTitle":"مجاز"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<InstrumentTradingAssessment>>(provider(payload).fetchTradingAssessment(code))
        assertEquals(InstrumentTradingCondition.TRADING, result.value.condition)
    }

    @Test
    fun `stale halt observation is not reported as current halt`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,
              "instrumentState":{"cEtaval":"IS","cEtavalTitle":"ممنوع-متوقف"}
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<InstrumentTradingAssessment>>(
            provider(payload, receivedAt = now.minusSeconds(301)).fetchTradingAssessment(code)
        )
        assertEquals(InstrumentTradingCondition.STALE, result.value.condition)
    }

    @Test
    fun `unknown state without activity remains explicitly unknown`() {
        val payload = """
            {"closingPriceInfo":{"insCode":"46348559193224090","pClosing":3150}}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<InstrumentTradingAssessment>>(provider(payload).fetchTradingAssessment(code))
        assertEquals(InstrumentTradingCondition.INACTIVE_OR_UNKNOWN, result.value.condition)
    }

    @Test
    fun `rejects invalid instrument id without transport call`() {
        var calls = 0
        val client = TsetmcRawClient(TsetmcHttpTransport {
            calls++
            TsetmcHttpResponse(200, "{}", now)
        })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcTradingStatusProvider(client, now = { now })
                .fetchTradingAssessment(InstrumentId("instrument-1"))
        )
        assertEquals(0, calls)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects partial last trade timestamp`() {
        val payload = """
            {"closingPriceInfo":{
              "insCode":"46348559193224090","pClosing":3150,"finalLastDate":20261222
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(provider(payload).fetchTradingAssessment(code))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
