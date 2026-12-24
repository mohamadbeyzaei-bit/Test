package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant

/**
 * Current-day TSETMC client-type payload. This endpoint has a different schema
 * from ClientTypeHistory: count fields use buy_CountI/buy_CountN naming and
 * monetary values and a provider event timestamp are not present.
 *
 * Zero values are preserved as returned. TSETMC documents that this endpoint
 * may return zeros outside trading hours, so zero alone is not proof of
 * a completed no-trade session or a valid live observation.
 */
data class TsetmcClientTypeSnapshot(
    val naturalBuyVolume: BigDecimal,
    val legalBuyVolume: BigDecimal,
    val naturalSellVolume: BigDecimal,
    val legalSellVolume: BigDecimal,
    val naturalBuyCount: Long,
    val legalBuyCount: Long,
    val naturalSellCount: Long,
    val legalSellCount: Long
) {
    init {
        require(listOf(
            naturalBuyVolume, legalBuyVolume, naturalSellVolume, legalSellVolume
        ).all { it.signum() >= 0 }) { "Client type volumes must not be negative" }
        require(listOf(
            naturalBuyCount, legalBuyCount, naturalSellCount, legalSellCount
        ).all { it >= 0 }) { "Client type counts must not be negative" }
    }
}

/**
 * Strict parser for GET ClientType/GetClientType/{insCode}/1/0.
 * The response object does not carry an instrument identity or source event
 * time in the documented schema; callers must retain the requested InsCode
 * and must not manufacture an event timestamp from receivedAt.
 */
class TsetmcClientTypeSnapshotParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<TsetmcClientTypeSnapshot> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC client type snapshot root is not an object")
            val data = root["clientType"] as? JsonObject
                ?: return invalid(receivedAt, "TSETMC response has no clientType object")

            ProviderResult.Success(
                TsetmcClientTypeSnapshot(
                    naturalBuyVolume = data.decimal("buy_I_Volume"),
                    legalBuyVolume = data.decimal("buy_N_Volume"),
                    naturalSellVolume = data.decimal("sell_I_Volume"),
                    legalSellVolume = data.decimal("sell_N_Volume"),
                    naturalBuyCount = data.long("buy_CountI"),
                    legalBuyCount = data.long("buy_CountN"),
                    naturalSellCount = data.long("sell_CountI"),
                    legalSellCount = data.long("sell_CountN")
                ),
                receivedAt
            )
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC client type snapshot payload")
        }
    }

    private fun JsonObject.primitiveText(key: String): String {
        val value = this[key] as? JsonPrimitive
            ?: throw IllegalArgumentException("Missing or invalid field: $key")
        require(!value.isString) { "Expected JSON number field: $key" }
        return value.content
    }

    private fun JsonObject.decimal(key: String): BigDecimal =
        primitiveText(key).toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Missing or invalid decimal field: $key")

    private fun JsonObject.long(key: String): Long =
        primitiveText(key).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: $key")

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
