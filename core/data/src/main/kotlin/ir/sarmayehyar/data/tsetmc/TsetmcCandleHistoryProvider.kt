package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.CandleHistoryProvider
import ir.sarmayehyar.data.provider.CandleQuery
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * TSETMC daily-history adapter for the provider-neutral candle contract.
 *
 * It composes the existing transport and strict parser; it performs no
 * retries, caching, network scheduling, price adjustment, or indicator math.
 * The provider's unadjusted daily bars are returned only for the requested
 * time window. Intraday and weekly intervals are deliberately unsupported.
 */
class TsetmcCandleHistoryProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcDailyCandlesParser = TsetmcDailyCandlesParser(),
    private val historyLimit: Int = 0,
    private val clock: () -> Instant = Instant::now
) : CandleHistoryProvider {

    init {
        require(historyLimit >= 0) { "History limit must not be negative" }
    }

    override fun fetchCandles(query: CandleQuery): ProviderResult<List<MarketCandle>> {
        val requestedAt = clock()
        if (!query.until.isAfter(query.from)) {
            return failure(
                ProviderFailureKind.INVALID_PAYLOAD,
                "Candle query end must be after its start",
                requestedAt,
                retryable = false
            )
        }
        if (query.interval != CandleInterval.ONE_DAY) {
            return failure(
                ProviderFailureKind.INVALID_PAYLOAD,
                "TSETMC adapter currently supports daily candles only",
                requestedAt,
                retryable = false
            )
        }

        val insCode = try {
            TsetmcInsCode(query.instrumentId.value)
        } catch (error: IllegalArgumentException) {
            return failure(
                ProviderFailureKind.INVALID_PAYLOAD,
                "Instrument ID is not a valid TSETMC InsCode",
                requestedAt,
                retryable = false
            )
        }

        // Request only enough recent daily bars to cover the caller's calendar window
        // plus boundary sessions, instead of downloading the instrument's full history.
        val requestCount = if (historyLimit > 0) historyLimit else
            (ChronoUnit.DAYS.between(query.from, query.until).coerceAtLeast(1L) + 2L)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        return when (val response = client.get(TsetmcEndpoints.dailyClosingPrices(insCode, requestCount))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> when (
                val parsed = parser.parse(response.value, insCode, response.receivedAt)
            ) {
                is ProviderResult.Failure -> parsed
                is ProviderResult.Success -> ProviderResult.Success(
                    parsed.value.filter { candle ->
                        candle.openTime.isBefore(query.until) &&
                            candle.closeTime.isAfter(query.from)
                    },
                    response.receivedAt
                )
            }
        }
    }

    private fun failure(
        kind: ProviderFailureKind,
        message: String,
        at: Instant,
        retryable: Boolean
    ): ProviderResult.Failure = ProviderResult.Failure(
        ProviderFailure(
            kind = kind,
            message = message,
            occurredAt = at,
            retryable = retryable
        )
    )
}
