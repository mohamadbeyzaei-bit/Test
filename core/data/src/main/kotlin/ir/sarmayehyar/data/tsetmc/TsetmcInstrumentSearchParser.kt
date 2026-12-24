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
import java.time.Instant

data class TsetmcInstrumentSearchResult(
    val insCode: TsetmcInsCode,
    val symbol: String,
    val fullName: String,
    val isin: String?,
    val marketTitle: String?
)

/**
 * Strict parser for the instrumentSearch response envelope.
 * A malformed row invalidates the payload rather than silently dropping a symbol.
 */
class TsetmcInstrumentSearchParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<List<TsetmcInstrumentSearchResult>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "TSETMC search response root is not an object")
            val rows = root["instrumentSearch"] as? JsonArray
                ?: return invalid(receivedAt, "TSETMC search response has no instrumentSearch array")

            val results = rows.mapIndexed { index, element ->
                val row = element as? JsonObject
                    ?: throw IllegalArgumentException("Search row $index is not an object")
                val code = row.primitiveText("insCode")
                    ?: throw IllegalArgumentException("Search row $index has no insCode")
                val symbol = row.string("lVal18AFC")
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("Search row $index has no symbol")
                val fullName = row.string("lVal30")
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("Search row $index has no full name")

                TsetmcInstrumentSearchResult(
                    insCode = parseTsetmcInsCode(code),
                    symbol = symbol,
                    fullName = fullName,
                    isin = row.optionalString("cIsin"),
                    marketTitle = row.optionalString("flowTitle")
                )
            }
            ProviderResult.Success(results, receivedAt)
        } catch (error: Exception) {
            invalid(receivedAt, "Malformed TSETMC instrument search payload: ${error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName}")
        }
    }

    private fun JsonObject.primitiveText(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        return value.contentOrNull
    }

    private fun JsonObject.string(key: String): String? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (!value.isString) throw IllegalArgumentException("Expected JSON string field: $key")
        return value.content
    }

    private fun JsonObject.optionalString(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid string field: $key")
        require(primitive.isString) { "Expected JSON string field: $key" }
        return primitive.content
    }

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
