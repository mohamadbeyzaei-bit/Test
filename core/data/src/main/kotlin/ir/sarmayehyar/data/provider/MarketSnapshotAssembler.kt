package ir.sarmayehyar.data.provider

import ir.sarmayehyar.domain.DataQuality
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketObservation
import ir.sarmayehyar.domain.MarketSnapshot
import java.time.Instant

/**
 * Builds one provider-neutral market snapshot from already normalized observations.
 * This class performs no I/O and never invents missing values or event timestamps.
 */
class MarketSnapshotAssembler {
    fun assemble(
        instrumentId: InstrumentId,
        snapshotTime: Instant,
        receivedAt: Instant,
        source: String,
        observations: List<MarketObservation>,
        now: Instant,
        maxAgeSeconds: Long
    ): ProviderResult<MarketSnapshot> {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }
        if (source.isBlank()) return invalid(receivedAt, "Snapshot source must not be blank")
        if (snapshotTime.isAfter(receivedAt) || snapshotTime.isAfter(now)) {
            return invalid(receivedAt, "Snapshot timestamp is in the future or after receipt")
        }
        if (observations.isEmpty()) {
            return invalid(receivedAt, "Cannot assemble a snapshot without observations")
        }
        if (observations.any { it.instrumentId != instrumentId }) {
            return invalid(receivedAt, "Observation instrument does not match snapshot instrument")
        }
        if (observations.any { it.receivedTime.isAfter(receivedAt) }) {
            return invalid(receivedAt, "Observation was received after the snapshot")
        }
        if (observations.map { it.metric }.distinct().size != observations.size) {
            return invalid(receivedAt, "Snapshot contains duplicate metric names")
        }
        if (observations.any { it.eventTime?.isAfter(now) == true }) {
            return invalid(receivedAt, "Observation event timestamp is in the future")
        }

        val normalized = observations.map { observation ->
            if (observation.quality == DataQuality.VALID &&
                observation.eventTime!!.plusSeconds(maxAgeSeconds).isBefore(now)
            ) {
                observation.copy(
                    quality = DataQuality.STALE,
                    qualityReason = "Observation exceeded the configured freshness window"
                )
            } else {
                observation
            }
        }

        return ProviderResult.Success(
            MarketSnapshot(
                instrumentId = instrumentId,
                snapshotTime = snapshotTime,
                receivedTime = receivedAt,
                source = source,
                observations = normalized
            ),
            receivedAt
        )
    }

    private fun invalid(at: Instant, message: String): ProviderResult.Failure =
        ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.INVALID_PAYLOAD,
                message = message,
                occurredAt = at,
                retryable = false
            )
        )
}
