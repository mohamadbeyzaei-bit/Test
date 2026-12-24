package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant

/**
 * One provider order-book update. It is intentionally not called a snapshot:
 * BestLimits may be a delta feed and must be reconstructed before queue depth
 * or full five-level book state can be trusted.
 */
data class TsetmcBestLimitUpdate(
    val levelNumber: Int,
    val buyOrderCount: Long?,
    val sellOrderCount: Long?,
    val buyPrice: BigDecimal?,
    val sellPrice: BigDecimal?,
    val buyVolume: BigDecimal?,
    val sellVolume: BigDecimal?
)

class TsetmcBestLimitsParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<List<TsetmcBestLimitUpdate>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC best-limits root is not an object")
            val rows = root["bestLimits"] as? JsonArray
                ?: return invalid(receivedAt, "TSETMC response has no bestLimits array")

            val updates = rows.mapIndexed { index, element ->
                val row = element as? JsonObject
                    ?: throw IllegalArgumentException("Best-limits row $index is not an object")
                val level = row.requiredLong("number")
                require(level in 0..Int.MAX_VALUE.toLong()) { "Invalid order-book level" }

                val buyCount = row.optionalLong("zOrdMeDem")
                val sellCount = row.optionalLong("zOrdMeOf")
                val buyPrice = row.optionalDecimal("pMeDem")
                val sellPrice = row.optionalDecimal("pMeOf")
                val buyVolume = row.optionalDecimal("qTitMeDem")
                val sellVolume = row.optionalDecimal("qTitMeOf")

                require(listOfNotNull(buyCount, sellCount).all { it >= 0 }) {
                    "Order counts must not be negative"
                }
                require(listOfNotNull(buyPrice, sellPrice, buyVolume, sellVolume).all { it.signum() >= 0 }) {
                    "Order prices and volumes must not be negative"
                }

                TsetmcBestLimitUpdate(
                    levelNumber = level.toInt(),
                    buyOrderCount = buyCount,
                    sellOrderCount = sellCount,
                    buyPrice = buyPrice,
                    sellPrice = sellPrice,
                    buyVolume = buyVolume,
                    sellVolume = sellVolume
                )
            }
            require(updates.map { it.levelNumber }.distinct().size == updates.size) {
                "Best-limits response contains duplicate level numbers"
            }
            ProviderResult.Success(updates, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC best-limits payload")
        }
    }

    private fun JsonObject.requiredLong(key: String): Long =
        optionalLong(key) ?: throw IllegalArgumentException("Missing field: $key")

    private fun JsonObject.optionalLong(key: String): Long? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid integer field: $key")
        require(!primitive.isString) { "Integer field must be a JSON number: $key" }
        val text = primitive.contentOrNull
            ?: throw IllegalArgumentException("Invalid integer field: $key")
        return text.toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Invalid integer field: $key")
    }

    private fun JsonObject.optionalDecimal(key: String): BigDecimal? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        require(!primitive.isString) { "Decimal field must be a JSON number: $key" }
        val text = primitive.contentOrNull
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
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
