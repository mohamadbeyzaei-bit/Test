package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant

@JvmInline
value class InstrumentId(val value: String) {
    init {
        require(value.isNotBlank()) { "InstrumentId must not be blank" }
    }
}

enum class DataQuality {
    VALID,
    STALE,
    MISSING,
    INVALID
}

data class MarketObservation(
    val instrumentId: InstrumentId,
    val metric: String,
    val value: BigDecimal?,
    val unit: String,
    val eventTime: Instant?,
    val receivedTime: Instant,
    val source: String,
    val quality: DataQuality,
    val qualityReason: String? = null
) {
    init {
        require(metric.isNotBlank()) { "Metric must not be blank" }
        require(unit.isNotBlank()) { "Unit must not be blank" }
        require(source.isNotBlank()) { "Source must not be blank" }
        require(
            (quality == DataQuality.VALID || quality == DataQuality.STALE) == (value != null)
        ) {
            "VALID and STALE observations must preserve a value; MISSING/INVALID values must remain null"
        }
        require(
            (quality == DataQuality.VALID || quality == DataQuality.STALE) == (eventTime != null)
        ) {
            "VALID and STALE observations must have an event timestamp"
        }
        require(quality == DataQuality.VALID || !qualityReason.isNullOrBlank()) {
            "Non-valid observations must explain why the value is unavailable"
        }
    }

    fun usableAt(now: Instant, maxAgeSeconds: Long): Boolean {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }
        if (quality != DataQuality.VALID) return false
        val timestamp = eventTime ?: return false
        if (timestamp.isAfter(now)) return false
        return timestamp.plusSeconds(maxAgeSeconds) >= now
    }
}
