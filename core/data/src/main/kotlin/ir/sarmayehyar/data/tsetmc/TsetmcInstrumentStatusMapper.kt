package ir.sarmayehyar.data.tsetmc

import ir.sarmayehyar.domain.ProviderInstrumentStatus

/**
 * Deliberately small allow-list. Only exact code/title pairs present in
 * independently captured TSETMC examples are normalized. All other states
 * remain UNKNOWN until their semantics are verified.
 */
object TsetmcInstrumentStatusMapper {
    fun map(code: String?, title: String?): ProviderInstrumentStatus =
        when (code?.trim()?.uppercase()) {
            "A" -> if (title?.trim() == "مجاز") ProviderInstrumentStatus.ACTIVE
                else ProviderInstrumentStatus.UNKNOWN
            "IS" -> if (title?.trim() == "ممنوع-متوقف") ProviderInstrumentStatus.HALTED
                else ProviderInstrumentStatus.UNKNOWN
            else -> ProviderInstrumentStatus.UNKNOWN
        }
}
