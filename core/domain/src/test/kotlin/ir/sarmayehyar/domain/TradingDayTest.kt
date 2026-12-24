package ir.sarmayehyar.domain

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFailsWith

class TradingDayTest {
    private val date = LocalDate.parse("2026-12-22")
    private val open = Instant.parse("2026-12-22T06:30:00Z")
    private val close = Instant.parse("2026-12-22T10:00:00Z")

    @Test
    fun `accepts a trading day with ordered sessions`() {
        val day = TradingDay(
            market = "TSE",
            date = date,
            isTradingDay = true,
            sessions = listOf(
                TradingSession(open, close),
                TradingSession(close.plusSeconds(1800), close.plusSeconds(3600))
            ),
            source = "calendar-fixture"
        )
        assertEquals(2, day.sessions.size)
    }

    @Test
    fun `accepts a closed day only with an explicit reason`() {
        val day = TradingDay(
            market = "TSE",
            date = date,
            isTradingDay = false,
            sessions = emptyList(),
            reason = "Official holiday",
            source = "calendar-fixture"
        )
        assertNull(day.sessionAt(open))
    }

    @Test
    fun `rejects a closed day without reason`() {
        assertFailsWith<IllegalArgumentException> {
            TradingDay("TSE", date, false, emptyList(), source = "fixture")
        }
    }

    @Test
    fun `rejects trading day without sessions`() {
        assertFailsWith<IllegalArgumentException> {
            TradingDay("TSE", date, true, emptyList(), source = "fixture")
        }
    }

    @Test
    fun `rejects overlapping or unordered sessions`() {
        assertFailsWith<IllegalArgumentException> {
            TradingDay(
                "TSE", date, true,
                listOf(
                    TradingSession(open, close),
                    TradingSession(close.minusSeconds(1), close.plusSeconds(100))
                ),
                source = "fixture"
            )
        }
    }

    @Test
    fun `session includes opening instant and excludes closing instant`() {
        val session = TradingSession(open, close)
        assertEquals(true, session.contains(open))
        assertEquals(false, session.contains(close))
    }

    @Test
    fun `rejects zero duration session`() {
        assertFailsWith<IllegalArgumentException> {
            TradingSession(open, open)
        }
    }
}
