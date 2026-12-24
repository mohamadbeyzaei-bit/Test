package ir.sarmayehyar.domain

import java.time.Instant
import java.time.LocalDate

/**
 * One continuous trading window expressed as absolute instants.
 * Exchange-specific calendars and time zones are resolved by the data layer.
 */
data class TradingSession(
    val opensAt: Instant,
    val closesAt: Instant
) {
    init {
        require(closesAt.isAfter(opensAt)) { "Trading session must have positive duration" }
    }

    fun contains(instant: Instant): Boolean =
        !instant.isBefore(opensAt) && instant.isBefore(closesAt)
}

/**
 * Point-in-time calendar information for a single exchange-local trading date.
 * The domain deliberately does not infer weekends or holidays: those rules
 * must come from a versioned exchange calendar, not the device locale.
 */
data class TradingDay(
    val market: String,
    val date: LocalDate,
    val isTradingDay: Boolean,
    val sessions: List<TradingSession>,
    val reason: String? = null,
    val source: String
) {
    init {
        require(market.isNotBlank()) { "Market must not be blank" }
        require(source.isNotBlank()) { "Calendar source must not be blank" }
        require(sessions.zipWithNext().all { (a, b) -> !b.opensAt.isBefore(a.closesAt) }) {
            "Trading sessions must be ordered and must not overlap"
        }
        require(isTradingDay == sessions.isNotEmpty()) {
            "Trading days must have sessions and non-trading days must not"
        }
        require(isTradingDay || !reason.isNullOrBlank()) {
            "A non-trading day must explain why the market is closed"
        }
    }

    fun sessionAt(instant: Instant): TradingSession? =
        sessions.firstOrNull { it.contains(instant) }
}
