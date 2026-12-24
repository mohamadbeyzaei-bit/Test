package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.InstrumentId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Instant

/** Strict parser for the bulk ClosingPrice/GetMarketWatch response. */
class TsetmcMarketWatchParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<List<MarketWatchQuote>> {
        return try {
            val root = json.parseToJsonElement(payload) as? JsonObject
                ?: return invalid(receivedAt, "Market-watch response root is not an object")
            val rows = root["marketwatch"] as? JsonArray
                ?: return invalid(receivedAt, "Market-watch response has no marketwatch array")
            val quotes = rows.mapIndexed { index, element ->
                val row = element as? JsonObject
                    ?: throw IllegalArgumentException("Market-watch row $index is not an object")
                val code = row.requiredText("insCode")
                val symbol = row.requiredText("lva").trim()
                val fullName = row.requiredText("lvc").trim()
                require(symbol.isNotBlank() && fullName.isNotBlank()) {
                    "Market-watch row $index has a blank symbol or name"
                }
                MarketWatchQuote(
                    instrumentId = InstrumentId(parseTsetmcInsCode(code).value),
                    symbol = symbol,
                    fullName = fullName,
                    marketFlow = row.optionalLong("flow")?.let { Math.toIntExact(it) },
                    lastTradePrice = row.optionalDecimal("pdv"),
                    closingPrice = row.optionalDecimal("pcl"),
                    previousClose = row.optionalDecimal("py"),
                    firstPrice = row.optionalDecimal("pf"),
                    minimumPrice = row.optionalDecimal("pmn"),
                    maximumPrice = row.optionalDecimal("pmx"),
                    tradedVolume = row.optionalDecimal("qtj"),
                    tradedValueRial = row.optionalDecimal("qtc"),
                    tradeCount = row.optionalLong("ztt"),
                    baseVolume = row.optionalLong("bv"),
                    eventDate = row.optionalLong("dEven")?.let { Math.toIntExact(it) },
                    eventTime = row.optionalLong("hEven")?.let { Math.toIntExact(it) },
                    receivedAt = receivedAt
                )
            }
            require(quotes.map { it.instrumentId }.distinct().size == quotes.size) {
                "Market-watch response contains duplicate instrument codes"
            }
            ProviderResult.Success(quotes, receivedAt)
        } catch (error: Exception) {
            invalid(
                receivedAt,
                "Malformed TSETMC market-watch payload: ${error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun JsonObject.requiredText(key: String): String =
        optionalText(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing or blank field: $key")

    private fun JsonObject.optionalText(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive
            ?: throw IllegalArgumentException("Invalid text field: $key")
        return primitive.contentOrNull
    }

    private fun JsonObject.optionalDecimal(key: String): BigDecimal? {
        val text = optionalText(key)?.trim()?.takeIf { it.isNotEmpty() && it != "-" } ?: return null
        return text.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Invalid decimal field: $key")
    }

    private fun JsonObject.optionalLong(key: String): Long? {
        val text = optionalText(key)?.trim()?.takeIf { it.isNotEmpty() && it != "-" } ?: return null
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
