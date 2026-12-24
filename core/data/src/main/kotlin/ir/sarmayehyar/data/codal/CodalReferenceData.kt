package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderFailure
import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant

/** A normalized row from Codal's public reference-data endpoints. */
data class CodalReferenceEntry(
    val code: String?,
    val name: String,
    val symbol: String? = null,
    val industryCode: String? = null
) {
    init {
        require(name.isNotBlank())
        require(code == null || code.isNotBlank())
        require(symbol == null || symbol.isNotBlank())
        require(industryCode == null || industryCode.isNotBlank())
    }
}

/** Reference catalogs are separate from filing search and are safe to cache for long periods. */
class CodalReferenceDataClient(
    private val client: CodalRawClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = false },
    private val clock: () -> Instant = Instant::now
) {
    fun companies(): ProviderResult<List<CodalReferenceEntry>> =
        entries(CodalReferenceDataUrl.companies())

    fun categories(): ProviderResult<List<CodalReferenceEntry>> =
        entries(CodalReferenceDataUrl.categories())

    fun industryGroups(): ProviderResult<List<CodalReferenceEntry>> =
        entries(CodalReferenceDataUrl.industryGroups())

    fun auditors(): ProviderResult<List<CodalReferenceEntry>> =
        entries(CodalReferenceDataUrl.auditors())

    fun financialYears(symbol: String): ProviderResult<List<CodalJalaliDate>> {
        if (symbol.isBlank()) return invalid("Codal financial-year lookup requires a symbol")
        return when (val response = client.get(CodalReferenceDataUrl.financialYears(symbol))) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> try {
                val array = findArray(json.parseToJsonElement(response.value))
                    ?: return invalid("Codal financial-year response is not an array", response.receivedAt)
                val dates = array.map { item ->
                    val value = when (item) {
                        is JsonPrimitive -> item.contentOrNull
                        is JsonObject -> firstString(item, "YearEndToDate", "FinancialYear", "Date", "Value")
                        else -> null
                    }?.let(::normalizeDigits)?.take(10)
                        ?: throw IllegalArgumentException("Invalid Codal financial-year row")
                    CodalJalaliDate(value)
                }.distinct()
                ProviderResult.Success(dates, response.receivedAt)
            } catch (_: Exception) {
                invalid("Malformed Codal financial-year response", response.receivedAt)
            }
        }
    }

    private fun entries(url: String): ProviderResult<List<CodalReferenceEntry>> {
        return when (val response = client.get(url)) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> try {
                val array = findArray(json.parseToJsonElement(response.value))
                    ?: return invalid("Codal reference response is not an array", response.receivedAt)
                val rows = array.map { item ->
                    val row = item as? JsonObject
                        ?: throw IllegalArgumentException("Invalid Codal reference row")
                    val name = firstString(
                        row, "CompanyName", "CategoryName", "IndustryGroupName",
                        "AuditorName", "Name", "Title", "Description"
                    )?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("Codal reference row has no name")
                    CodalReferenceEntry(
                        code = firstString(row, "Code", "Id", "ID", "CategoryId", "IndustryGroupCode", "Value"),
                        name = name,
                        symbol = firstString(row, "Symbol", "Ticker"),
                        industryCode = firstString(row, "ISIC", "Isic", "IndustryCode")
                    )
                }
                ProviderResult.Success(rows, response.receivedAt)
            } catch (_: Exception) {
                invalid("Malformed Codal reference response", response.receivedAt)
            }
        }
    }

    private fun findArray(element: JsonElement): JsonArray? {
        if (element is JsonArray) return element
        val root = element as? JsonObject ?: return null
        sequenceOf("Data", "Result", "Items", "Companies", "Categories", "IndustryGroups", "Auditors")
            .forEach { key -> (root.valueIgnoreCase(key) as? JsonArray)?.let { return it } }
        return root.values.firstOrNull { it is JsonArray } as? JsonArray
    }

    private fun firstString(row: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val value = row.valueIgnoreCase(key) ?: continue
            if (value == JsonNull) continue
            val primitive = value as? JsonPrimitive ?: continue
            primitive.contentOrNull?.let { return it }
        }
        return null
    }

    private fun JsonObject.valueIgnoreCase(key: String): JsonElement? =
        entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(when (ch) {
                in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                else -> ch
            })
        }
    }

    private fun invalid(message: String, at: Instant = clock()) = ProviderResult.Failure(
        ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD, message, at, false)
    )
}

object CodalReferenceDataUrl {
    private const val BASE = "https://search.codal.ir/api/search/v1"

    fun companies() = "$BASE/companies"
    fun categories() = "$BASE/categories"
    fun industryGroups() = "$BASE/IndustryGroup"
    fun auditors() = "$BASE/auditors"
    fun financialYears(symbol: String): String {
        require(symbol.isNotBlank()) { "Symbol must not be blank" }
        val encoded = URLEncoder.encode(symbol.trim(), StandardCharsets.UTF_8)
        return "$BASE/financialYears?Symbol=$encoded"
    }
}
