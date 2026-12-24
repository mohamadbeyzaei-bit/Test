package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.ProviderInstrumentStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant

data class TsetmcClosingPriceInfo(
    val insCode: TsetmcInsCode,
    val closingPrice: BigDecimal?,
    val lastTradePrice: BigDecimal?,
    val firstPrice: BigDecimal?,
    val yesterdayPrice: BigDecimal?,
    val minimumPrice: BigDecimal?,
    val maximumPrice: BigDecimal?,
    val priceChange: BigDecimal?,
    val priceChangePercent: BigDecimal?,
    val tradeCount: BigDecimal?,
    val lastTradeTime: Int?,
    val lastTradeDate: Int?,
    val instrumentStatus: String?,
    val instrumentStatusCode: String?,
    val normalizedStatus: ProviderInstrumentStatus,
    /** Local receipt time of the status payload; not an exchange event time. */
    val statusObservedAt: Instant?
)

/**
 * Parses the per-instrument closing-price snapshot. TSETMC has returned
 * numeric values both as JSON numbers and as numeric strings; both are
 * accepted, while malformed, negative and missing price data remain rejected.
 */
class TsetmcClosingPriceInfoParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        receivedAt: Instant
    ): ProviderResult<TsetmcClosingPriceInfo> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC closing-price root is not an object")
            val info = root["closingPriceInfo"] as? JsonObject
                ?: return invalid(receivedAt, "TSETMC response has no closingPriceInfo object")
            val code = parseTsetmcInsCode(info.requiredString("insCode"))
            require(code == expectedInsCode) { "Closing-price data belongs to another instrument" }

            val closing = info.optionalDecimal("pClosing")
            val last = info.optionalDecimal("pDrCotVal")
            val first = info.optionalDecimal("priceFirst")
            val yesterday = info.optionalDecimal("priceYesterday")
            val low = info.optionalDecimal("priceMin")
            val high = info.optionalDecimal("priceMax")
            val priceFields = listOf(closing, last, first, yesterday, low, high)
            require(priceFields.any { it != null }) {
                "Closing-price response contains no usable price"
            }
            require(priceFields.filterNotNull().all { it.signum() >= 0 }) {
                "TSETMC price fields must not be negative"
            }
            val tradeCount = info.optionalDecimal("zTotTran")
            require(tradeCount == null || tradeCount.signum() >= 0) {
                "TSETMC trade count must not be negative"
            }
            require(tradeCount == null || tradeCount.stripTrailingZeros().scale() <= 0) {
                "TSETMC trade count must be an integer"
            }
            if (low != null && high != null) {
                require(high >= low) { "Daily maximum price is below minimum price" }
            }

            val state = info.optionalObject("instrumentState")
            val statusTitle = state?.optionalString("cEtavalTitle")
            val statusCode = state?.optionalString("cEtaval")
            val hasStatusObservation = statusTitle != null || statusCode != null
            ProviderResult.Success(
                TsetmcClosingPriceInfo(
                    insCode = code,
                    closingPrice = closing,
                    lastTradePrice = last,
                    firstPrice = first,
                    yesterdayPrice = yesterday,
                    minimumPrice = low,
                    maximumPrice = high,
                    priceChange = info.optionalDecimal("priceChange"),
                    priceChangePercent = info.optionalDecimal("priceChangePercent"),
                    tradeCount = tradeCount,
                    lastTradeTime = info.optionalLong("lastHEven")?.let { Math.toIntExact(it) },
                    lastTradeDate = info.optionalLong("finalLastDate")?.let { Math.toIntExact(it) },
                    instrumentStatus = statusTitle,
                    instrumentStatusCode = statusCode,
                    normalizedStatus = TsetmcInstrumentStatusMapper.map(statusCode, statusTitle),
                    statusObservedAt = if (hasStatusObservation) receivedAt else null
                ),
                receivedAt
            )
        } catch (error: Exception) {
            val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            invalid(receivedAt, "Malformed TSETMC closing-price info payload: $reason")
        }
    }

    private fun JsonObject.requiredString(key: String): String =
        optionalString(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: $key")

    private fun JsonObject.optionalObject(key: String): JsonObject? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return value as? JsonObject
            ?: throw IllegalArgumentException("Invalid object field: $key")
    }

    private fun JsonObject.optionalString(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return (value as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("Invalid string field: $key")
    }

    private fun JsonObject.optionalDecimal(key: String): BigDecimal? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        val text = primitive.contentOrNull?.trim()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        require(text.isNotEmpty()) { "Empty decimal field: $key" }
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
    }

    private fun JsonObject.optionalLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid integer field: $key")
        val text = primitive.contentOrNull?.trim()
            ?: throw IllegalArgumentException("Invalid integer field: $key")
        require(text.isNotEmpty()) { "Empty integer field: $key" }
        return text.toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Invalid integer field: $key")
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
