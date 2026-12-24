package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.data.provider.ProviderFailureKind
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class TsetmcClientTypeSnapshotParserTest {
    private val receivedAt = Instant.parse("2026-12-22T10:00:00Z")
    private val parser = TsetmcClientTypeSnapshotParser()

    private fun payload(
        naturalBuyVolume: String = "1200",
        legalBuyVolume: String = "800",
        naturalSellVolume: String = "900",
        legalSellVolume: String = "1100",
        naturalBuyCount: Int = 24,
        legalBuyCount: Int = 5,
        naturalSellCount: Int = 18,
        legalSellCount: Int = 7
    ) = """
        {"clientType":{
          "buy_I_Volume":$naturalBuyVolume,
          "buy_N_Volume":$legalBuyVolume,
          "sell_I_Volume":$naturalSellVolume,
          "sell_N_Volume":$legalSellVolume,
          "buy_CountI":$naturalBuyCount,
          "buy_CountN":$legalBuyCount,
          "sell_CountI":$naturalSellCount,
          "sell_CountN":$legalSellCount,
          "buy_DDD_Volume":0,
          "buy_CountDDD":0
        }}
    """.trimIndent()

    @Test
    fun `parses snapshot using current endpoint field names`() {
        val result = assertIs<ProviderResult.Success<TsetmcClientTypeSnapshot>>(
            parser.parse(payload(), receivedAt)
        )
        assertEquals(BigDecimal("1200"), result.value.naturalBuyVolume)
        assertEquals(BigDecimal("1100"), result.value.legalSellVolume)
        assertEquals(24L, result.value.naturalBuyCount)
        assertEquals(7L, result.value.legalSellCount)
        assertEquals(receivedAt, result.receivedAt)
    }

    @Test
    fun `preserves zero values without assigning no-trade semantics`() {
        val result = assertIs<ProviderResult.Success<TsetmcClientTypeSnapshot>>(
            parser.parse(payload("0", "0", "0", "0", 0, 0, 0, 0), receivedAt)
        )
        assertEquals(BigDecimal.ZERO, result.value.naturalBuyVolume)
        assertEquals(0L, result.value.naturalBuyCount)
    }

    @Test
    fun `rejects history count field names instead of silently accepting a different schema`() {
        val historyShape = """
            {"clientType":{
              "buy_I_Volume":100,"buy_N_Volume":50,
              "sell_I_Volume":40,"sell_N_Volume":60,
              "buy_I_Count":10,"buy_N_Count":2,
              "sell_I_Count":8,"sell_N_Count":3
            }}
        """.trimIndent()
        val result = assertIs<ProviderResult.Failure>(parser.parse(historyShape, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing required field rather than defaulting to zero`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse(payload().replace("\"sell_CountN\":7,", ""), receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects negative volumes`() {
        val result = assertIs<ProviderResult.Failure>(
            parser.parse(payload(naturalBuyVolume = "-1"), receivedAt)
        )
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects quoted numeric volume and count fields`() {
        val quotedVolume = payload().replace("\"buy_I_Volume\":1200", "\"buy_I_Volume\":\"1200\"")
        val quotedCount = payload().replace("\"buy_CountI\":24", "\"buy_CountI\":\"24\"")
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(quotedVolume, receivedAt)).error.kind)
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, assertIs<ProviderResult.Failure>(parser.parse(quotedCount, receivedAt)).error.kind)
    }

    @Test
    fun `rejects fractional counts`() {
        val malformed = payload().replace("\"buy_CountI\":24", "\"buy_CountI\":24.5")
        val result = assertIs<ProviderResult.Failure>(parser.parse(malformed, receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }

    @Test
    fun `rejects missing client type object`() {
        val result = assertIs<ProviderResult.Failure>(parser.parse("{}", receivedAt))
        assertEquals(ProviderFailureKind.INVALID_PAYLOAD, result.error.kind)
    }
}
