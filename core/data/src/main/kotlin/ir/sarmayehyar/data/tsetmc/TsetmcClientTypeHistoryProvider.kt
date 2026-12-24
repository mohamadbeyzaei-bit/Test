package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.data.provider.ClientTypeHistoryProvider
import ir.sarmayehyar.data.provider.ClientTypeHistoryQuery
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant
import java.time.ZoneId

/** Maps validated TSETMC client-type rows into a provider-neutral daily activity contract. */
class TsetmcClientTypeHistoryProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcClientTypeHistoryParser = TsetmcClientTypeHistoryParser(),
    private val clock: () -> Instant = Instant::now
) : ClientTypeHistoryProvider {
    override fun fetchClientTypeHistory(query: ClientTypeHistoryQuery): ProviderResult<List<ClientTypeDailyActivity>> {
        val requestedAt = clock()
        if (query.throughDate.isBefore(query.fromDate)) {
            return ProviderResult.Failure(
                ProviderFailure(
                    ProviderFailureKind.INVALID_PAYLOAD,
                    "Client-type history end date must not precede its start date",
                    requestedAt,
                    false
                )
            )
        }
        val insCode = try { TsetmcInsCode(query.instrumentId.value) } catch (error: IllegalArgumentException) {
            return ProviderResult.Failure(ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD,
                "Instrument ID is not a valid TSETMC InsCode", requestedAt, false))
        }
        return when (val response = client.get(TsetmcEndpoints.clientTypeHistory(insCode))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> when (val parsed = parser.parse(response.value, insCode, response.receivedAt)) {
                is ProviderResult.Failure -> parsed
                is ProviderResult.Success -> {
                    // A daily activity row cannot belong to a Tehran trading date
                    // that has not started yet at the time this response was received.
                    val receivedTehranDate = response.receivedAt.atZone(TEHRAN_ZONE).toLocalDate()
                    if (parsed.value.any { it.tradingDate.isAfter(receivedTehranDate) }) {
                        ProviderResult.Failure(
                            ProviderFailure(
                                ProviderFailureKind.INVALID_PAYLOAD,
                                "Client-type history contains a trading date later than its receipt date",
                                response.receivedAt,
                                false
                            )
                        )
                    } else {
                        ProviderResult.Success(
                            parsed.value.asSequence()
                                .filter { !it.tradingDate.isBefore(query.fromDate) && !it.tradingDate.isAfter(query.throughDate) }
                                .map { day -> ClientTypeDailyActivity(
                                    tradingDate = day.tradingDate,
                                    naturalBuyVolume = day.naturalBuyVolume, legalBuyVolume = day.legalBuyVolume,
                                    naturalSellVolume = day.naturalSellVolume, legalSellVolume = day.legalSellVolume,
                                    naturalBuyValue = day.naturalBuyValue, legalBuyValue = day.legalBuyValue,
                                    naturalSellValue = day.naturalSellValue, legalSellValue = day.legalSellValue,
                                    naturalBuyCount = day.naturalBuyCount, legalBuyCount = day.legalBuyCount,
                                    naturalSellCount = day.naturalSellCount, legalSellCount = day.legalSellCount
                                ) }.toList(),
                            response.receivedAt
                        )
                    }
                }
            }
        }
    }

    private companion object {
        val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")
    }
}
