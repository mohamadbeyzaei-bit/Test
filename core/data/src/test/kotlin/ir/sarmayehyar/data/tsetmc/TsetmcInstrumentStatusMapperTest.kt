package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.domain.ProviderInstrumentStatus
import kotlin.test.Test
import kotlin.test.assertEquals

class TsetmcInstrumentStatusMapperTest {
    @Test
    fun `maps permitted state only when code and title agree`() {
        assertEquals(ProviderInstrumentStatus.ACTIVE, TsetmcInstrumentStatusMapper.map("A ", "مجاز"))
        assertEquals(ProviderInstrumentStatus.UNKNOWN, TsetmcInstrumentStatusMapper.map("A", "ممنوع"))
    }

    @Test
    fun `maps captured forbidden stopped state only when code and title agree`() {
        assertEquals(ProviderInstrumentStatus.HALTED, TsetmcInstrumentStatusMapper.map("IS", "ممنوع-متوقف"))
        assertEquals(ProviderInstrumentStatus.UNKNOWN, TsetmcInstrumentStatusMapper.map("IS", "مجاز"))
    }

    @Test
    fun `keeps unverified and missing codes unknown`() {
        listOf("B", "M", "AS", "MS", "AG", "MG", null, "").forEach { code ->
            assertEquals(ProviderInstrumentStatus.UNKNOWN, TsetmcInstrumentStatusMapper.map(code, "مجاز"))
        }
    }

    @Test
    fun `keeps missing or variant titles unknown`() {
        assertEquals(ProviderInstrumentStatus.UNKNOWN, TsetmcInstrumentStatusMapper.map("A", null))
        assertEquals(ProviderInstrumentStatus.UNKNOWN, TsetmcInstrumentStatusMapper.map("IS", "ممنوع - متوقف"))
    }
}
