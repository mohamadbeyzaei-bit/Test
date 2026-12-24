package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.InstrumentSearchProvider
import ir.sarmayehyar.data.provider.InstrumentSearchQuery
import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import java.time.Instant

/** Maps strict TSETMC search rows into the provider-neutral instrument directory contract. */
class TsetmcInstrumentSearchProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcInstrumentSearchParser = TsetmcInstrumentSearchParser(),
    private val clock: () -> Instant = Instant::now
) : InstrumentSearchProvider {
    override fun search(query: InstrumentSearchQuery): ProviderResult<List<InstrumentSearchResult>> {
        val requestedAt = clock()
        val normalized = query.text.trim()
        if (normalized.isEmpty()) {
            return ProviderResult.Failure(ProviderFailure(
                ProviderFailureKind.INVALID_PAYLOAD,
                "Instrument search query must not be blank",
                requestedAt,
                false
            ))
        }
        return when (val response = client.get(TsetmcEndpoints.instrumentSearch(normalized))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> when (val parsed = parser.parse(response.value, response.receivedAt)) {
                is ProviderResult.Failure -> parsed
                is ProviderResult.Success -> ProviderResult.Success(
                    parsed.value.map { row ->
                        InstrumentSearchResult(
                            instrumentId = InstrumentId(row.insCode.value),
                            symbol = row.symbol,
                            fullName = row.fullName,
                            isin = row.isin,
                            marketTitle = row.marketTitle
                        )
                    },
                    response.receivedAt
                )
            }
        }
    }
}
