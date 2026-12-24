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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** Parser for the observed Codal v2/q JSON envelope. */
class CodalDisclosureSearchParser(
    private val json: Json = Json { isLenient = false; ignoreUnknownKeys = true }
) {
    fun parse(payload: String, receivedAt: Instant): ProviderResult<List<CodalDisclosureSummary>> =
        when (val page = parsePage(payload, receivedAt)) {
            is ProviderResult.Success -> ProviderResult.Success(page.value.letters, page.receivedAt)
            is ProviderResult.Failure -> page
        }

    fun parsePage(payload: String, receivedAt: Instant): ProviderResult<CodalDisclosureSearchPage> = try {
        val raw = payload.trim().removePrefix("\uFEFF").trim()
        val unwrapped = raw.removePrefix(")]}',").removePrefix(")]}'").trim()
        val jsonBody = unwrapJsonp(unwrapped)
        val root = json.parseToJsonElement(jsonBody) as? JsonObject
            ?: return invalid(receivedAt, "Codal search root is not an object")
        val envelope = findEnvelope(root)
            ?: return invalid(receivedAt, "Codal search response has no Letters array")

        val total = envelope.intValue("Total")
            ?: return invalid(receivedAt, "Codal search response has no Total")
        val page = envelope.intValue("Page")
            ?: return invalid(receivedAt, "Codal search response has no Page")
        val isAttacker = envelope.booleanValue("IsAttacker")
        val letters = envelope.valueIgnoreCase("Letters") as? JsonArray
            ?: return invalid(receivedAt, "Codal search response has no Letters array")

        val parsed = letters.mapIndexed { index, item ->
            val row = item as? JsonObject
                ?: throw IllegalArgumentException("Codal letter $index is not an object")
            val tracingNo = row.longValue("TracingNo")
                ?: throw IllegalArgumentException("Codal letter $index has no TracingNo")
            val symbol = row.stringValue("Symbol")
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Codal letter $index has no Symbol")
            val title = row.stringValue("Title", "LetterTitle")
                ?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Codal letter $index has no Title")
            val dateText = row.stringValue("PublishDateTime")
                ?.takeIf { it.isNotBlank() }
                ?: row.stringValue("SentDateTime")?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("Codal letter $index has no publication date")
            val jalaliDate = normalizeDigits(dateText).take(10)
            val letterType = row.intValue("LetterType")
            val url = row.stringValue("Url", "LetterUrl", "UrlAddress")
            CodalDisclosureSummary(
                tracingNumber = tracingNo,
                symbol = symbol,
                title = title,
                publishedDate = CodalJalaliDate(jalaliDate),
                letterTypeCode = letterType,
                url = url,
                publishedDateTime = dateText
            )
        }
        ProviderResult.Success(
            CodalDisclosureSearchPage(total = total, page = page, letters = parsed, isAttacker = isAttacker),
            receivedAt
        )
    } catch (error: Exception) {
        invalid(receivedAt, "Malformed Codal search response")
    }

    /** Supports a small, bounded set of common response wrappers without arbitrary recursion. */
    private fun findEnvelope(root: JsonObject): JsonObject? {
        var current = root
        repeat(4) {
            if (current.valueIgnoreCase("Letters") is JsonArray) return current
            val nested = sequenceOf("Data", "Result", "Response", "Payload")
                .mapNotNull { current.valueIgnoreCase(it) as? JsonObject }
                .firstOrNull()
                ?: return null
            current = nested
        }
        return current.takeIf { it.valueIgnoreCase("Letters") is JsonArray }
    }

    private fun unwrapJsonp(value: String): String {
        val normalized = value.removeSuffix(";").trim()
        val open = normalized.indexOf('(')
        if (open <= 0 || !normalized.endsWith(")")) return normalized
        val prefix = normalized.substring(0, open).trim()
        if (!prefix.matches(Regex("""[A-Za-z_$][A-Za-z0-9_$.]*"""))) return normalized
        return normalized.substring(open + 1, normalized.lastIndex).trim()
    }

    private fun JsonObject.valueIgnoreCase(key: String): JsonElement? =
        entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun JsonObject.stringValue(vararg keys: String): String? {
        val value = keys.firstNotNullOfOrNull { valueIgnoreCase(it) } ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive ?: throw IllegalArgumentException("Invalid string field")
        return primitive.contentOrNull
    }

    private fun JsonObject.longValue(key: String): Long? {
        val value = valueIgnoreCase(key) ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive ?: throw IllegalArgumentException("Invalid $key")
        return primitive.content.toLongOrNull() ?: throw IllegalArgumentException("Invalid $key")
    }

    private fun JsonObject.intValue(key: String): Int? {
        val value = valueIgnoreCase(key) ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive ?: throw IllegalArgumentException("Invalid $key")
        return primitive.content.toIntOrNull() ?: throw IllegalArgumentException("Invalid $key")
    }

    private fun JsonObject.booleanValue(key: String): Boolean? {
        val value = valueIgnoreCase(key) ?: return null
        if (value == JsonNull) return null
        val primitive = value as? JsonPrimitive ?: throw IllegalArgumentException("Invalid $key")
        return primitive.booleanOrNull ?: throw IllegalArgumentException("Invalid $key")
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(
                when (ch) {
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    else -> ch
                }
            )
        }
    }

    private fun invalid(at: Instant, message: String) = ProviderResult.Failure(
        ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD, message, at, false)
    )
}
