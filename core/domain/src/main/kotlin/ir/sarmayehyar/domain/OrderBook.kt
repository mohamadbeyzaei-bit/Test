package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant
import java.util.TreeMap

enum class OrderBookSide { BID, ASK }
enum class OrderBookChangeAction { UPSERT, REMOVE }
enum class OrderBookStatus { AWAITING_SNAPSHOT, COMPLETE, INCOMPLETE, INVALID }

data class OrderBookLevel(
    val price: BigDecimal,
    val volume: BigDecimal,
    val orderCount: Long?
) {
    init {
        require(price.signum() > 0) { "Order-book price must be positive" }
        require(volume.signum() >= 0) { "Order-book volume must not be negative" }
        require(orderCount == null || orderCount >= 0) { "Order count must not be negative" }
    }
}

data class OrderBookChange(
    val side: OrderBookSide,
    val action: OrderBookChangeAction,
    val price: BigDecimal,
    val level: OrderBookLevel? = null
) {
    init {
        require(price.signum() > 0) { "Changed price must be positive" }
        require((action == OrderBookChangeAction.UPSERT) == (level != null)) {
            "UPSERT requires a level and REMOVE must not carry one"
        }
        require(level == null || level.price.compareTo(price) == 0) {
            "Change price must match its level price"
        }
    }
}

/**
 * Events must carry a provider-verified monotonic sequence. The TSETMC
 * BestLimits parser currently does not expose such a sequence, so its raw
 * updates must not be adapted to these events without new verified evidence.
 */
sealed interface SequencedOrderBookEvent {
    val sequence: Long
    val eventTime: Instant

    data class Snapshot(
        override val sequence: Long,
        override val eventTime: Instant,
        val bids: List<OrderBookLevel>,
        val asks: List<OrderBookLevel>
    ) : SequencedOrderBookEvent {
        init { require(sequence >= 0) { "Sequence must not be negative" } }
    }

    data class Delta(
        override val sequence: Long,
        override val eventTime: Instant,
        val changes: List<OrderBookChange>
    ) : SequencedOrderBookEvent {
        init { require(sequence >= 0) { "Sequence must not be negative" } }
    }
}

data class ReconstructedOrderBook(
    val status: OrderBookStatus = OrderBookStatus.AWAITING_SNAPSHOT,
    val lastSequence: Long? = null,
    val eventTime: Instant? = null,
    val bids: List<OrderBookLevel> = emptyList(),
    val asks: List<OrderBookLevel> = emptyList(),
    val reason: String? = "A verified baseline snapshot is required"
) {
    init {
        require((status == OrderBookStatus.COMPLETE) == (lastSequence != null && eventTime != null)) {
            "Only a complete book may expose a current sequence and event time"
        }
        require(status == OrderBookStatus.COMPLETE || (bids.isEmpty() && asks.isEmpty())) {
            "Incomplete books must not expose potentially misleading depth"
        }
        require(status == OrderBookStatus.COMPLETE || !reason.isNullOrBlank()) {
            "Non-complete books must explain their state"
        }
    }

    fun topBids(depth: Int = 5): List<OrderBookLevel> {
        require(depth > 0) { "Depth must be positive" }
        return if (status == OrderBookStatus.COMPLETE) bids.take(depth) else emptyList()
    }

    fun topAsks(depth: Int = 5): List<OrderBookLevel> {
        require(depth > 0) { "Depth must be positive" }
        return if (status == OrderBookStatus.COMPLETE) asks.take(depth) else emptyList()
    }
}

/**
 * Deterministic sequence-aware reducer. Any duplicate, out-of-order event,
 * sequence gap, or invalid/crossed book invalidates visible depth until a new
 * snapshot is received. No sorting or timestamp inference repairs a gap.
 */
class OrderBookReconstructor {
    fun apply(
        current: ReconstructedOrderBook = ReconstructedOrderBook(),
        event: SequencedOrderBookEvent
    ): ReconstructedOrderBook = when (event) {
        is SequencedOrderBookEvent.Snapshot -> applySnapshot(current, event)
        is SequencedOrderBookEvent.Delta -> applyDelta(current, event)
    }

    private fun applySnapshot(
        current: ReconstructedOrderBook,
        snapshot: SequencedOrderBookEvent.Snapshot
    ): ReconstructedOrderBook {
        if (current.lastSequence != null && snapshot.sequence < current.lastSequence) {
            return invalid("Snapshot sequence moved backwards")
        }
        if (current.eventTime != null && snapshot.eventTime.isBefore(current.eventTime)) {
            return invalid("Snapshot event time moved backwards")
        }
        if (hasDuplicatePrices(snapshot.bids) || hasDuplicatePrices(snapshot.asks)) {
            return invalid("Snapshot contains duplicate prices on one side")
        }
        val bids = snapshot.bids.sortedByDescending { it.price }
        val asks = snapshot.asks.sortedBy { it.price }
        if (isCrossed(bids, asks)) return invalid("Snapshot is crossed or locked")

        return ReconstructedOrderBook(
            status = OrderBookStatus.COMPLETE,
            lastSequence = snapshot.sequence,
            eventTime = snapshot.eventTime,
            bids = bids,
            asks = asks,
            reason = null
        )
    }

    private fun applyDelta(
        current: ReconstructedOrderBook,
        delta: SequencedOrderBookEvent.Delta
    ): ReconstructedOrderBook {
        if (current.status != OrderBookStatus.COMPLETE || current.lastSequence == null) {
            return incomplete("Delta received before a verified snapshot")
        }
        if (delta.sequence <= current.lastSequence) {
            return incomplete("Duplicate or out-of-order sequence; snapshot resync required")
        }
        if (current.lastSequence == Long.MAX_VALUE || delta.sequence != current.lastSequence + 1) {
            return incomplete("Sequence gap detected; snapshot resync required")
        }
        if (current.eventTime != null && delta.eventTime.isBefore(current.eventTime)) {
            return incomplete("Event time moved backwards; snapshot resync required")
        }

        val bids = priceMap().apply { current.bids.forEach { put(it.price, it) } }
        val asks = priceMap().apply { current.asks.forEach { put(it.price, it) } }
        delta.changes.forEach { change ->
            val side = if (change.side == OrderBookSide.BID) bids else asks
            when (change.action) {
                OrderBookChangeAction.UPSERT -> side[change.price] = requireNotNull(change.level)
                OrderBookChangeAction.REMOVE -> side.remove(change.price)
            }
        }
        val sortedBids = bids.values.sortedByDescending { it.price }
        val sortedAsks = asks.values.sortedBy { it.price }
        if (isCrossed(sortedBids, sortedAsks)) {
            return invalid("Delta produced a crossed or locked book")
        }

        return ReconstructedOrderBook(
            status = OrderBookStatus.COMPLETE,
            lastSequence = delta.sequence,
            eventTime = delta.eventTime,
            bids = sortedBids,
            asks = sortedAsks,
            reason = null
        )
    }

    private fun priceMap() = TreeMap<BigDecimal, OrderBookLevel> { left, right ->
        left.compareTo(right)
    }

    private fun hasDuplicatePrices(levels: List<OrderBookLevel>): Boolean {
        val sorted = levels.map { it.price }.sorted()
        return sorted.zipWithNext().any { (left, right) -> left.compareTo(right) == 0 }
    }

    private fun isCrossed(bids: List<OrderBookLevel>, asks: List<OrderBookLevel>): Boolean =
        bids.isNotEmpty() && asks.isNotEmpty() && bids.first().price >= asks.first().price

    private fun incomplete(reason: String) = ReconstructedOrderBook(
        status = OrderBookStatus.INCOMPLETE,
        reason = reason
    )

    private fun invalid(reason: String) = ReconstructedOrderBook(
        status = OrderBookStatus.INVALID,
        reason = reason
    )
}
