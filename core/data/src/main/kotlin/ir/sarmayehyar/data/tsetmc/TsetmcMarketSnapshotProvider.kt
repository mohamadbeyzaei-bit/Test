package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketSnapshotAssembler
import ir.sarmayehyar.data.provider.MarketSnapshotProvider
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.DataQuality
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketObservation
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Conservative snapshot adapter for the documented closingPriceInfo feed.
 * Missing market timestamps are never replaced with response receipt time.
 */
class TsetmcMarketSnapshotProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcClosingPriceInfoParser = TsetmcClosingPriceInfoParser(),
    private val assembler: MarketSnapshotAssembler = MarketSnapshotAssembler(),
    private val now: () -> Instant = Instant::now,
    private val maxAgeSeconds: Long = 300
) : MarketSnapshotProvider {

    init {
        require(maxAgeSeconds >= 0) { "maxAgeSeconds must not be negative" }
    }

    override fun fetchSnapshot(instrumentId: InstrumentId): ProviderResult<ir.sarmayehyar.domain.MarketSnapshot> {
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
                            val date = LocalDate.parse(
                                info.lastTradeDate?.toString()
                                    ?: throw IllegalArgumentException("Missing last trade date"),
                                DateTimeFormatter.BASIC_ISO_DATE
                            )
                            val rawTime = info.lastTradeTime
                                ?: throw IllegalArgumentException("Missing last trade time")
                            require(rawTime in 0..235959) { "Invalid last trade time" }
                            val time = LocalTime.of(
                                rawTime / 10000,
                                (rawTime / 100) % 100,
                                rawTime % 100
                            )
                            java.time.ZonedDateTime.of(date, time, TEHRAN_ZONE).toInstant()
                        } catch (error: Exception) {
                            return failure(
                                response.receivedAt,
                                "TSETMC closing-price event timestamp is missing or invalid"
                            )
                        }

                        if (eventTime.isAfter(response.receivedAt)) {
                            return failure(
                                response.receivedAt,
                                "TSETMC closing-price event timestamp is after receipt"
                            )
                        }

                        val values = listOf(
                            "closing_price" to info.closingPrice,
                            "last_trade_price" to info.lastTradePrice,
                            "first_price" to info.firstPrice,
                            "yesterday_price" to info.yesterdayPrice,
                            "daily_min_price" to info.minimumPrice,
                            "daily_max_price" to info.maximumPrice,
                            "price_change" to info.priceChange,
                            "price_change_percent" to info.priceChangePercent,
                            "trade_count" to info.tradeCount
                        )
                        val observations = values.map { (metric, value) ->
                            val unit = when (metric) {
                                "price_change_percent" -> "percent"
                                "trade_count" -> "trade"
                                else -> "IRR"
                            }
                            if (value == null) {
                                MarketObservation(
                                    instrumentId = instrumentId,
                                    metric = metric,
                                    value = null,
                                    unit = unit,
                                    eventTime = null,
                                    receivedTime = response.receivedAt,
                                    source = SOURCE,
                                    quality = DataQuality.MISSING,
                                    qualityReason = "TSETMC did not provide this field"
                                )
                            } else {
                                MarketObservation(
                                    instrumentId = instrumentId,
                                    metric = metric,
                                    value = value,
                                    unit = unit,
                                    eventTime = eventTime,
                                    receivedTime = response.receivedAt,
                                    source = SOURCE,
                                    quality = DataQuality.VALID
                                )
                            }
                        }

                        assembler.assemble(
                            instrumentId = instrumentId,
                            snapshotTime = eventTime,
                            receivedAt = response.receivedAt,
                            source = SOURCE,
                            observations = observations,
                            now = now(),
                            maxAgeSeconds = maxAgeSeconds
                        )
                    }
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

    private companion object {
        const val SOURCE = "TSETMC"
        val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")
    }
}
