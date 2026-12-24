package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.MarketWatchProvider
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult

/** Fetches the market in one bulk request; no per-symbol request fan-out. */
class TsetmcMarketWatchProvider(
    private val client: TsetmcRawClient,
    private val parser: TsetmcMarketWatchParser = TsetmcMarketWatchParser()
) : MarketWatchProvider {
    override fun fetchMarketWatch(query: MarketWatchQuery): ProviderResult<List<MarketWatchQuote>> {
        val url = TsetmcEndpoints.marketWatch(
            market = query.market,
            hEven = query.hEven,
            refId = query.refId,
            withBestLimits = query.withBestLimits,
            showTraded = query.showTraded
        )
        return when (val response = client.get(url)) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> parser.parse(response.value, response.receivedAt)
        }
    }
}
