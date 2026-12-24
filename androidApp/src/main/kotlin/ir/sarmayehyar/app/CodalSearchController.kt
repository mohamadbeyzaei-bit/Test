package ir.sarmayehyar.app

import ir.sarmayehyar.data.codal.CodalDisclosureSearchPage
import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.codal.CodalDisclosureSummary
import ir.sarmayehyar.data.provider.ProviderResult
import java.util.concurrent.atomic.AtomicBoolean

fun interface CodalSearchGateway {
    fun searchPage(query: CodalDisclosureSearchQuery, callback: (ProviderResult<CodalDisclosureSearchPage>) -> Unit)
}

data class CodalSearchUiState(
    val rows: List<CodalDisclosureSummary> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val page: Int = 0,
    val total: Int = 0,
    val receivedCount: Int = 0,
    val hasNextPage: Boolean = false
)

class CodalSearchController(
    private val gateway: CodalSearchGateway,
    private val onStateChanged: (CodalSearchUiState) -> Unit
) {
    private val lock = Any()
    private var generation = 0L
    private var activeSymbol: String? = null
    private var disposed = false
    private var state = CodalSearchUiState()

    fun search(symbol: String) {
        if (synchronized(lock) { disposed }) return
        val normalized = symbol.trim()
        if (normalized.isEmpty()) {
            invalidate()
            publish(CodalSearchUiState(error = "نماد معتبر نیست"))
            return
        }
        val token = synchronized(lock) {
            if (disposed) return
            generation += 1
            activeSymbol = normalized
            state = CodalSearchUiState(loading = true)
            generation
        }
        onStateChanged(CodalSearchUiState(loading = true))
        requestPage(normalized, 1, token, append = false)
    }

    fun loadNextPage() {
        val request = synchronized(lock) {
            if (disposed || state.loading || state.loadingMore || !state.hasNextPage) return
            val symbol = activeSymbol ?: return
            val nextPage = state.page + 1
            state = state.copy(loadingMore = true, error = null)
            Triple(symbol, nextPage, generation)
        }
        onStateChanged(stateSnapshot())
        requestPage(request.first, request.second, request.third, append = true)
    }

    private fun requestPage(symbol: String, page: Int, token: Long, append: Boolean) {
        val completed = AtomicBoolean(false)
        try {
            gateway.searchPage(CodalDisclosureSearchQuery(symbol = symbol, page = page)) { response ->
                if (!completed.compareAndSet(false, true)) return@searchPage
                val nextState = synchronized(lock) {
                    if (disposed || token != generation || activeSymbol != symbol) {
                        null
                    } else {
                        when (response) {
                            is ProviderResult.Success -> {
                                val received = response.value
                                if (received.page != page) {
                                    state.copy(
                                        loading = false,
                                        loadingMore = false,
                                        error = "شماره صفحه پاسخ کدال با درخواست مطابقت ندارد"
                                    ).also { state = it }
                                } else {
                                    val combined = if (append) {
                                        (state.rows + received.letters).distinctBy { it.tracingNumber }
                                    } else {
                                        received.letters.distinctBy { it.tracingNumber }
                                    }
                                    val receivedCount = combined.size
                                    CodalSearchUiState(
                                        rows = combined,
                                        page = received.page,
                                        total = received.total,
                                        receivedCount = receivedCount,
                                        hasNextPage = received.letters.isNotEmpty() &&
                                            receivedCount < received.total && received.page < MAX_PAGES,
                                        error = if (combined.isEmpty()) "اطلاعیه‌ای برای این نماد پیدا نشد" else null
                                    ).also { state = it }
                                }
                            }
                            is ProviderResult.Failure -> state.copy(
                                loading = false,
                                loadingMore = false,
                                error = response.error.message
                            ).also { state = it }
                        }
                    }
                }
                if (nextState != null) onStateChanged(nextState)
            }
        } catch (_: Exception) {
            if (!completed.compareAndSet(false, true)) return
            val nextState = synchronized(lock) {
                if (disposed || token != generation || activeSymbol != symbol) {
                    null
                } else {
                    state.copy(
                        loading = false,
                        loadingMore = false,
                        error = "دریافت اطلاعات کدال ناموفق بود"
                    ).also { state = it }
                }
            }
            if (nextState != null) onStateChanged(nextState)
        }
    }

    fun invalidate() {
        synchronized(lock) {
            generation += 1
            activeSymbol = null
            state = CodalSearchUiState()
        }
        onStateChanged(CodalSearchUiState())
    }

    fun dispose() {
        synchronized(lock) {
            generation += 1
            activeSymbol = null
            disposed = true
        }
    }

    private fun stateSnapshot(): CodalSearchUiState = synchronized(lock) { state }

    private companion object {
        const val MAX_PAGES = 100
    }

    private fun publish(next: CodalSearchUiState) {
        synchronized(lock) { state = next }
        onStateChanged(next)
    }
}
