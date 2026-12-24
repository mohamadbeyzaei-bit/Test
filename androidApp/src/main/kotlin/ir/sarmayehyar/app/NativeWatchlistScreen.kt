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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.provider.MarketWatchQuery
import ir.sarmayehyar.data.provider.MarketWatchQuote
import ir.sarmayehyar.data.provider.ProviderResult
import java.math.BigDecimal
import java.math.RoundingMode

private val WatchBg = Color(0xFF0B0E11)
private val WatchPanel = Color(0xFF131722)
private val WatchText = Color(0xFFE5E7EB)
private val WatchMuted = Color(0xFF9298A2)
private val WatchAccent = Color(0xFF26A69A)
private val WatchNegative = Color(0xFFFF7777)

private val DefaultWatchSymbols = listOf(
    "فولاد", "فملی", "شپنا", "شتران", "خودرو",
    "خساپا", "وبملت", "وتجارت", "شستا", "فارس"
)

@Composable
fun NativeWatchlistScreen(gateway: TsetmcAndroidGateway) {
    val context = LocalContext.current
    val symbols = remember {
        mutableStateListOf<String>().apply {
            val saved = context.getSharedPreferences("watchlist_v1", Context.MODE_PRIVATE)
                .getStringSet("symbols", null)
            addAll(saved?.toList()?.sorted() ?: DefaultWatchSymbols)
        }
    }
    var query by remember { mutableStateOf("") }
    var quotes by remember { mutableStateOf<List<MarketWatchQuote>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun persistSymbols() {
        context.getSharedPreferences("watchlist_v1", Context.MODE_PRIVATE)
            .edit().putStringSet("symbols", symbols.toSet()).apply()
    }

    fun refresh() {
        loading = true
        error = null
        gateway.fetchMarketWatch(MarketWatchQuery(showTraded = true)) { result ->
            loading = false
            when (result) {
                is ProviderResult.Success -> {
                    quotes = result.value
                    if (result.value.isEmpty()) error = "دیده‌بان بازار پاسخ خالی برگرداند."
                }
                is ProviderResult.Failure -> error = result.error.message
            }
        }
    }

    LaunchedEffect(gateway) { refresh() }

    val quoteBySymbol = quotes.associateBy { it.symbol.trim() }
    Column(
        modifier = Modifier.fillMaxSize().background(WatchBg).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("دیده‌بان من", color = WatchText, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text("${symbols.size} نماد انتخاب‌شده", color = WatchMuted, fontSize = 10.sp)
            }
            Button(
                onClick = { refresh() },
                enabled = !loading,
                colors = ButtonDefaults.buttonColors(containerColor = WatchAccent, contentColor = Color.Black)
            ) {
                if (loading) CircularProgressIndicator(color = Color.Black, strokeWidth = 2.dp)
                else Text("به‌روزرسانی", fontSize = 10.sp)
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("افزودن نماد") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
            )
            Button(
                onClick = {
                    val symbol = query.trim()
                    if (symbol.isNotEmpty() && symbols.none { it.equals(symbol, ignoreCase = true) }) {
                        symbols.add(symbol)
                        persistSymbols()
                    }
                    query = ""
                },
                enabled = query.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = WatchAccent, contentColor = Color.Black)
            ) { Text("افزودن") }
        }

        error?.let {
            Surface(color = WatchPanel, shape = RoundedCornerShape(10.dp)) {
                Text(it, color = WatchNegative, fontSize = 10.sp, modifier = Modifier.padding(10.dp))
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(symbols.toList(), key = { it }) { symbol ->
                val quote = quoteBySymbol[symbol]
                val change = quote?.let(::watchlistPercentChange)
                val positive = (change ?: BigDecimal.ZERO).signum() >= 0
                Surface(color = WatchPanel, shape = RoundedCornerShape(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(symbol, color = WatchText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text(
                                quote?.fullName ?: "هنوز در داده دریافتی پیدا نشده",
                                color = WatchMuted,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                quote?.let { it.lastTradePrice ?: it.closingPrice }?.let(::watchlistNumber) ?: "—",
                                color = WatchText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                change?.let { "${it.setScale(2, RoundingMode.HALF_UP).toPlainString()}%" } ?: "—",
                                color = if (positive) WatchAccent else WatchNegative,
                                fontSize = 10.sp
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = {
                            symbols.remove(symbol)
                            persistSymbols()
                        }) { Text("حذف", color = WatchNegative, fontSize = 10.sp) }
                    }
                }
            }
        }
        Text(
            "فهرست روی دستگاه ذخیره می‌شود. نمادهای فاقد پاسخ بازار با خط تیره نمایش داده می‌شوند، نه قیمت صفر.",
            color = WatchMuted,
            fontSize = 10.sp,
            lineHeight = 16.sp
        )
    }
}

private fun watchlistPercentChange(quote: MarketWatchQuote): BigDecimal? {
    val current = quote.lastTradePrice ?: quote.closingPrice ?: return null
    val previous = quote.previousClose?.takeIf { it.signum() > 0 } ?: return null
    return current.subtract(previous).multiply(BigDecimal("100"))
        .divide(previous, 6, RoundingMode.HALF_UP)
}

private fun watchlistNumber(value: BigDecimal): String =
    value.setScale(0, RoundingMode.HALF_UP).toBigInteger().toString()
        .reversed().chunked(3).joinToString(",").reversed()
