package ir.sarmayehyar.data.tsetmc

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TsetmcEndpointsTest {
    private val code = TsetmcInsCode("12345678901234567")
    private val base = "https://cdn.tsetmc.com/api/"

    @Test
    fun `search encodes Persian query as a path segment`() {
        assertEquals(
            base + "Instrument/GetInstrumentSearch/%D8%AE%D9%88%D8%AF%D8%B1%D9%88",
            TsetmcEndpoints.instrumentSearch("خودرو")
        )
    }

    @Test
    fun `rejects blank search query`() {
        assertFailsWith<IllegalArgumentException> {
            TsetmcEndpoints.instrumentSearch("  ")
        }
    }

    @Test
    fun `rejects malformed instrument code`() {
        assertFailsWith<IllegalArgumentException> {
            TsetmcInsCode("12A45")
        }
        assertFailsWith<IllegalArgumentException> {
            TsetmcInsCode("12345")
        }
    }

    @Test
    fun `builds instrument info endpoint`() {
        assertEquals(
            base + "Instrument/GetInstrumentInfo/12345678901234567",
            TsetmcEndpoints.instrumentInfo(code)
        )
    }

    @Test
    fun `builds instrument identity endpoint`() {
        assertEquals(
            base + "Instrument/GetInstrumentIdentity/12345678901234567",
            TsetmcEndpoints.instrumentIdentity(code)
        )
    }

    @Test
    fun `builds daily chart endpoint`() {
        assertEquals(
            base + "ClosingPrice/GetChartData/12345678901234567/D",
            TsetmcEndpoints.dailyChart(code)
        )
    }

    @Test
    fun `builds daily closing price list endpoint`() {
        assertEquals(
            base + "ClosingPrice/GetClosingPriceDailyList/12345678901234567/0",
            TsetmcEndpoints.dailyClosingPrices(code)
        )
    }

    @Test
    fun `rejects negative daily closing price count`() {
        assertFailsWith<IllegalArgumentException> {
            TsetmcEndpoints.dailyClosingPrices(code, -1)
        }
    }

    @Test
    fun `builds client type endpoint`() {
        assertEquals(
            base + "ClientType/GetClientType/12345678901234567/1/0",
            TsetmcEndpoints.clientType(code)
        )
    }

    @Test
    fun `builds client type history endpoint`() {
        assertEquals(
            base + "ClientType/GetClientTypeHistory/12345678901234567",
            TsetmcEndpoints.clientTypeHistory(code)
        )
    }

    @Test
    fun `builds best limits endpoint`() {
        assertEquals(
            base + "BestLimits/12345678901234567",
            TsetmcEndpoints.bestLimits(code)
        )
    }

    @Test
    fun `builds instrument state endpoint with Gregorian date`() {
        assertEquals(
            base + "MarketData/GetInstrumentState/12345678901234567/20261222",
            TsetmcEndpoints.instrumentState(code, LocalDate.parse("2026-12-22"))
        )
    }
    @Test
    fun `builds detailed dated trade history endpoint by default`() {
        assertEquals(
            base + "Trade/GetTradeHistory/12345678901234567/20261223/false",
            TsetmcEndpoints.tradeHistory(code, LocalDate.parse("2026-12-23"))
        )
    }

    @Test
    fun `supports explicitly summarized trade history endpoint`() {
        assertEquals(
            base + "Trade/GetTradeHistory/12345678901234567/20261223/true",
            TsetmcEndpoints.tradeHistory(code, LocalDate.parse("2026-12-23"), summarize = true)
        )
    }

}
