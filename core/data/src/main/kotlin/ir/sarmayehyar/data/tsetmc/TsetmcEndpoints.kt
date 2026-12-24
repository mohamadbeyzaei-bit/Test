package ir.sarmayehyar.data.tsetmc

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * TSETMC CDN endpoint catalog.
 *
 * These are route definitions only. A route being documented does not mean
 * that the upstream service is currently healthy or that its payload is valid.
 * Live availability and response schemas must be verified by adapter smoke tests.
 */
@JvmInline
value class TsetmcInsCode(val value: String) {
    init {
        require(value.matches(Regex("[0-9]{15,20}"))) {
            "TSETMC InsCode must contain 15 to 20 digits"
        }
    }
}


/**
 * TSETMC can serialize its 64-bit InsCode as a JSON number. Normalize the
 * original decimal representation without passing through Double/Long.
 */
internal fun parseTsetmcInsCode(raw: String): TsetmcInsCode {
    val value = raw.trim()
    val digits = if (value.matches(Regex("[0-9]{15,20}"))) {
        value
    } else {
        value.toBigDecimalOrNull()?.toBigIntegerExact()?.toString()
            ?: throw IllegalArgumentException("TSETMC InsCode must contain 15 to 20 digits")
    }
    return TsetmcInsCode(digits)
}

object TsetmcEndpoints {
    const val BASE_URL = "https://cdn.tsetmc.com/api/"


    fun marketWatch(
        market: Int = 0,
        hEven: Int = 0,
        refId: Int = 0,
        withBestLimits: Boolean = false,
        showTraded: Boolean = false
    ): String {
        require(market >= 0 && hEven >= 0 && refId >= 0)
        val paperTypes = (0..8).joinToString("&") { "paperTypes%5B$it%5D=${it + 1}" }
        return BASE_URL + "ClosingPrice/GetMarketWatch?market=$market&industrialGroup=&$paperTypes" +
            "&showTraded=$showTraded&withBestLimits=$withBestLimits&hEven=$hEven&RefID=$refId"
    }

    fun instrumentSearch(query: String): String {
        require(query.isNotBlank()) { "Search query must not be blank" }
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8)
            .replace("+", "%20")
        return BASE_URL + "Instrument/GetInstrumentSearch/" + encoded
    }

    fun instrumentInfo(insCode: TsetmcInsCode): String =
        BASE_URL + "Instrument/GetInstrumentInfo/" + insCode.value

    fun instrumentIdentity(insCode: TsetmcInsCode): String =
        BASE_URL + "Instrument/GetInstrumentIdentity/" + insCode.value

    fun closingPriceInfo(insCode: TsetmcInsCode): String =
        BASE_URL + "ClosingPrice/GetClosingPriceInfo/" + insCode.value

    fun dailyChart(insCode: TsetmcInsCode): String =
        BASE_URL + "ClosingPrice/GetChartData/" + insCode.value + "/D"

    fun dailyClosingPrices(insCode: TsetmcInsCode, count: Int = 0): String {
        require(count >= 0) { "Daily closing price count must not be negative" }
        return BASE_URL + "ClosingPrice/GetClosingPriceDailyList/" + insCode.value + "/" + count
    }

    /**
     * Dated TSETMC trade tape. summarize=false requests the detailed trade rows
     * needed for OHLCV aggregation; callers must still validate/cull cancelled
     * trades from the returned payload before building candles.
     */
    fun tradeHistory(
        insCode: TsetmcInsCode,
        date: LocalDate,
        summarize: Boolean = false
    ): String = BASE_URL + "Trade/GetTradeHistory/" + insCode.value + "/" +
        date.format(DateTimeFormatter.BASIC_ISO_DATE) + "/" + summarize

    fun clientType(insCode: TsetmcInsCode): String =
        BASE_URL + "ClientType/GetClientType/" + insCode.value + "/1/0"

    fun clientTypeHistory(insCode: TsetmcInsCode): String =
        BASE_URL + "ClientType/GetClientTypeHistory/" + insCode.value

    fun bestLimits(insCode: TsetmcInsCode): String =
        BASE_URL + "BestLimits/" + insCode.value

    fun bestLimitsHistory(insCode: TsetmcInsCode, date: LocalDate): String =
        BASE_URL + "BestLimits/" + insCode.value + "/" + date.format(DateTimeFormatter.BASIC_ISO_DATE)

    fun instrumentState(insCode: TsetmcInsCode, date: LocalDate): String =
        BASE_URL + "MarketData/GetInstrumentState/" + insCode.value + "/" +
            date.format(DateTimeFormatter.BASIC_ISO_DATE)
}
