package ir.sarmayehyar.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.StockHunterCandidate
import ir.sarmayehyar.domain.CandleInterval
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HunterPanel = Color(0xFF141A20)
private val HunterMuted = Color(0xFF98A2AD)
private val HunterAccent = Color(0xFF48C9A4)
private val HunterPositive = Color(0xFF36C995)
private val HunterNegative = Color(0xFFFF7777)

@Composable
fun NativeHunterScreen(gateway: TsetmcAndroidGateway, codalGateway: CodalAndroidGateway) {
    var state by remember { mutableStateOf(HunterScanUiState()) }
    var quarterlyBySymbol by remember { mutableStateOf<Map<String, CodalQuarterlyFinancialHistory>>(emptyMap()) }
    var quarterlyLoadingSymbols by remember { mutableStateOf<Set<String>>(emptySet()) }
    var quarterlyErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var screenActive by remember { mutableStateOf(true) }
    var screenGeneration by remember { mutableStateOf(0L) }

    fun loadQuarterlyFinancials(symbol: String) {
        if (!screenActive || symbol in quarterlyLoadingSymbols) return
        val requestGeneration = screenGeneration
        quarterlyLoadingSymbols = quarterlyLoadingSymbols + symbol
        quarterlyErrors = quarterlyErrors - symbol
        // Never leave an older fundamental snapshot visible as if it were the result
        // of this refresh. A failed refresh must leave an explicit error, not stale data.
        quarterlyBySymbol = quarterlyBySymbol - symbol
        try {
            codalGateway.loadQuarterlyFinancials(symbol) { response ->
                // A callback from a previous screen lifecycle must not overwrite
                // state after this screen has been disposed and later re-entered.
                if (screenActive && screenGeneration == requestGeneration) {
                    quarterlyLoadingSymbols = quarterlyLoadingSymbols - symbol
                    when (response) {
                        is ProviderResult.Success -> quarterlyBySymbol = quarterlyBySymbol + (symbol to response.value)
                        is ProviderResult.Failure -> quarterlyErrors = quarterlyErrors + (symbol to response.error.message)
                    }
                }
            }
        } catch (_: Exception) {
            if (screenActive && screenGeneration == requestGeneration) {
                quarterlyLoadingSymbols = quarterlyLoadingSymbols - symbol
                quarterlyErrors = quarterlyErrors + (symbol to "شروع درخواست کدال ناموفق بود")
            }
        }
    }
    val controller = remember(gateway) {
        HunterScanController(gateway, onState = { state = it })
    }
    DisposableEffect(controller) {
        screenGeneration += 1
        screenActive = true
        onDispose {
            screenActive = false
            screenGeneration += 1
            quarterlyLoadingSymbols = emptySet()
            controller.dispose()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = HunterPanel),
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(15.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("شکار سهم", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "پیش‌اسکن یک‌درخواستی بازار و ارزیابی حداکثر ۸ نماد برتر؛ " +
                        "امتیاز فقط با حداقل ۱۲۱ کندل روزانه و جریان حقیقی معتبر محاسبه می‌شود.",
                    color = HunterMuted, fontSize = 11.sp, lineHeight = 19.sp
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = { controller.scan() },
                        enabled = !state.loading,
                        colors = ButtonDefaults.buttonColors(containerColor = HunterAccent)
                    ) {
                        if (state.loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.padding(end = 7.dp),
                                color = Color(0xFF08110E),
                                strokeWidth = 2.dp
                            )
                        }
                        Text(if (state.loading) "در حال اسکن..." else "شروع اسکن", color = Color(0xFF08110E))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (state.loading) "در حال ارزیابی" else "ارزیابی: ${state.evaluatedCount} · رد: ${state.skippedCount}",
                        color = HunterMuted, fontSize = 10.sp
                    )
                }
                state.error?.let { Text(it, color = HunterNegative, fontSize = 11.sp) }
                state.receivedAt?.let {
                    Text("زمان دریافت پیش‌اسکن: ${formatTimestamp(it)}", color = HunterMuted, fontSize = 10.sp)
                }
            }
        }

        if (state.candidates.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("نماد و امتیاز", color = HunterMuted, fontSize = 10.sp)
                Text("فاصله تا قله", color = HunterMuted, fontSize = 10.sp)
                Text("RSI", color = HunterMuted, fontSize = 10.sp)
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                items(state.candidates, key = { it.instrumentId.value }) { candidate ->
                    HunterCandidateRow(
                        candidate = candidate,
                        intraday = state.intradayByInstrument[candidate.instrumentId.value].orEmpty(),
                        quarterlyHistory = quarterlyBySymbol[candidate.symbol],
                        quarterlyLoading = candidate.symbol in quarterlyLoadingSymbols,
                        quarterlyError = quarterlyErrors[candidate.symbol],
                        onLoadQuarterly = { loadQuarterlyFinancials(candidate.symbol) }
                    )
                }
            }
        } else if (!state.loading && state.error == null) {
            Text("برای شروع، دکمه اسکن را بزن.", color = HunterMuted, fontSize = 11.sp,
                modifier = Modifier.padding(8.dp))
        }
    }
}

@Composable
private fun HunterCandidateRow(
    candidate: StockHunterCandidate,
    intraday: Map<CandleInterval, HunterIntradayIntervalSummary>,
    quarterlyHistory: CodalQuarterlyFinancialHistory?,
    quarterlyLoading: Boolean,
    quarterlyError: String?,
    onLoadQuarterly: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = HunterPanel), shape = RoundedCornerShape(12.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(candidate.symbol, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (candidate.validSignal) "تأیید شرایط شکست" else "نامزد؛ سیگنال تأیید نشده",
                        color = if (candidate.validSignal) HunterPositive else HunterMuted,
                        fontSize = 9.sp
                    )
                }
                Text("امتیاز ${candidate.score}", color = HunterAccent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("  ${formatDecimal(candidate.gapToPeakPercent)}٪", color = Color.White, fontSize = 11.sp)
                Text("  ${formatDecimal(candidate.rsi14)}", color = HunterMuted, fontSize = 11.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Detail("قدرت خریدار", candidate.buyerPower?.let { formatDecimal(it) } ?: "—")
                Detail("حجم نسبی", formatDecimal(candidate.volumeRatio))
                Detail("RSI ۱۴", formatDecimal(candidate.rsi14))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Detail("بازده ۱ هفته", candidate.returnOneWeekPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
                Detail("بازده ۱ ماه", candidate.returnOneMonthPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Detail("بازده ۳ ماه", candidate.returnThreeMonthsPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
                Detail("بازده ۶ ماه", candidate.returnSixMonthsPercent?.let { formatPercent(it) } ?: "—", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Detail("مقاومت", formatToman(candidate.resistance))
                Detail("حد ضرر", formatToman(candidate.suggestedStopPrice))
                Detail("فاصله تا قله", formatPercent(candidate.gapToPeakPercent))
            }
            Text(
                "ارزش معاملات: ${formatToman(candidate.turnoverRial)} تومان · " +
                    "پول حقیقی خالص: ${formatToman(candidate.netIndividualMoneyRial)} تومان",
                color = HunterMuted, fontSize = 9.sp
            )
            candidate.provenance?.let { provenance ->
                Text(
                    "دریافت بازار: ${formatTimestamp(provenance.marketWatchReceivedAt)} · " +
                        "کندل: ${formatTimestamp(provenance.candlesReceivedAt)}",
                    color = HunterMuted, fontSize = 9.sp
                )
                Text(
                    "جریان حقیقی: ${provenance.clientFlowTradingDate} · دریافت: ${formatTimestamp(provenance.clientFlowReceivedAt)}",
                    color = HunterMuted, fontSize = 9.sp
                )
            }
            Text("تحلیل مستقل درون‌روزی", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            listOf(
                CandleInterval.FIVE_MINUTES to "۵ دقیقه · ۱ روز معاملاتی",
                CandleInterval.ONE_HOUR to "۱ ساعت · ۲ روز معاملاتی",
                CandleInterval.THREE_HOURS to "۳ ساعت · ۳ روز معاملاتی"
            ).forEach { (interval, label) ->
                val summary = intraday[interval]
                val status = when {
                    summary == null -> "در انتظار داده"
                    summary.sufficientHistory -> "کافی · ${summary.candleCount} کندل"
                    else -> summary.message ?: "تاریخچه ناکافی · ${summary.candleCount} کندل"
                }
                val indicators = summary?.let {
                    "RSI: ${it.rsi14?.let(::formatDecimal) ?: "—"} · " +
                        "EMA20: ${it.ema20?.let(::formatDecimal) ?: "—"} · " +
                        "VWAP20: ${it.vwap20?.let(::formatDecimal) ?: "—"}"
                } ?: "شاخص‌ها پس از دریافت داده محاسبه می‌شوند"
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "$label · $status",
                        color = if (summary?.sufficientHistory == true) HunterPositive else HunterMuted,
                        fontSize = 9.sp
                    )
                    Text(indicators, color = HunterMuted, fontSize = 9.sp)
                    summary?.receivedAt?.let { Text("دریافت: ${formatTimestamp(it)}", color = HunterMuted, fontSize = 8.sp) }
                }
            }
            Button(
                onClick = onLoadQuarterly,
                enabled = !quarterlyLoading,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF263541))
            ) {
                if (quarterlyLoading) CircularProgressIndicator(
                    modifier = Modifier.padding(end = 7.dp), color = HunterAccent, strokeWidth = 2.dp
                )
                Text(
                    if (quarterlyLoading) "دریافت گزارش‌های کدال..."
                    else if (quarterlyHistory != null) "به‌روزرسانی تحلیل بنیادی کدال"
                    else "تحلیل بنیادی از کدال",
                    color = Color.White, fontSize = 10.sp
                )
            }
            quarterlyError?.let { Text("خطای کدال: $it", color = HunterNegative, fontSize = 9.sp) }
            quarterlyHistory?.let { history ->
                val analysis = history.analysis
                val epsGrowth = analysis.latestEpsYearOverYearGrowthPercent
                val epsStatus = when (analysis.canSlimQuarterlyEpsGrowthPass) {
                    true -> "رشد EPS بالاتر از آستانه ۲۵٪"
                    false -> "رشد EPS کمتر از آستانه ۲۵٪"
                    null -> "رشد EPS قابل ارزیابی نیست"
                }
                Text(
                    "بنیادی کدال · ${if (history.isComplete) "تاریخچهٔ ۸ فصل کامل" else "داده ناقص / نیازمند بررسی"} · " +
                        "${history.reports.size} گزارش",
                    color = if (history.isComplete) HunterPositive else HunterMuted,
                    fontSize = 10.sp, fontWeight = FontWeight.SemiBold
                )
                Text(
                    "آخرین دوره: ${history.displayReports.lastOrNull()?.periodEnd?.value ?: "—"} · " +
                        "دریافت: ${formatTimestamp(history.receivedAt)}",
                    color = HunterMuted, fontSize = 9.sp
                )
                Detail("رشد EPS فصل اخیر نسبت به سال قبل", epsGrowth?.let { "${formatDecimal(it.toDouble())}٪" } ?: "نامشخص")
                Text(
                    epsStatus,
                    color = when (analysis.canSlimQuarterlyEpsGrowthPass) {
                        true -> HunterPositive
                        false -> HunterNegative
                        null -> HunterMuted
                    },
                    fontSize = 9.sp
                )
                Text(
                    "فصل‌های متوالی: ${analysis.consecutiveQuarterCount} · " +
                        "شیت ناموفق: ${history.failedSheetCount} · صفحات جست‌وجو: ${history.searchPagesRead}",
                    color = HunterMuted, fontSize = 9.sp
                )
                history.searchError?.let { Text("تکمیل جست‌وجو: $it", color = HunterNegative, fontSize = 9.sp) }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = HunterMuted, fontSize = 9.sp)
        Text(value, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatToman(valueRial: Double): String {
    val toman = BigDecimal.valueOf(valueRial).divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP)
    return DecimalFormat("#,###").format(toman)
}

private fun formatDecimal(value: Double): String = DecimalFormat("0.00").format(value)

private fun formatPercent(value: Double): String =
    (if (value > 0.0) "+" else "") + formatDecimal(value) + "٪"

private val hunterTehranZone: ZoneId = ZoneId.of("Asia/Tehran")
private val hunterTimestampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun formatTimestamp(value: Instant): String =
    hunterTimestampFormat.withZone(hunterTehranZone).format(value)
