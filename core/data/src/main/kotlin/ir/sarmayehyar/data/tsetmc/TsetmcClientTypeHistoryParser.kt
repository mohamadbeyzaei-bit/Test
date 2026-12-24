package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class TsetmcClientTypeDay(
    val insCode: TsetmcInsCode,
    val tradingDate: LocalDate,
    val naturalBuyVolume: BigDecimal,
    val legalBuyVolume: BigDecimal,
    val naturalSellVolume: BigDecimal,
    val legalSellVolume: BigDecimal,
    val naturalBuyValue: BigDecimal,
    val legalBuyValue: BigDecimal,
    val naturalSellValue: BigDecimal,
    val legalSellValue: BigDecimal,
    val naturalBuyCount: Long,
    val legalBuyCount: Long,
    val naturalSellCount: Long,
    val legalSellCount: Long
) {
    init {
        require(listOf(
            naturalBuyVolume, legalBuyVolume, naturalSellVolume, legalSellVolume,
            naturalBuyValue, legalBuyValue, naturalSellValue, legalSellValue
        ).all { it.signum() >= 0 }) { "Client type volumes and values must not be negative" }
        require(listOf(naturalBuyCount, legalBuyCount, naturalSellCount, legalSellCount)
            .all { it >= 0 }) { "Client type counts must not be negative" }
    }

    val naturalNetValue: BigDecimal
        get() = naturalBuyValue.subtract(naturalSellValue)

    val legalNetValue: BigDecimal
        get() = legalBuyValue.subtract(legalSellValue)
}

/**
 * Parses dated natural/legal trading activity. Values remain BigDecimal;
 * signed net flows are derived from buy minus sell and are never defaulted to zero.
 */
class TsetmcClientTypeHistoryParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        receivedAt: Instant
    ): ProviderResult<List<TsetmcClientTypeDay>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC client type root is not an object")
            val rows = root["clientType"] as? JsonArray
                ?: return invalid(receivedAt, "TSETMC response has no clientType array")

            val parsed = rows.mapIndexed { index, element ->
                val row = element as? JsonObject
                    ?: throw IllegalArgumentException("Client type row $index is not an object")
                val code = row.string("insCode")
                    ?: throw IllegalArgumentException("Client type row $index has no insCode")
                val insCode = TsetmcInsCode(code)
                require(insCode == expectedInsCode) { "Client type row belongs to another instrument" }
                val dateNumber = row.long("recDate")
                val date = LocalDate.parse(
                    dateNumber.toString(),
                    DateTimeFormatter.BASIC_ISO_DATE
                )

                TsetmcClientTypeDay(
                    insCode = insCode,
                    tradingDate = date,
                    naturalBuyVolume = row.decimal("buy_I_Volume"),
                    legalBuyVolume = row.decimal("buy_N_Volume"),
                    naturalSellVolume = row.decimal("sell_I_Volume"),
                    legalSellVolume = row.decimal("sell_N_Volume"),
                    naturalBuyValue = row.decimal("buy_I_Value"),
                    legalBuyValue = row.decimal("buy_N_Value"),
                    naturalSellValue = row.decimal("sell_I_Value"),
                    legalSellValue = row.decimal("sell_N_Value"),
                    naturalBuyCount = row.long("buy_I_Count"),
                    legalBuyCount = row.long("buy_N_Count"),
                    naturalSellCount = row.long("sell_I_Count"),
                    legalSellCount = row.long("sell_N_Count")
                )
            }

            require(parsed.map { it.tradingDate }.distinct().size == parsed.size) {
                "Client type history contains duplicate dates"
            }
            ProviderResult.Success(parsed.sortedBy { it.tradingDate }, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC client type history payload")
        }
    }

    private fun JsonObject.numericText(key: String): String {
        val value = this[key] as? JsonPrimitive
            ?: throw IllegalArgumentException("Missing or invalid numeric field: $key")
        require(!value.isString) { "Numeric field must be a JSON number: $key" }
        return value.contentOrNull
            ?: throw IllegalArgumentException("Invalid numeric field: $key")
    }

    private fun JsonObject.decimal(key: String): BigDecimal =
        numericText(key).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Missing or invalid decimal field: $key")

    private fun JsonObject.long(key: String): Long =
        numericText(key).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: $key")

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun invalid(
        at: Instant,
        message: String
    ): ProviderResult.Failure = ProviderResult.Failure(
        ProviderFailure(
            kind = ProviderFailureKind.INVALID_PAYLOAD,
            message = message,
            occurredAt = at,
            retryable = false
        )
    )
}
