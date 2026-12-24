package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OrderBookReconstructorTest {
    private val reducer = OrderBookReconstructor()
    private val t0 = Instant.parse("2026-12-22T10:00:00Z")

    private fun level(price: String, volume: String = "100", count: Long? = 2) =
        OrderBookLevel(BigDecimal(price), BigDecimal(volume), count)

    private fun snapshot(sequence: Long = 10, bids: List<OrderBookLevel> = listOf(level("99")),
                         asks: List<OrderBookLevel> = listOf(level("101"))) =
        SequencedOrderBookEvent.Snapshot(sequence, t0, bids, asks)

    @Test
    fun `requires a snapshot before accepting deltas`() {
        val state = reducer.apply(event = SequencedOrderBookEvent.Delta(1, t0, emptyList()))
        assertEquals(OrderBookStatus.INCOMPLETE, state.status)
        assertTrue(state.bids.isEmpty())
        assertNotNull(state.reason)
    }

    @Test
    fun `accepts snapshot and orders both sides correctly`() {
        val state = reducer.apply(event = snapshot(
            bids = listOf(level("98"), level("99")),
            asks = listOf(level("102"), level("101"))
        ))
        assertEquals(OrderBookStatus.COMPLETE, state.status)
        assertEquals(listOf("99", "98"), state.bids.map { it.price.toPlainString() })
        assertEquals(listOf("101", "102"), state.asks.map { it.price.toPlainString() })
        assertEquals(10L, state.lastSequence)
    }

    @Test
    fun `applies consecutive delta upsert and removal`() {
        val baseline = reducer.apply(event = snapshot())
        val delta = SequencedOrderBookEvent.Delta(
            11, t0.plusSeconds(1),
            listOf(
                OrderBookChange(OrderBookSide.BID, OrderBookChangeAction.UPSERT,
                    BigDecimal("100"), level("100", "250")),
                OrderBookChange(OrderBookSide.ASK, OrderBookChangeAction.REMOVE,
                    BigDecimal("101"))
            )
        )
        val state = reducer.apply(baseline, delta)
        assertEquals(OrderBookStatus.COMPLETE, state.status)
        assertEquals("100", state.bids.first().price.toPlainString())
        assertTrue(state.asks.isEmpty())
        assertEquals(11L, state.lastSequence)
    }

    @Test
    fun `matches decimal prices numerically when applying changes`() {
        val baseline = reducer.apply(event = snapshot(
            bids = listOf(level("99.00")), asks = listOf(level("101.00"))
        ))
        val state = reducer.apply(baseline, SequencedOrderBookEvent.Delta(
            11, t0.plusSeconds(1),
            listOf(OrderBookChange(OrderBookSide.BID, OrderBookChangeAction.UPSERT,
                BigDecimal("99"), level("99", "300")))
        ))
        assertEquals(1, state.bids.size)
        assertEquals(BigDecimal("300"), state.bids.single().volume)
    }

    @Test
    fun `invalidates book on sequence gap and hides all depth`() {
        val baseline = reducer.apply(event = snapshot())
        val state = reducer.apply(baseline,
            SequencedOrderBookEvent.Delta(12, t0.plusSeconds(2), emptyList()))
        assertEquals(OrderBookStatus.INCOMPLETE, state.status)
        assertTrue(state.topBids().isEmpty())
        assertTrue(state.topAsks().isEmpty())
    }

    @Test
    fun `invalidates duplicate and out of order sequence`() {
        val baseline = reducer.apply(event = snapshot())
        val duplicate = reducer.apply(baseline,
            SequencedOrderBookEvent.Delta(10, t0.plusSeconds(1), emptyList()))
        assertEquals(OrderBookStatus.INCOMPLETE, duplicate.status)
        val outOfOrder = reducer.apply(baseline,
            SequencedOrderBookEvent.Delta(9, t0.plusSeconds(1), emptyList()))
        assertEquals(OrderBookStatus.INCOMPLETE, outOfOrder.status)
    }

    @Test
    fun `requires a new snapshot after invalidation`() {
        val baseline = reducer.apply(event = snapshot())
        val broken = reducer.apply(baseline,
            SequencedOrderBookEvent.Delta(13, t0.plusSeconds(1), emptyList()))
        val stillBroken = reducer.apply(broken,
            SequencedOrderBookEvent.Delta(14, t0.plusSeconds(2), emptyList()))
        assertEquals(OrderBookStatus.INCOMPLETE, stillBroken.status)
        val recovered = reducer.apply(stillBroken, snapshot(20))
        assertEquals(OrderBookStatus.COMPLETE, recovered.status)
    }

    @Test
    fun `rejects crossed and locked books`() {
        val crossed = reducer.apply(event = snapshot(
            bids = listOf(level("101")), asks = listOf(level("101"))
        ))
        assertEquals(OrderBookStatus.INVALID, crossed.status)
        assertFalse(crossed.reason.isNullOrBlank())
    }

    @Test
    fun `invalidates a delta that crosses the spread`() {
        val baseline = reducer.apply(event = snapshot())
        val crossed = reducer.apply(baseline, SequencedOrderBookEvent.Delta(
            11, t0.plusSeconds(1),
            listOf(OrderBookChange(OrderBookSide.BID, OrderBookChangeAction.UPSERT,
                BigDecimal("101"), level("101")))
        ))
        assertEquals(OrderBookStatus.INVALID, crossed.status)
        assertTrue(crossed.bids.isEmpty())
    }

    @Test
    fun `rejects duplicate prices in snapshot`() {
        val state = reducer.apply(event = snapshot(
            bids = listOf(level("99"), level("99.0"))
        ))
        assertEquals(OrderBookStatus.INVALID, state.status)
    }

    @Test
    fun `does not accept an older snapshot as a resync`() {
        val baseline = reducer.apply(event = snapshot(10))
        val older = reducer.apply(baseline, snapshot(9))
        assertEquals(OrderBookStatus.INVALID, older.status)
        assertTrue(older.bids.isEmpty())
    }
}
