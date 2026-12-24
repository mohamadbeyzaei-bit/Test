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
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Parses the detailed TSETMC trade-history response (summarize=false).
 * Cancelled rows are explicitly discarded; they must never contribute to OHLCV.
 * This parser intentionally fails closed if the cancellation flag is absent or
 * malformed, because silently retaining cancelled trades would corrupt candles.
 */
class TsetmcTradeHistoryParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true },
    private val marketZone: ZoneId = ZoneId.of("Asia/Tehran")
) {
    data class Trade(
        val time: Instant,
        val price: BigDecimal,
        val volume: Long
    )

    fun parse(
        payload: String,
        expectedInsCode: TsetmcInsCode,
        tradingDate: LocalDate,
        receivedAt: Instant
    ): ProviderResult<List<Trade>> = try {
        val root = json.parseToJsonElement(payload) as? JsonObject
            ?: return invalid(receivedAt, "TSETMC trade-history root is not an object")
        val rows = root["tradeHistory"] as? JsonArray
            ?: return invalid(receivedAt, "TSETMC response has no tradeHistory array")

        val trades = rows.mapIndexedNotNull { index, element ->
            val row = element as? JsonObject
                ?: throw IllegalArgumentException("Trade row $index is not an object")
            row.optionalPrimitive("insCode")?.let { rawCode ->
                require(parseTsetmcInsCode(rawCode) == expectedInsCode) {
                    "Trade row belongs to another instrument"
                }
            }
            val cancelled = row.requiredBoolean("canceled")
            if (cancelled) return@mapIndexedNotNull null

            val time = parseTradeTime(row.requiredLong("hEven"), tradingDate)
            val price = row.requiredDecimal("pTran")
            val volume = row.requiredLong("qTitTran")
            require(price.signum() > 0) { "Trade price must be positive" }
            require(volume > 0) { "Trade volume must be positive" }
            Trade(time, price, volume)
        }.sortedBy { it.time }

        require(trades.all { !it.time.isAfter(receivedAt.plus(Duration.ofMinutes(5))) }) {
            "Trade history contains a future timestamp"
        }
        ProviderResult.Success(trades, receivedAt)
    } catch (_: Exception) {
        invalid(receivedAt, "Malformed TSETMC detailed trade-history payload")
    }

    /** Aggregate real trades into fixed local-session buckets without synthetic bars. */
    fun toCandles(
        trades: List<Trade>,
        instrumentId: InstrumentId,
        interval: CandleInterval
    ): List<MarketCandle> {
        val minutes = when (interval) {
            CandleInterval.FIVE_MINUTES -> 5L
            CandleInterval.ONE_HOUR -> 60L
            CandleInterval.THREE_HOURS -> 180L
            else -> throw IllegalArgumentException("Unsupported intraday candle interval: $interval")
        }
        val bucketMillis = Duration.ofMinutes(minutes).toMillis()
        return trades.groupBy { trade ->
            val local = trade.time.atZone(marketZone)
            val dayStart = local.toLocalDate().atStartOfDay(marketZone).toInstant()
            val elapsed = Duration.between(dayStart, trade.time).toMillis()
            dayStart.plusMillis((elapsed / bucketMillis) * bucketMillis)
        }.toSortedMap().map { (openTime, rows) ->
            val ordered = rows.sortedBy { it.time }
            val prices = ordered.map { it.price }
            MarketCandle(
                instrumentId = instrumentId,
                interval = interval,
                openTime = openTime,
                closeTime = openTime.plusMillis(bucketMillis),
                open = prices.first(),
                high = prices.maxOrNull()!!,
                low = prices.minOrNull()!!,
                close = prices.last(),
                volume = ordered.sumOf { it.volume },
                source = "TSETMC_TRADE_HISTORY"
            )
        }
    }

    private fun parseTradeTime(raw: Long, date: LocalDate): Instant {
        require(raw in 0..235959) { "Invalid TSETMC trade time" }
        val text = raw.toString().padStart(6, '0')
        val time = LocalTime.parse(text, DateTimeFormatter.ofPattern("HHmmss"))
        return date.atTime(time).atZone(marketZone).toInstant()
    }

    private fun JsonObject.optionalPrimitive(key: String): String? {
        val value = this[key] ?: return null
        if (value == JsonNull) return null
        return (value as? JsonPrimitive)?.contentOrNull
            ?: throw IllegalArgumentException("Invalid primitive field: $key")
    }

    private fun JsonObject.requiredBoolean(key: String): Boolean {
        val value = this[key] as? JsonPrimitive
            ?: throw IllegalArgumentException("Missing boolean field: $key")
        require(value.isString.not()) { "Boolean field must not be a string: $key" }
        return value.boolean
    }

    private fun JsonObject.requiredLong(key: String): Long =
        requiredNumberText(key).toBigDecimalOrNull()?.longValueExact()
            ?: throw IllegalArgumentException("Missing or invalid integer field: $key")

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
