package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant

/**
 * A normalized, time-bounded OHLCV bar.
 *
 * Prices are represented as decimals to avoid binary floating-point rounding.
 * Volume is a non-negative integer quantity. The domain layer does not assume
 * a provider-specific price scale or exchange calendar.
 */
data class MarketCandle(
    val instrumentId: InstrumentId,
    val interval: CandleInterval,
    val openTime: Instant,
    val closeTime: Instant,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: Long,
    val source: String,
    /** Previous session's unadjusted close, used for corporate-action adjustment. */
    val previousClose: BigDecimal? = null,
    /** Last traded price reported for this session, when available. */
    val lastTradePrice: BigDecimal? = null,
    /** Total traded value in rial reported by TSETMC for this session (qTotCap). */
    val tradedValueRial: BigDecimal? = null
) {
    init {
        require(closeTime.isAfter(openTime)) { "Candle closeTime must be after openTime" }
        require(open.signum() >= 0 && high.signum() >= 0 &&
            low.signum() >= 0 && close.signum() >= 0) {
            "OHLC prices must not be negative"
        }
        require(high >= low) { "Candle high must be greater than or equal to low" }
        require(open in low..high && close in low..high) {
            "Open and close must be within the low/high range"
        }
        require(volume >= 0) { "Volume must not be negative" }
        require(source.isNotBlank()) { "Source must not be blank" }
        require(previousClose == null || previousClose.signum() >= 0) {
            "Previous close must not be negative"
        }
        require(lastTradePrice == null || lastTradePrice.signum() >= 0) {
            "Last trade price must not be negative"
        }
        require(tradedValueRial == null || tradedValueRial.signum() >= 0) {
            "Traded value must not be negative"
        }
    }
}

enum class CandleInterval {
    ONE_MINUTE,
    FIVE_MINUTES,
    FIFTEEN_MINUTES,
    ONE_HOUR,
    THREE_HOURS,
    ONE_DAY,
    ONE_WEEK
}
