package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.InstrumentDetails
import ir.sarmayehyar.data.provider.InstrumentDetailsProvider
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant

/** TSETMC adapter for reference and fundamental instrument metadata. */
class TsetmcInstrumentDetailsProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcInstrumentInfoParser = TsetmcInstrumentInfoParser(),
    private val clock: () -> Instant = Instant::now
) : InstrumentDetailsProvider {
    override fun fetchDetails(instrumentId: InstrumentId): ProviderResult<InstrumentDetails> {
        val requestedAt = clock()
        val insCode = try {
            TsetmcInsCode(instrumentId.value)
        } catch (error: IllegalArgumentException) {
            return failure(requestedAt, "Instrument ID is not a valid TSETMC InsCode")
        }

        return when (val response = client.get(TsetmcEndpoints.instrumentInfo(insCode))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> when (
                val parsed = parser.parse(response.value, insCode, response.receivedAt)
            ) {
                is ProviderResult.Failure -> parsed
                is ProviderResult.Success -> {
                    val info = parsed.value
                    ProviderResult.Success(
                        InstrumentDetails(
                            instrumentId = InstrumentId(info.insCode.value),
                            symbol = info.symbol,
                            fullName = info.fullName,
                            isin = info.isin,
                            marketTitle = info.marketTitle,
                            marketFlow = info.marketFlow,
                            totalShares = info.totalShares,
                            baseVolume = info.baseVolume,
                            eps = info.eps,
                            sectorPe = info.sectorPe,
                            priceToSales = info.priceToSales,
                            sectorName = info.sectorName,
                            minimumPriceLimit = info.minimumPriceLimit,
                            maximumPriceLimit = info.maximumPriceLimit,
                            dataDate = info.dataDate
                        ),
                        response.receivedAt
                    )
                }
            }
        }
    }

    private fun failure(at: Instant, message: String): ProviderResult.Failure =
        ProviderResult.Failure(
            ProviderFailure(
                kind = ProviderFailureKind.INVALID_PAYLOAD,
                message = message,
                occurredAt = at,
                retryable = false
            )
        )
}
