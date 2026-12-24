package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant

/**
 * Raw, validated TSETMC best-limits updates for the requested instrument.
 *
 * This is deliberately not a reconstructed order book: the feed does not
 * provide a verified monotonic event sequence or baseline snapshot here.
 * receivedAt is transport receipt time only, not exchange event time.
 */
data class TsetmcBestLimitsFeed(
    val instrumentId: InstrumentId,
    val updates: List<TsetmcBestLimitUpdate>
)

class TsetmcBestLimitsProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcBestLimitsParser = TsetmcBestLimitsParser(),
    private val clock: () -> Instant = Instant::now
) {
    fun fetchBestLimits(instrumentId: InstrumentId): ProviderResult<TsetmcBestLimitsFeed> {
        val requestedAt = clock()
        val insCode = try {
            TsetmcInsCode(instrumentId.value)
        } catch (error: IllegalArgumentException) {
            return invalid(requestedAt, "Instrument ID is not a valid TSETMC InsCode")
        }

        return when (val response = client.get(TsetmcEndpoints.bestLimits(insCode))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> when (val parsed = parser.parse(response.value, response.receivedAt)) {
                is ProviderResult.Failure -> parsed
                is ProviderResult.Success -> ProviderResult.Success(
                    TsetmcBestLimitsFeed(instrumentId, parsed.value),
                    response.receivedAt
                )
            }
        }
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
