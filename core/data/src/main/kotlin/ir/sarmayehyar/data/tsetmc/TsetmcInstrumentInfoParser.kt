package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class TsetmcInstrumentInfo(
    val insCode: TsetmcInsCode,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?,
    val marketFlow: Int?,
    val totalShares: BigDecimal?,
    val baseVolume: Long?,
    val eps: BigDecimal?,
    val sectorPe: BigDecimal?,
    val priceToSales: BigDecimal?,
    val sectorName: String?,
    val minimumPriceLimit: BigDecimal?,
    val maximumPriceLimit: BigDecimal?,
    val dataDate: Int?
)

/** Strictly maps the instrumentInfo envelope; absent optional values stay null. */
class TsetmcInstrumentInfoParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        receivedAt: Instant
    ): ProviderResult<TsetmcInstrumentInfo> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC instrument info root is not an object")
            val info = root["instrumentInfo"] as? JsonObject
                ?: return invalid(receivedAt, "TSETMC response has no instrumentInfo object")
            val code = TsetmcInsCode(info.requiredString("insCode"))
            require(code == expectedInsCode) { "Instrument info belongs to another instrument" }

            val sector = info.optionalObject("sector")
            val eps = info.optionalObject("eps")
            val limits = info.optionalObject("staticThreshold")

            ProviderResult.Success(
                TsetmcInstrumentInfo(
                    insCode = code,
                    symbol = info.requiredString("lVal18AFC"),
                    fullName = info.requiredString("lVal30"),
                    isin = info.optionalString("cIsin"),
                    marketTitle = info.optionalString("flowTitle"),
                    marketFlow = info.optionalLong("flow")?.let { Math.toIntExact(it) },
                    totalShares = info.optionalDecimal("zTitad"),
                    baseVolume = info.optionalLong("baseVol"),
                    eps = eps?.optionalDecimal("epsValue"),
                    sectorPe = eps?.optionalDecimal("sectorPE"),
                    priceToSales = eps?.optionalDecimal("psr"),
                    sectorName = sector?.optionalString("lSecVal"),
                    minimumPriceLimit = limits?.optionalDecimal("psGelStaMin"),
                    maximumPriceLimit = limits?.optionalDecimal("psGelStaMax"),
                    dataDate = info.optionalDateInt("dEven", receivedAt)
                ),
                receivedAt
            )
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC instrument info payload")
        }
    }

    private fun JsonObject.requiredString(key: String): String =
        optionalString(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: $key")

    private fun JsonObject.optionalString(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid string field: $key")
        require(primitive.isString) { "Expected JSON string field: $key" }
        return primitive.content
    }

    private fun JsonObject.optionalObject(key: String): JsonObject? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return value as? JsonObject
            ?: throw IllegalArgumentException("Invalid object field: $key")
    }

    private fun JsonObject.optionalDecimal(key: String): BigDecimal? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        require(!primitive.isString) { "Expected JSON number field: $key" }
        val text = primitive.content
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
    }

    private fun JsonObject.optionalDateInt(key: String, receivedAt: Instant): Int? {
        val value = optionalLong(key) ?: return null
        val date = LocalDate.parse(value.toString(), DateTimeFormatter.BASIC_ISO_DATE)
        val receivedDate = receivedAt.atZone(ZoneId.of("Asia/Tehran")).toLocalDate()
        require(!date.isAfter(receivedDate)) { "Instrument metadata date is after response receipt date" }
        return Math.toIntExact(value)
    }

    private fun JsonObject.optionalLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid integer field: $key")
        require(!primitive.isString) { "Expected JSON number field: $key" }
        val text = primitive.content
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
