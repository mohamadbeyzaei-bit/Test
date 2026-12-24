package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.InstrumentTradingStatusProvider
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentActivityEvidence
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.InstrumentTradingAssessment
import ir.sarmayehyar.domain.InstrumentTradingClassifier
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Produces a provider-neutral trading-state assessment from the existing
 * closingPriceInfo route. Receipt time is kept as a local observation time,
 * never substituted for the last exchange trade event time.
 */
class TsetmcTradingStatusProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcClosingPriceInfoParser = TsetmcClosingPriceInfoParser(),
    private val classifier: InstrumentTradingClassifier = InstrumentTradingClassifier(),
    private val now: () -> Instant = Instant::now,
    private val maxAgeSeconds: Long = 300
) : InstrumentTradingStatusProvider {

    init {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }
    }

    override fun fetchTradingAssessment(instrumentId: InstrumentId): ProviderResult<InstrumentTradingAssessment> {
        val requestedAt = now()
        val insCode = try {
            TsetmcInsCode(instrumentId.value)
        } catch (error: IllegalArgumentException) {
            return failure(requestedAt, "Instrument ID is not a valid TSETMC InsCode")
        }

        return when (val response = client.get(TsetmcEndpoints.closingPriceInfo(insCode))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> {
                when (val parsed = parser.parse(response.value, insCode, response.receivedAt)) {
                    is ProviderResult.Failure -> parsed
                    is ProviderResult.Success -> {
                        val info = parsed.value
                        val eventTime = try {
                            parseLastTradeTime(info.lastTradeDate, info.lastTradeTime)
                        } catch (error: Exception) {
                            return failure(response.receivedAt, "TSETMC last-trade timestamp is malformed")
                        }
                        if (eventTime != null && eventTime.isAfter(response.receivedAt)) {
                            return failure(response.receivedAt, "TSETMC last-trade timestamp is after response receipt")
                        }

                        val evidence = InstrumentActivityEvidence(
                            instrumentId = instrumentId,
                            providerStatus = info.normalizedStatus,
                            tradeCount = info.tradeCount,
                            tradedVolume = null,
                            eventTime = eventTime,
                            source = SOURCE,
                            activityObservedAt = if (info.tradeCount != null) response.receivedAt else null,
                            statusObservedAt = info.statusObservedAt
                        )
                        ProviderResult.Success(
                            classifier.assess(evidence, now(), maxAgeSeconds),
                            response.receivedAt
                        )
                    }
                }
            }
        }
    }

    private fun parseLastTradeTime(dateValue: Int?, timeValue: Int?): Instant? {
        if (dateValue == null && timeValue == null) return null
        require(dateValue != null && timeValue != null) { "Date and time must be supplied together" }
        val date = LocalDate.parse(dateValue.toString(), DateTimeFormatter.BASIC_ISO_DATE)
        require(timeValue in 0..235959) { "Invalid last-trade time" }
        val time = LocalTime.of(timeValue / 10000, (timeValue / 100) % 100, timeValue % 100)
        return date.atTime(time).atZone(TEHRAN_ZONE).toInstant()
    }

    private fun failure(at: Instant, message: String) = ProviderResult.Failure(
        ProviderFailure(
            kind = ProviderFailureKind.INVALID_PAYLOAD,
            message = message,
            occurredAt = at,
            retryable = false
        )
    )

    private companion object {
        const val SOURCE = "TSETMC"
        val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")
    }
}
