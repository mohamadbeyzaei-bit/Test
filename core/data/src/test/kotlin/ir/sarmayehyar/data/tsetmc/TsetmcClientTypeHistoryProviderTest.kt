package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ClientTypeHistoryQuery
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith

class TsetmcClientTypeHistoryProviderTest {
    private val code = "46348559193224090"
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val row: (Int) -> String = { date -> """
        {"recDate": $date, "insCode": "$code",
         "buy_I_Volume": 1000, "buy_N_Volume": 500, "buy_I_Value": 120000, "buy_N_Value": 80000,
         "buy_I_Count": 20, "buy_N_Count": 4, "sell_I_Volume": 700, "sell_N_Volume": 900,
         "sell_I_Value": 70000, "sell_N_Value": 110000, "sell_I_Count": 12, "sell_N_Count": 6}
    """.trimIndent() }
    private val payload = """{"clientType":[${row(20261222)},${row(20261220)},${row(20261219)}]}"""
    private fun query(from: LocalDate = LocalDate.parse("2026-12-20"),
        through: LocalDate = LocalDate.parse("2026-12-22"), instrument: String = code) =
        ClientTypeHistoryQuery(InstrumentId(instrument), from, through)

    private fun provider(body: String = payload): TsetmcClientTypeHistoryProvider {
        val transport = TsetmcHttpTransport { url ->
            assertEquals(TsetmcEndpoints.clientTypeHistory(TsetmcInsCode(code)), url)
            TsetmcHttpResponse(200, body, receivedAt, "application/json")
        }
        return TsetmcClientTypeHistoryProvider(TsetmcRawClient(transport))
    }

    @Test fun `maps daily activity and signed net values`() {
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.data.provider.ClientTypeDailyActivity>>>(
            provider().fetchClientTypeHistory(query()))
        assertEquals(2, result.value.size)
        assertEquals(LocalDate.parse("2026-12-20"), result.value.first().tradingDate)
        assertEquals("50000", result.value.last().naturalNetValue.toPlainString())
        assertEquals("-30000", result.value.last().legalNetValue.toPlainString())
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test fun `rejects activity dated after response receipt day in Tehran`() {
        val result = assertIs<ProviderResult.Failure>(
            provider("""{"clientType":[${row(20261223)}]}""")
                .fetchClientTypeHistory(query()))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals("Client-type history contains a trading date later than its receipt date", result.error.message)
        assertEquals(receivedAt, result.error.occurredAt)
    }

    @Test fun `returns empty success when no rows are in range`() {
        val result = assertIs<ProviderResult.Success<List<ir.sarmayehyar.data.provider.ClientTypeDailyActivity>>>(
            provider().fetchClientTypeHistory(query(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-01-05"))))
        assertEquals(emptyList(), result.value)
    }

    @Test fun `query contract rejects reversed date range`() {
        assertFailsWith<IllegalArgumentException> {
            query(
                from = LocalDate.parse("2026-12-22"),
                through = LocalDate.parse("2026-12-20")
            )
        }
    }

    @Test fun `rejects invalid instrument before transport`() {
        var called = false
        val client = TsetmcRawClient(TsetmcHttpTransport { called = true; TsetmcHttpResponse(200, payload, receivedAt) })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcClientTypeHistoryProvider(client).fetchClientTypeHistory(query(instrument = "IRO1TEST0001")))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
        assertEquals(false, called)
    }

    @Test fun `propagates parser failure`() {
        val result = assertIs<ProviderResult.Failure>(provider("{}").fetchClientTypeHistory(query()))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test fun `propagates transport failure`() {
        val client = TsetmcRawClient(TsetmcHttpTransport { TsetmcHttpResponse(503, "unavailable", receivedAt) })
        val result = assertIs<ProviderResult.Failure>(
            TsetmcClientTypeHistoryProvider(client).fetchClientTypeHistory(query()))
        assertEquals(ProviderFailureKind.PROVIDER_UNAVAILABLE, result.error.kind)
    }
}
