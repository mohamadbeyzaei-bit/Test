package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.CandleInterval
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketCandle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Strict parser for ClosingPrice/GetClosingPriceDailyList/{insCode}/{top}.
 *
 * This endpoint's closingPriceDaily rows provide dEven, priceFirst,
 * priceMax, priceMin, pClosing, pDrCotVal, priceYesterday, qTotTran5J and qTotCap.
 * It is deliberately used
 * instead of guessing the undocumented ChartData row layout.
 *
 * Halt/placeholder rows are preserved as reported. Consumers must not
 * infer returns from zero-price/zero-volume rows until trading-state and
 * corporate-action filtering are applied.
 */
class TsetmcDailyCandlesParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true },
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran")
) {
    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        receivedAt: Instant
    ): ProviderResult<List<MarketCandle>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC daily history root is not an object")
            val rows = root["closingPriceDaily"] as? JsonArray
                ?: return invalid(receivedAt, "TSETMC response has no closingPriceDaily array")

            val candles = rows.mapIndexed { index, element ->
                val row = element as? JsonObject
                    ?: throw IllegalArgumentException("Daily history row $index is not an object")
                val code = TsetmcInsCode(row.requiredString("insCode"))
                require(code == expectedInsCode) {
                    "Daily history row belongs to another instrument"
                }
                val date = LocalDate.parse(
                    row.requiredLong("dEven").toString(),
                    DateTimeFormatter.BASIC_ISO_DATE
                )
                val openTime = date.atStartOfDay(marketZone).toInstant()
                require(!openTime.isAfter(receivedAt)) {
                    "Daily history contains a trading date after the response receipt time"
                }
                val open = row.requiredDecimal("priceFirst")
                val high = row.requiredDecimal("priceMax")
                val low = row.requiredDecimal("priceMin")
                val close = row.requiredDecimal("pClosing")
                val volume = row.requiredLong("qTotTran5J")
                require(volume >= 0) { "Daily volume must not be negative" }

                MarketCandle(
                    instrumentId = InstrumentId(code.value),
                    interval = CandleInterval.ONE_DAY,
                    openTime = openTime,
                    closeTime = date.plusDays(1).atStartOfDay(marketZone).toInstant(),
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    volume = volume,
                    source = "TSETMC",
                    previousClose = row.optionalDecimal("priceYesterday"),
                    lastTradePrice = row.optionalDecimal("pDrCotVal"),
                    tradedValueRial = row.optionalDecimal("qTotCap")
                )
            }

            require(candles.map { it.openTime }.distinct().size == candles.size) {
                "Daily history contains duplicate trading dates"
            }
            ProviderResult.Success(candles.sortedBy { it.openTime }, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC daily closing-price history payload")
        }
    }

    private fun JsonObject.requiredString(key: String): String =
        optionalPrimitive(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: $key")

    private fun JsonObject.requiredLong(key: String): Long =
        requiredNumberText(key).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: $key")

    private fun JsonObject.optionalDecimal(key: String): BigDecimal? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        val text = primitive.contentOrNull?.trim()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
    }

    private fun JsonObject.requiredDecimal(key: String): BigDecimal =
        requiredNumberText(key).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Missing or invalid decimal field: $key")

    private fun JsonObject.requiredNumberText(key: String): String {
        val value = this[key] as? JsonPrimitive
            ?: throw IllegalArgumentException("Missing or invalid numeric field: $key")
        require(!value.isString) { "Numeric field must be a JSON number: $key" }
        return value.contentOrNull
            ?: throw IllegalArgumentException("Invalid numeric field: $key")
    }

    private fun JsonObject.optionalPrimitive(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return (value as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("Invalid primitive field: $key")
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
