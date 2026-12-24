package ir.sarmayehyar.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MarketsBg = Color(0xFF0B0E11)
private val MarketsPanel = Color(0xFF131722)
private val MarketsText = Color(0xFFE5E7EB)
private val MarketsMuted = Color(0xFF9298A2)
private val MarketsUp = Color(0xFF26A69A)
private val MarketsDown = Color(0xFFFF7777)

@Composable
fun NativeMarketsScreen(gateway: TsetmcAndroidGateway) {
    var quotes by remember { mutableStateOf<List<MarketWatchQuote>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshedAt by remember { mutableStateOf<String?>(null) }

    fun refresh() {
        loading = true
        error = null
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = true)) { result ->
            loading = false
            when (result) {
                is ProviderResult.Success -> {
                    quotes = result.value
                    refreshedAt = result.value.maxOfOrNull { it.receivedAt }?.atZone(ZoneId.of("Asia/Tehran"))
                        ?.format(DateTimeFormatter.ofPattern("yyyy/MM/dd  HH:mm:ss"))
                    if (result.value.isEmpty()) error = "در حال حاضر داده‌ای از دیده‌بان بازار دریافت نشد."
                }
                is ProviderResult.Failure -> error = result.error.message
            }
        }
    }

    LaunchedEffect(gateway) { refresh() }

    val ordered = quotes.sortedByDescending { percentChange(it) ?: BigDecimal("-100000") }
    val advances = quotes.count { (percentChange(it) ?: BigDecimal.ZERO).signum() > 0 }
    val declines = quotes.count { (percentChange(it) ?: BigDecimal.ZERO).signum() < 0 }

    Column(
        modifier = Modifier.fillMaxSize().background(MarketsBg).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("بازارها", color = MarketsText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("دیده‌بان زنده نمادها از TSETMC", color = MarketsMuted, fontSize = 11.sp)
            }
            Button(
                onClick = { refresh() },
                enabled = !loading,
                colors = ButtonDefaults.buttonColors(containerColor = MarketsUp, contentColor = Color.Black)
            ) {
                if (loading) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp)
                else Text("به‌روزرسانی", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        Surface(color = MarketsPanel, shape = RoundedCornerShape(15.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MarketSummary("نمادها", quotes.size.toString(), MarketsText)
                MarketSummary("مثبت", advances.toString(), MarketsUp)
                MarketSummary("منفی", declines.toString(), MarketsDown)
            }
        }

        refreshedAt?.let {
            Text("آخرین دریافت: $it · زمان تهران", color = MarketsMuted, fontSize = 10.sp)
        }
        error?.let {
            Surface(color = MarketsPanel, shape = RoundedCornerShape(12.dp)) {
                Text(it, color = MarketsDown, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
            }
        }

        if (quotes.isEmpty() && loading) {
            Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = MarketsUp)
                Text("دریافت اطلاعات بازار…", color = MarketsMuted, fontSize = 11.sp)
            }
        } else if (ordered.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ordered, key = { it.instrumentId.value }) { quote ->
                    val change = percentChange(quote)
                    val positive = (change ?: BigDecimal.ZERO).signum() >= 0
                    Surface(color = MarketsPanel, shape = RoundedCornerShape(13.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(quote.symbol, color = MarketsText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(quote.fullName, color = MarketsMuted, fontSize = 9.sp, maxLines = 1)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    quote.lastTradePrice?.let(::formatMarketNumber)
                                        ?: quote.closingPrice?.let(::formatMarketNumber) ?: "—",
                                    color = MarketsText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    change?.let { "${it.setScale(2, RoundingMode.HALF_UP).toPlainString()}%" } ?: "تغییر نامشخص",
                                    color = if (positive) MarketsUp else MarketsDown,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Text("برای مشاهده اطلاعات، دکمه به‌روزرسانی را بزن.", color = MarketsMuted, fontSize = 11.sp)
        }

        Text(
            "مقادیر مستقیماً از پاسخ دیده‌بان TSETMC نمایش داده می‌شوند؛ در صورت نبود قیمت مبنا، درصد تغییر محاسبه نمی‌شود.",
            color = MarketsMuted,
            fontSize = 10.sp,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun MarketSummary(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(label, color = MarketsMuted, fontSize = 10.sp)
    }
}

private fun percentChange(quote: MarketWatchQuote): BigDecimal? {
    val current = quote.lastTradePrice ?: quote.closingPrice ?: return null
    val previous = quote.previousClose?.takeIf { it.signum() > 0 } ?: return null
    return current.subtract(previous)
        .multiply(BigDecimal("100"))
        .divide(previous, 6, RoundingMode.HALF_UP)
}

private fun formatMarketNumber(value: BigDecimal): String =
    value.setScale(0, RoundingMode.HALF_UP).toBigInteger().toString()
        .reversed().chunked(3).joinToString(",").reversed()
