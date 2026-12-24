package ir.sarmayehyar.data.codal

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object CodalSearchUrl {
    private const val BASE = "https://search.codal.ir/api/search/v2/q"

    fun build(query: CodalDisclosureSearchQuery): String {
        val params = linkedMapOf(
            "Symbol" to query.normalizedSymbol,
            "PageNumber" to query.page.toString()
        )
        query.letterTypeCode?.let { params["LetterType"] = it.toString() }
        query.fromDate?.let { params["FromDate"] = it.value }
        query.throughDate?.let { params["ToDate"] = it.value }
        query.includeChildren?.let { params["Childs"] = it.toString() }
        params["search"] = "true"
        return BASE + "?" + params.entries.joinToString("&") { (key, value) ->
            "${key}=${URLEncoder.encode(value, StandardCharsets.UTF_8)}"
        }
    }
}
