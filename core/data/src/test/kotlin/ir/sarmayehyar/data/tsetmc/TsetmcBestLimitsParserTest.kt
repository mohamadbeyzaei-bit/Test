package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcBestLimitsParserTest {
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcBestLimitsParser()

    @Test
    fun `parses order-book updates without pretending they are a snapshot`() {
        val payload = """
            {"bestLimits":[{
              "number":1,
              "zOrdMeDem":12,
              "zOrdMeOf":8,
              "pMeDem":3150,
              "pMeOf":3160,
              "qTitMeDem":250000,
              "qTitMeOf":180000
            }]}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<List<TsetmcBestLimitUpdate>>>(
            parser.parse(payload, receivedAt)
        )
        val update = result.value.single()
        assertEquals(1, update.levelNumber)
        assertEquals(12L, update.buyOrderCount)
        assertEquals(8L, update.sellOrderCount)
        assertEquals(BigDecimal("3150"), update.buyPrice)
        assertEquals(BigDecimal("3160"), update.sellPrice)
        assertEquals(BigDecimal("250000"), update.buyVolume)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `keeps unprovided order volumes null`() {
        val payload = """
            {"bestLimits":[{"number":1,"zOrdMeDem":2,"zOrdMeOf":3,"pMeDem":100,"pMeOf":101}]}
        """.trimIndent()
        val result = assertIs<ProviderResult.Success<List<TsetmcBestLimitUpdate>>>(
            parser.parse(payload, receivedAt)
        )
        assertEquals(null, result.value.single().buyVolume)
        assertEquals(null, result.value.single().sellVolume)
    }

    @Test
    fun `accepts valid empty feed as empty updates`() {
        val result = assertIs<ProviderResult.Success<List<TsetmcBestLimitUpdate>>>(
            parser.parse("""{"bestLimits":[]}""", receivedAt)
        )
        assertEquals(emptyList(), result.value)
    }

    @Test
    fun `rejects missing level and negative counts`() {
        val missingLevel = parser.parse(
            """{"bestLimits":[{"pMeDem":100}]}""", receivedAt
        )
        val negativeCount = parser.parse(
            """{"bestLimits":[{"number":1,"zOrdMeDem":-2}]}""", receivedAt
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(missingLevel).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negativeCount).error.kind)
    }

    @Test
    fun `rejects negative prices and malformed payload`() {
        val negativePrice = parser.parse(
            """{"bestLimits":[{"number":1,"pMeDem":-100}]}""", receivedAt
        )
        val malformed = parser.parse("""{"bestLimits":[ """, receivedAt)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(negativePrice).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(malformed).error.kind)
    }

    @Test
    fun `rejects duplicate level numbers instead of merging ambiguous rows`() {
        val payload = """
            {"bestLimits":[
              {"number":1,"pMeDem":3150,"qTitMeDem":100},
              {"number":1,"pMeDem":3140,"qTitMeDem":200}
            ]}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects numeric strings in order book fields`() {
        val quotedLevel = parser.parse("""{"bestLimits":[{"number":"1","pMeDem":3150}]}""", receivedAt)
        val quotedPrice = parser.parse("""{"bestLimits":[{"number":1,"pMeDem":"3150"}]}""", receivedAt)
        val quotedCount = parser.parse("""{"bestLimits":[{"number":1,"zOrdMeDem":"12"}]}""", receivedAt)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedLevel).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedPrice).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(quotedCount).error.kind)
    }

    @Test
    fun `rejects fractional level numbers`() {
        val payload = """{"bestLimits":[{"number":1.5,"pMeDem":3150}]}"""
        val result = assertIs<ProviderResult.Failure>(parser.parse(payload, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
