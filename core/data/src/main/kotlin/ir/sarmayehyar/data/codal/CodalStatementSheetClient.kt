package ir.sarmayehyar.data.codal

import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal

/**
 * Typed boundary for Codal's embedded statement sheets. Network retrieval and
 * parsing remain independently testable and no missing line is converted to zero.
 */
class CodalStatementSheetClient(
    private val documents: CodalDocumentClient,
    private val parser: CodalStatementSheetParser = CodalStatementSheetParser()
) {
    fun loadSheet(reportUrl: String, sheetId: Int): ProviderResult<CodalStatementSheet> {
        val url = CodalDocumentUrl.sheet(reportUrl, sheetId)
            ?: return invalidSheetUrl()
        return when (val response = documents.get(url)) {
            is ProviderResult.Failure -> response
            is ProviderResult.Success -> parser.parse(response.value, sheetId, response.receivedAt)
        }
    }

    fun findNumericValue(reportUrl: String, sheetId: Int, label: Regex): ProviderResult<BigDecimal?> =
        when (val sheet = loadSheet(reportUrl, sheetId)) {
            is ProviderResult.Failure -> sheet
            is ProviderResult.Success -> ProviderResult.Success(
                sheet.value.findNumericValue(label),
                sheet.receivedAt
            )
        }

    private fun invalidSheetUrl() = ProviderResult.Failure(
        ir.sarmayehyar.data.provider.ProviderFailure(
            ir.sarmayehyar.data.provider.ProviderFailureKind.INVALID_PAYLOAD,
            "Rejected Codal sheet URL",
            java.time.Instant.now(),
            false
        )
    )
}
