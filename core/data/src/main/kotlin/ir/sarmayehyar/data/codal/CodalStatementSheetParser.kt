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
import java.math.BigDecimal
import java.time.Instant

data class CodalStatementCell(
    val tableIndex: Int,
    val rowSequence: Int,
    val columnSequence: Int,
    val value: String
)

data class CodalStatementSheet(
    val sheetId: Int,
    val cells: List<CodalStatementCell>
) {
    fun findNumericValue(label: Regex): BigDecimal? = findNumericValues(label).firstOrNull()

    /**
     * Returns every numeric column to the right of the matching label cell.
     * Comparative-period columns are kept in source order; no period meaning
     * or unit is inferred from their position.
     */
    fun findNumericValues(label: Regex): List<BigDecimal> {
        val normalizedLabel = Regex(normalizeText(label.pattern), label.options)
        val orderedRows = cells.groupBy { it.tableIndex to it.rowSequence }
            .entries
            .sortedWith(compareBy({ it.key.first }, { it.key.second }))
        for ((_, row) in orderedRows) {
            val sorted = row.sortedBy { it.columnSequence }
            val labelCell = sorted.firstOrNull {
                normalizedLabel.containsMatchIn(normalizeText(it.value))
            } ?: continue
            return sorted.asSequence()
                .filter { it.columnSequence > labelCell.columnSequence }
                .mapNotNull { parseNumber(it.value) }
                .toList()
        }
        return emptyList()
    }
}

/**
 * Parses the embedded datasource object used by Codal report pages.
 * It deliberately extracts only cell coordinates and raw values; callers
 * decide which financial labels are meaningful for a particular statement.
 */
class CodalStatementSheetParser(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = false }
) {
    fun parse(
        html: String,
        sheetId: Int,
        receivedAt: Instant = Instant.now()
    ): ProviderResult<CodalStatementSheet> {
        if (sheetId !in 0..1000 || html.length > MAX_HTML_CHARS) {
            return invalid(receivedAt, "Invalid Codal sheet request or oversized report")
        }
        return try {
            val source = extractDatasource(html)
                ?: return invalid(receivedAt, "Codal report does not contain a datasource object")
            val root = json.parseToJsonElement(source) as? JsonObject
                ?: return invalid(receivedAt, "Codal datasource is not an object")
            val sheets = root.arrayIgnoreCase("sheets")
                ?: return invalid(receivedAt, "Codal datasource has no sheets array")
            val selected = sheets.getOrNull(sheetId) as? JsonObject
                ?: return invalid(receivedAt, "Codal sheet was not found")
            val tables = selected.arrayIgnoreCase("tables")
                ?: return invalid(receivedAt, "Codal sheet has no tables array")
            var totalCellCount = 0
            val cells = tables.mapIndexed { tableIndex, tableElement ->
                val table = tableElement as? JsonObject
                    ?: throw IllegalArgumentException("Invalid Codal table")
                val tableCells = table.arrayIgnoreCase("cells")
                    ?: throw IllegalArgumentException("Codal table has no cells array")
                val seenCoordinates = HashSet<Long>()
                tableCells.map { cellElement ->
                    if (++totalCellCount > MAX_CELLS) {
                        throw IllegalArgumentException("Codal sheet contains too many cells")
                    }
                    val cell = cellElement as? JsonObject
                        ?: throw IllegalArgumentException("Invalid Codal cell")
                    val row = cell.intIgnoreCase("rowSequence")
                        ?: throw IllegalArgumentException("Codal cell has no rowSequence")
                    val column = cell.intIgnoreCase("columnSequence")
                        ?: throw IllegalArgumentException("Codal cell has no columnSequence")
                    val value = cell.stringIgnoreCase("value") ?: ""
                    require(row >= 0 && column >= 0)
                    val coordinate = (row.toLong() shl 32) or (column.toLong() and 0xffffffffL)
                    require(seenCoordinates.add(coordinate)) { "Duplicate Codal cell coordinate" }
                    CodalStatementCell(tableIndex = tableIndex, rowSequence = row, columnSequence = column, value = value)
                }
            }.flatten()
            ProviderResult.Success(CodalStatementSheet(sheetId, cells), receivedAt)
        } catch (_: Exception) {
            invalid(receivedAt, "Malformed Codal statement sheet")
        }
    }

    private fun extractDatasource(html: String): String? {
        val marker = Regex("""\bvar\s+datasource\s*=""").find(html) ?: return null
        val start = html.indexOf('{', marker.range.last + 1)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        var quote = '\u0000'
        for (index in start until html.length) {
            val ch = html[index]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) inString = false
                continue
            }
            when (ch) {
                '"', '\'' -> { inString = true; quote = ch }
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return html.substring(start, index + 1)
                    if (depth < 0) return null
                }
            }
        }
        return null
    }

    private fun JsonObject.arrayIgnoreCase(key: String): JsonArray? =
        entries.firstOrNull { it.key.equals(key, true) }?.value as? JsonArray

    private fun JsonObject.intIgnoreCase(key: String): Int? =
        entries.firstOrNull { it.key.equals(key, true) }?.value
            ?.let { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() }

    private fun JsonObject.stringIgnoreCase(key: String): String? {
        val value = entries.firstOrNull { it.key.equals(key, true) }?.value ?: return null
        if (value == JsonNull) return null
        return (value as? JsonPrimitive)?.contentOrNull
    }

    private fun invalid(at: Instant, message: String) = ProviderResult.Failure(
        ProviderFailure(ProviderFailureKind.INVALID_PAYLOAD, message, at, false)
    )

    private companion object {
        const val MAX_HTML_CHARS = 8 * 1024 * 1024
        const val MAX_CELLS = 250_000
    }
}

private fun normalizeText(value: String): String = buildString(value.length) {
    value.forEach { ch ->
        when (ch) {
            '\u200c' -> Unit
            '\u200f', '\u202a', '\u202b', '\u202c', '\u202d', '\u202e' -> append(' ')
            '\u064a' -> append('\u06cc')
            '\u0643' -> append('\u06a9')
            else -> append(ch)
        }
    }
}.replace(Regex("""\s+"""), " ").trim()

private fun parseNumber(raw: String): BigDecimal? {
    val normalized = buildString(raw.length) {
        raw.forEach { ch ->
            append(
                when (ch) {
                    in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                    in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                    '٬', ',' -> '\u0000'
                    '\u2212' -> '-'
                    else -> ch
                }
            )
        }
    }.replace("\u0000", "").replace(Regex("""[\s\u200c]"""), "")
    if (normalized.isEmpty() || normalized == "-" || normalized == "—") return null
    val parenthesized = normalized.startsWith("(") && normalized.endsWith(")")
    val candidate = if (parenthesized) normalized.substring(1, normalized.length - 1) else normalized
    if (!candidate.matches(Regex("""[+-]?\d+(?:\.\d+)?"""))) return null
    return try {
        BigDecimal(candidate).let { if (parenthesized) it.negate() else it }
    } catch (_: NumberFormatException) {
        null
    }
}
