package ir.sarmayehyar.app

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.domain.AperLookback
import ir.sarmayehyar.domain.AperPeakMatch
import ir.sarmayehyar.domain.AperPeakScanner
import java.time.Instant
import java.time.temporal.ChronoUnit

private val AperBg = Color(0xFF0B0E11)
private val AperPanel = Color(0xFF131722)
private val AperText = Color(0xFFE5E7EB)
private val AperMuted = Color(0xFF9298A2)
private val AperAccent = Color(0xFF26A69A)

private data class AperRow(val symbol: String, val match: AperPeakMatch)

@Composable
fun NativeAperScreen(gateway: TsetmcAndroidGateway) {
    val context = LocalContext.current
    var lookback by remember { mutableStateOf(AperLookback.TWO_YEARS) }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<AperRow>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }

    fun scan() {
        val requestId = ++generation
        scanning = true
        progress = 0
        total = 0
        rows = emptyList()
        error = null
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = true)) { marketResult ->
            if (requestId != generation) return@fetchMarketWatch
            when (marketResult) {
                is ProviderResult.Failure -> {
                    scanning = false
                    error = marketResult.error.message
                }
                is ProviderResult.Success -> {
                    val saved = context.getSharedPreferences("watchlist_v1", Context.MODE_PRIVATE)
                        .getStringSet("symbols", null)
                    val selectedSymbols = saved ?: setOf(
                        "فولاد", "فملی", "شپنا", "شتران", "خودرو",
                        "خساپا", "وبملت", "وتجارت", "شستا", "فارس"
                    )
                    val selected = marketResult.value.filter { it.symbol.trim() in selectedSymbols }
                    if (selected.isEmpty()) {
                        scanning = false
                        error = "هیچ‌یک از نمادهای دیده‌بان در پاسخ بازار پیدا نشد."
                        return@fetchMarketWatch
                    }
                    total = selected.size
                    val from = when (lookback) {
                        AperLookback.ONE_YEAR -> Instant.now().minus(400, ChronoUnit.DAYS)
                        AperLookback.TWO_YEARS -> Instant.now().minus(800, ChronoUnit.DAYS)
                        AperLookback.FULL_HISTORY -> Instant.now().minus(20 * 365L, ChronoUnit.DAYS)
                    }
                    val until = Instant.now()
                    selected.forEach { quote ->
                        gateway.fetchDailyCandles(quote.instrumentId, from, until) { candleResult ->
                            if (requestId != generation) return@fetchDailyCandles
                            when (candleResult) {
                                is ProviderResult.Success -> {
                                    val price = (quote.lastTradePrice ?: quote.closingPrice)?.toDouble()
                                    val match = AperPeakScanner.evaluate(
                                        candleResult.value,
                                        currentPrice = price,
                                        lookback = lookback
                                    )
                                    if (match != null) {
                                        rows = (rows + AperRow(quote.symbol, match))
                                            .sortedBy { it.match.gapPercent }
                                    }
                                }
                                is ProviderResult.Failure -> Unit
                            }
                            progress++
                            if (progress >= total) {
                                scanning = false
                                if (rows.isEmpty()) error = "در بازه انتخاب‌شده، نمادی با فاصله حداکثر ۷٪ از قله معتبر پیدا نشد."
                            }
                        }
                    }
                }
            }
        }
    }

    val options = listOf(AperLookback.ONE_YEAR, AperLookback.TWO_YEARS, AperLookback.FULL_HISTORY)
    Column(
        modifier = Modifier.fillMaxSize().background(AperBg).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("آپر", color = AperText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("نمادهای حداکثر ۷٪ پایین‌تر از قله معتبر", color = AperMuted, fontSize = 11.sp)
        }
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = lookback == option,
                    onClick = { lookback = option },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size)
                ) {
                    Text(
                        when (option) {
                            AperLookback.ONE_YEAR -> "۱ سال"
                            AperLookback.TWO_YEARS -> "۲ سال"
                            AperLookback.FULL_HISTORY -> "کل سابقه"
                        },
                        fontSize = 10.sp
                    )
                }
            }
        }
        Button(
            onClick = { scan() },
            enabled = !scanning,
            colors = ButtonDefaults.buttonColors(containerColor = AperAccent, contentColor = Color.Black)
        ) {
            if (scanning) {
                CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("اسکن $progress از $total")
            } else {
                Text("شروع اسکن دیده‌بان", fontWeight = FontWeight.Bold)
            }
        }
        error?.let {
            Surface(color = AperPanel, shape = RoundedCornerShape(10.dp)) {
                Text(it, color = AperMuted, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
            }
        }
        if (rows.isNotEmpty()) {
            Text("${rows.size} نماد واجد شرایط", color = AperAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(rows, key = { it.match.instrumentId.value }) { row ->
                    Surface(color = AperPanel, shape = RoundedCornerShape(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(row.symbol, color = AperText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text("قله: ${row.match.peakDate}", color = AperMuted, fontSize = 10.sp)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    "${row.match.gapPercent.formatAper()}٪ فاصله",
                                    color = AperAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text("قیمت قله: ${row.match.peakPrice.formatAper()}", color = AperMuted, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
        Text(
            "اسکن روی نمادهای دیده‌بان شخصی انجام می‌شود. تشخیص قله بر اساس پنجره ۲۱ جلسه‌ای و تعدیل قیمت تاریخی است.",
            color = AperMuted,
            fontSize = 10.sp,
            lineHeight = 16.sp
        )
    }
}

private fun Double.formatAper(): String = String.format(java.util.Locale.US, "%.2f", this)
