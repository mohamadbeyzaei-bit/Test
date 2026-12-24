package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant

/**
 * Fetches the current natural/legal client-type counters for one instrument.
 *
 * The payload has no instrument identity or exchange event timestamp. The
 * requested InstrumentId is therefore retained by the caller, while the
 * ProviderResult timestamp is explicitly only the HTTP receipt time.
 */
class TsetmcCurrentClientTypeProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcClientTypeSnapshotParser = TsetmcClientTypeSnapshotParser(),
    private val clock: () -> Instant = Instant::now
) {
    fun fetchCurrentClientType(instrumentId: InstrumentId): ProviderResult<TsetmcClientTypeSnapshot> {
        val requestedAt = clock()
        val insCode = try {
            TsetmcInsCode(instrumentId.value)
        } catch (error: IllegalArgumentException) {
            return invalid(requestedAt, "Instrument ID is not a valid TSETMC InsCode")
        }

        return when (val response = client.get(TsetmcEndpoints.clientType(insCode))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> parser.parse(response.value, response.receivedAt)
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
