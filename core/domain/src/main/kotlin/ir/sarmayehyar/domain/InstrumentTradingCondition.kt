package ir.sarmayehyar.domain

import java.math.BigDecimal
import java.time.Instant

enum class ProviderInstrumentStatus { ACTIVE, HALTED, UNKNOWN }

enum class InstrumentTradingCondition {
    TRADING, HALTED, NO_TRADES, INACTIVE_OR_UNKNOWN, STALE, INSUFFICIENT_DATA, INCONSISTENT
}

data class InstrumentActivityEvidence(
    val instrumentId: InstrumentId,
    val providerStatus: ProviderInstrumentStatus,
    val tradeCount: BigDecimal?,
    val tradedVolume: BigDecimal?,
    /** Last exchange activity event time, when supplied. */
    val eventTime: Instant?,
    val source: String,
    /** Local observation time for current activity metrics; not an exchange event time. */
    val activityObservedAt: Instant? = null,
    /** Local observation time for provider status; not an exchange event time. */
    val statusObservedAt: Instant? = null
) {
    init {
        require(source.isNotBlank()) { "Source must not be blank" }
        require(tradeCount == null || tradeCount.signum() >= 0) { "Trade count must not be negative" }
        require(tradedVolume == null || tradedVolume.signum() >= 0) { "Traded volume must not be negative" }
    }
}

data class InstrumentTradingAssessment(
    val instrumentId: InstrumentId,
    val condition: InstrumentTradingCondition,
    val assessedAt: Instant,
    val evidenceTime: Instant?,
    val source: String,
    val reason: String,
    val activityObservedAt: Instant? = null,
    val statusObservedAt: Instant? = null
) {
    init {
        require(source.isNotBlank()) { "Source must not be blank" }
        require(reason.isNotBlank()) { "Reason must not be blank" }
    }
}

/**
 * Pure deterministic classifier. Current metric freshness uses its local
 * observation time; exchange event time remains separately preserved.
 * Official halt requires an explicit verified status and fresh status observation.
 */
class InstrumentTradingClassifier {
    fun assess(
        evidence: InstrumentActivityEvidence,
        now: Instant,
        maxAgeSeconds: Long
    ): InstrumentTradingAssessment {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }

        fun result(condition: InstrumentTradingCondition, reason: String) =
            InstrumentTradingAssessment(
                instrumentId = evidence.instrumentId,
                condition = condition,
                assessedAt = now,
                evidenceTime = evidence.eventTime,
                source = evidence.source,
                reason = reason,
                activityObservedAt = evidence.activityObservedAt,
                statusObservedAt = evidence.statusObservedAt
            )

        val statusTime = evidence.statusObservedAt
        val activityTime = evidence.activityObservedAt ?: evidence.eventTime

        if (statusTime != null && statusTime.isAfter(now)) {
            return result(InstrumentTradingCondition.INCONSISTENT, "Status observation timestamp is in the future")
        }
        if (evidence.activityObservedAt != null && evidence.activityObservedAt.isAfter(now)) {
            return result(InstrumentTradingCondition.INCONSISTENT, "Activity observation timestamp is in the future")
        }
        if (evidence.activityObservedAt == null && evidence.eventTime?.isAfter(now) == true) {
            return result(InstrumentTradingCondition.INCONSISTENT, "Provider activity event timestamp is in the future")
        }

        val freshStatus = statusTime != null &&
            !statusTime.plusSeconds(maxAgeSeconds).isBefore(now)
        if (evidence.providerStatus == ProviderInstrumentStatus.HALTED && freshStatus) {
            return result(
                InstrumentTradingCondition.HALTED,
                "Provider explicitly reported a halted instrument in a fresh status observation"
            )
        }

        if (activityTime == null) {
            return result(
                if (statusTime != null && !freshStatus) InstrumentTradingCondition.STALE
                else if (evidence.providerStatus == ProviderInstrumentStatus.UNKNOWN)
                    InstrumentTradingCondition.INACTIVE_OR_UNKNOWN
                else InstrumentTradingCondition.INSUFFICIENT_DATA,
                if (statusTime != null && !freshStatus)
                    "Status observation is older than the allowed freshness window"
                else "Provider did not supply a timestamp for activity metrics"
            )
        }

        if (activityTime.plusSeconds(maxAgeSeconds).isBefore(now)) {
            return result(InstrumentTradingCondition.STALE, "Activity evidence is older than the allowed freshness window")
        }

        val count = evidence.tradeCount
        val volume = evidence.tradedVolume
        if (count != null && volume != null) {
            if (count.signum() > 0 && volume.signum() == 0) {
                return result(InstrumentTradingCondition.INCONSISTENT, "Positive trade count conflicts with zero traded volume")
            }
            if (count.signum() == 0 && volume.signum() > 0) {
                return result(InstrumentTradingCondition.INCONSISTENT, "Zero trade count conflicts with positive traded volume")
            }
        }

        if (count?.signum() == 0 || volume?.signum() == 0) {
            return result(
                InstrumentTradingCondition.NO_TRADES,
                "Zero activity was reported; this does not establish an official halt"
            )
        }
        if ((count?.signum() ?: 0) > 0 || (volume?.signum() ?: 0) > 0) {
            return result(InstrumentTradingCondition.TRADING, "Positive trading activity was reported")
        }

        return when (evidence.providerStatus) {
            ProviderInstrumentStatus.ACTIVE -> result(
                InstrumentTradingCondition.INSUFFICIENT_DATA,
                "Provider reports active status but supplies no activity metrics"
            )
            ProviderInstrumentStatus.HALTED -> result(
                if (statusTime != null && !freshStatus) InstrumentTradingCondition.STALE
                else InstrumentTradingCondition.INSUFFICIENT_DATA,
                if (statusTime != null && !freshStatus) "Halt status observation is stale"
                else "Halt status has no independent observation timestamp"
            )
            ProviderInstrumentStatus.UNKNOWN -> result(
                InstrumentTradingCondition.INACTIVE_OR_UNKNOWN,
                "No verified status or trading activity is available"
            )
        }
    }
}
