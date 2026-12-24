package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BacktestEngineTest {
    private val instrument = InstrumentId("TEST-INS")
    private val start = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun signalsExecuteOnlyAtTheNextOpenAndIncludeBothSidesOfFees() {
        val bars = listOf(
            bar(0, "100", "100"),
            bar(1, "110", "115"),
            bar(2, "120", "120")
        )
        val seenHistorySizes = mutableListOf<Int>()
        val strategy = BacktestStrategy { history ->
            seenHistorySizes += history.size
            when (history.size) {
                1 -> BacktestSignal.BUY
                2 -> BacktestSignal.SELL
                else -> BacktestSignal.HOLD
            }
        }
        val result = BacktestEngine(
            BigDecimal("1000"),
            BacktestCostModel(
                buyFeeRate = BigDecimal("0.01"),
                sellFeeRate = BigDecimal("0.01")
            )
        ).run(bars, strategy)

        assertEquals(listOf(1, 2), seenHistorySizes)
        assertEquals(1, result.trades.size)
        val trade = result.trades.single()
        assertEquals(start.plusSeconds(86_400), trade.entryTime)
        assertEquals(start.plusSeconds(172_800), trade.exitTime)
        assertEquals(9L, trade.quantity)
        assertEquals(BigDecimal("110"), trade.entryPrice)
        assertEquals(BigDecimal("120"), trade.exitPrice)
        assertEquals(BigDecimal("90"), trade.grossProfit)
        assertEquals(BigDecimal("69.30"), trade.netProfit)
        assertEquals(BigDecimal("1069.30"), result.finalEquity)
        assertNull(result.openPosition)
    }

    @Test
    fun suspendedOrPriceLimitBlockedOrdersAreNotFilled() {
        val bars = listOf(
            bar(0, "100", "100"),
            BacktestBar(
                candle = candle(1, "110", "110"),
                canBuy = false
            ),
            BacktestBar(
                candle = candle(2, "120", "120"),
                upperPriceLimit = BigDecimal("119")
            )
        )
        val result = BacktestEngine(
            BigDecimal("1000"),
            BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO)
        ).run(bars, BacktestStrategy { BacktestSignal.BUY })

        assertEquals(2, result.skippedOrders)
        assertTrue(result.trades.isEmpty())
        assertNull(result.openPosition)
        assertEquals(BigDecimal("1000"), result.finalEquity)
    }

    @Test
    fun openPositionIsMarkedToMarketAndNotInventedAsAClosedTrade() {
        val bars = listOf(bar(0, "100", "100"), bar(1, "100", "120"))
        val result = BacktestEngine(
            BigDecimal("1000"),
            BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO)
        ).run(bars, BacktestStrategy { history ->
            if (history.size == 1) BacktestSignal.BUY else BacktestSignal.HOLD
        })

        assertTrue(result.trades.isEmpty())
        assertNotNull(result.openPosition)
        assertEquals(BigDecimal("1200"), result.finalEquity)
        assertEquals(BigDecimal("20.000000000000"), result.totalReturnPercent)
    }

    @Test
    fun zeroVolumeBarCannotFillAnOrder() {
        val zeroVolume = BacktestBar(candle(1, "100", "100").copy(volume = 0L))
        val result = BacktestEngine(
            BigDecimal("1000"),
            BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO)
        ).run(listOf(bar(0, "100", "100"), zeroVolume), BacktestStrategy { BacktestSignal.BUY })

        assertEquals(1, result.skippedOrders)
        assertNull(result.openPosition)
        assertEquals(BigDecimal("1000"), result.finalEquity)
    }

    @Test
    fun mixedInstrumentsAreRejected() {
        val bars = listOf(
            BacktestBar(candle(0, "100", "100")),
            BacktestBar(candle(1, "100", "100").copy(instrumentId = InstrumentId("OTHER")))
        )
        assertFailsWith<IllegalArgumentException> {
            BacktestEngine(BigDecimal("1000"), BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO))
                .run(bars, BacktestStrategy { BacktestSignal.HOLD })
        }
    }

    @Test
    fun overlappingBarsAreRejected() {
        val first = candle(0, "100", "100")
        val second = candle(1, "100", "100").copy(openTime = first.openTime.plusSeconds(1))
        assertFailsWith<IllegalArgumentException> {
            BacktestEngine(BigDecimal("1000"), BacktestCostModel(BigDecimal.ZERO, BigDecimal.ZERO))
                .run(listOf(BacktestBar(first), BacktestBar(second)), BacktestStrategy { BacktestSignal.HOLD })
        }
    }

    private fun bar(index: Long, open: String, close: String) =
        BacktestBar(candle(index, open, close))

    private fun candle(index: Long, open: String, close: String): MarketCandle {
        val openTime = start.plusSeconds(index * 86_400)
        val closeTime = openTime.plusSeconds(86_400)
        val openPrice = BigDecimal(open)
        val closePrice = BigDecimal(close)
        return MarketCandle(
            instrumentId = instrument,
            interval = CandleInterval.ONE_DAY,
            openTime = openTime,
            closeTime = closeTime,
            open = openPrice,
            high = maxOf(openPrice, closePrice),
            low = minOf(openPrice, closePrice),
            close = closePrice,
            volume = 10_000,
            source = "fixture"
        )
    }
}
