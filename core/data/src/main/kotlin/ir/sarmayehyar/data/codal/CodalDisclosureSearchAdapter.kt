package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.time.Instant

class CodalDisclosureSearchAdapter(
    private val client: CodalRawClient,
    private val parser: CodalDisclosureSearchParser = CodalDisclosureSearchParser(),
    private val clock: () -> Instant = Instant::now
) : CodalDisclosureSearchProvider, CodalDisclosureSearchPageProvider {
    override fun search(query: CodalDisclosureSearchQuery): ProviderResult<List<CodalDisclosureSummary>> =
        when (val page = searchPage(query)) {
            is ProviderResult.Success -> ProviderResult.Success(page.value.letters, page.receivedAt)
            is ProviderResult.Failure -> page
        }

    override fun searchPage(query: CodalDisclosureSearchQuery): ProviderResult<CodalDisclosureSearchPage> {
        val requestedAt = clock()
        return when (val response = client.get(CodalSearchUrl.build(query))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> parser.parsePage(response.value, response.receivedAt)
        }
    }
}
