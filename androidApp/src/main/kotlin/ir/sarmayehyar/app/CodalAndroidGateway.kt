package ir.sarmayehyar.app

import android.os.Handler
import android.os.Looper
import ir.sarmayehyar.data.codal.CodalDisclosureSearchAdapter
import ir.sarmayehyar.data.codal.CodalDocumentClient
import ir.sarmayehyar.data.codal.CodalDisclosureSearchPage
import ir.sarmayehyar.data.codal.CodalDisclosureSearchQuery
import ir.sarmayehyar.data.codal.CodalHttpResponse
import ir.sarmayehyar.data.codal.CodalHttpTransport
import ir.sarmayehyar.data.codal.CodalRawClient
import ir.sarmayehyar.data.codal.CodalReferenceDataClient
import ir.sarmayehyar.data.codal.CodalStatementSheet
import ir.sarmayehyar.data.codal.CodalStatementSheetClient
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialsClient
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.codal.CodalStatementSheetLoader
import ir.sarmayehyar.data.codal.CodalReferenceEntry
import ir.sarmayehyar.data.codal.CodalJalaliDate
import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Native Android Codal search gateway. Network work never runs on the UI thread. */
class CodalAndroidGateway(
    private val worker: ExecutorService = Executors.newSingleThreadExecutor(),
    private val mainHandler: Handler = Handler(Looper.getMainLooper())
) : AutoCloseable, CodalSearchGateway {
    private val transport = CodalHttpTransport { address, headers ->
        var current = URI(address)
        var redirects = 0
        while (true) {
            val host = current.host?.lowercase() ?: throw java.io.IOException("Invalid Codal host")
            require(current.scheme.equals("https", true) && current.userInfo == null &&
                current.fragment == null && (current.port == -1 || current.port == 443) &&
                (host == "search.codal.ir" ||
                    host == "www.codal.ir" ||
                    host == "codal.ir" ||
                    host == "excel.codal.ir")) {
                    "Blocked Codal redirect destination"
                }
            val connection = (current.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                useCaches = false
                instanceFollowRedirects = false
                connectTimeout = 30000
                readTimeout = 45000
                setRequestProperty("Accept", headers["Accept"] ?: "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("Cache-Control", "no-cache")
                setRequestProperty("Referer", "https://codal.ir/")
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val location = connection.getHeaderField("Location")
                        ?: throw java.io.IOException("Codal redirect has no Location header")
                    if (redirects >= 3) throw java.io.IOException("Too many Codal redirects")
                    current = current.resolve(location)
                    redirects++
                } else {
                    val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 2_000_000) throw java.io.IOException("Codal response exceeds 2 MB")
                            output.write(buffer, 0, count)
                        }
                        output.toString(Charsets.UTF_8.name())
                    } ?: ""
                    return@CodalHttpTransport CodalHttpResponse(status, body, Instant.now(), connection.contentType)
                }
            } finally {
                connection.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw java.io.IOException("Codal request did not complete")
    }
    private val client = CodalRawClient(transport, minRequestIntervalMillis = 1500)
    private val search = CodalDisclosureSearchAdapter(client)
    private val referenceData = CodalReferenceDataClient(client)
    private val statementSheets = CodalStatementSheetClient(CodalDocumentClient(transport))
    private val quarterlyFinancials = CodalQuarterlyFinancialsClient(
        search = search,
        sheets = CodalStatementSheetLoader { url, sheetId -> statementSheets.loadSheet(url, sheetId) }
    )
    private val closed = AtomicBoolean(false)

    override fun searchPage(
        query: CodalDisclosureSearchQuery,
        callback: (ProviderResult<CodalDisclosureSearchPage>) -> Unit
    ) {
        if (closed.get()) return
        if (query.symbol.isBlank()) {
            dispatchResult(callback, failure("نماد معتبر نیست"))
            return
        }
        submit(callback, maxAttempts = 3) {
            search.searchPage(query.copy(symbol = query.symbol.trim()))
        }
    }

    fun loadReportPage(url: String, callback: (ProviderResult<String>) -> Unit) =
        submit(callback) { CodalDocumentClient(transport).get(url) }

    fun loadStatementSheet(url: String, sheetId: Int, callback: (ProviderResult<CodalStatementSheet>) -> Unit) =
        submit(callback) { statementSheets.loadSheet(url, sheetId) }

    fun loadQuarterlyFinancials(
        symbol: String,
        callback: (ProviderResult<CodalQuarterlyFinancialHistory>) -> Unit
    ) = submit(callback) { quarterlyFinancials.loadEightQuarters(symbol) }

    fun loadCompanies(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) =
        submit(callback) { referenceData.companies() }

    fun loadCategories(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) =
        submit(callback) { referenceData.categories() }

    fun loadIndustryGroups(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) =
        submit(callback) { referenceData.industryGroups() }

    fun loadAuditors(callback: (ProviderResult<List<CodalReferenceEntry>>) -> Unit) =
        submit(callback) { referenceData.auditors() }

    fun loadFinancialYears(symbol: String, callback: (ProviderResult<List<CodalJalaliDate>>) -> Unit) =
        submit(callback) { referenceData.financialYears(symbol) }

    /**
     * All Codal operations share one bounded executor path. Only explicitly
     * retryable failures are retried; multi-document financial-history loads
     * are not replayed wholesale. Rejected submissions are reported to callers.
     */
    private fun <T> submit(
        callback: (ProviderResult<T>) -> Unit,
        maxAttempts: Int = 1,
        request: () -> ProviderResult<T>
    ) {
        require(maxAttempts in 1..3)
        if (closed.get()) return
        try {
            worker.execute {
                if (closed.get()) return@execute
                val result = executeWithRetry(maxAttempts, request)
                if (result != null) dispatchResult(callback, result)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            if (!closed.get()) dispatchResult(callback, failure("درخواست کدال در صف اجرا قرار نگرفت"))
        }
    }

    private fun <T> executeWithRetry(
        maxAttempts: Int,
        request: () -> ProviderResult<T>
    ): ProviderResult<T>? {
        for (attempt in 0 until maxAttempts) {
            if (closed.get()) return null
            if (Thread.currentThread().isInterrupted) return failure("درخواست کدال لغو شد")
            val result = try {
                request()
            } catch (_: Exception) {
                failure("دریافت اطلاعات کدال ناموفق بود")
            }
            val providerFailure = result as? ProviderResult.Failure ?: return result
            if (!providerFailure.error.retryable || attempt == maxAttempts - 1) return result
            try {
                Thread.sleep(if (attempt == 0) 2_000L else 5_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return failure("درخواست کدال متوقف شد")
            }
        }
        return failure("دریافت اطلاعات کدال ناموفق بود")
    }

    private fun <T> dispatchResult(
        callback: (ProviderResult<T>) -> Unit,
        result: ProviderResult<T>
    ) {
        if (!closed.get()) {
            mainHandler.post { if (!closed.get()) callback(result) }
        }
    }

    private fun <T> failure(message: String): ProviderResult<T> =
        ProviderResult.Failure(
            ProviderFailure(ProviderFailureKind.UNKNOWN, message, Instant.now(), retryable = false)
        )

    override fun close() {
        if (closed.compareAndSet(false, true)) worker.shutdownNow()
    }
}
