package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant

/**
 * Exchange-independent identity and trading constraints for a listed instrument.
 * Provider codes belong in adapters, not in this domain contract.
 */
data class MarketInstrument(
    val id: InstrumentId,
    val symbol: String,
    val name: String,
    val market: String,
    val currency: String = "IRR",
    val tickSize: BigDecimal,
    val lotSize: Long = 1,
    val isActive: Boolean = true
) {
    init {
        require(symbol.isNotBlank()) { "Symbol must not be blank" }
        require(name.isNotBlank()) { "Instrument name must not be blank" }
        require(market.isNotBlank()) { "Market must not be blank" }
        require(currency.isNotBlank()) { "Currency must not be blank" }
        require(tickSize.signum() > 0) { "Tick size must be positive" }
        require(lotSize > 0) { "Lot size must be positive" }
    }
}

/**
 * A coherent group of observations for one instrument.
 * A snapshot can be structurally valid while containing stale/missing metrics;
 * consumers must check each observation's quality and freshness independently.
 */
data class MarketSnapshot(
    val instrumentId: InstrumentId,
    val snapshotTime: Instant,
    val receivedTime: Instant,
    val source: String,
    val observations: List<MarketObservation>
) {
    init {
        require(source.isNotBlank()) { "Snapshot source must not be blank" }
        require(!snapshotTime.isAfter(receivedTime)) {
            "Snapshot time must not be after its receive time"
        }
        require(observations.all { it.instrumentId == instrumentId }) {
            "All observations must belong to the snapshot instrument"
        }
        require(observations.all { !it.receivedTime.isAfter(receivedTime) }) {
            "An observation cannot be received after its containing snapshot"
        }
        require(observations.map { it.metric }.distinct().size == observations.size) {
            "Snapshot metric names must be unique"
        }
    }

    fun observation(metric: String): MarketObservation? =
        observations.firstOrNull { it.metric == metric }

    fun isFreshAt(now: Instant, maxAgeSeconds: Long): Boolean {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }
        if (snapshotTime.isAfter(now)) return false
        return snapshotTime.plusSeconds(maxAgeSeconds) >= now
    }
}
