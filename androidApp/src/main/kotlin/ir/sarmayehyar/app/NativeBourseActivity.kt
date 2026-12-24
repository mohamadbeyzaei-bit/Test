package ir.sarmayehyar.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sarmayehyar.data.codal.CodalDocumentUrl
import ir.sarmayehyar.data.codal.CodalQuarterlyFinancialHistory
import ir.sarmayehyar.data.provider.InstrumentSearchResult
import ir.sarmayehyar.data.provider.ProviderResult
import ir.sarmayehyar.data.provider.ClientTypeDailyActivity
import ir.sarmayehyar.domain.InstrumentId
import ir.sarmayehyar.domain.MarketSnapshot
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

private val Ink = Color(0xFF080B0D)
private val Panel = Color(0xFF141A1E)
private val PanelSoft = Color(0xFF1B2429)
private val Mint = Color(0xFF63D6AE)
private val Muted = Color(0xFF9AA8AD)
private val Danger = Color(0xFFFF7777)

class NativeBourseActivity : ComponentActivity() {
    private lateinit var gateway: TsetmcAndroidGateway
    private lateinit var codalGateway: CodalAndroidGateway

    @Suppress("DEPRECATION") // Keep the existing system-bar colors without changing edge-to-edge behavior.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(8, 11, 13)
        window.navigationBarColor = android.graphics.Color.rgb(8, 11, 13)
        gateway = TsetmcAndroidGateway()
        codalGateway = CodalAndroidGateway()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Mint,
                onPrimary = Ink,
                background = Ink,
                surface = Panel,
                onSurface = Color(0xFFEAF0F2),
                secondary = Color(0xFF8CB8FF)
            )) {
                NativeAppShell(gateway, codalGateway)
            }
        }
    }

    override fun onDestroy() {
        gateway.close()
        codalGateway.close()
        super.onDestroy()
    }
}

@Composable
fun NativeBourseScreen(gateway: TsetmcAndroidGateway, codalGateway: CodalAndroidGateway) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("فولاد") }
    var results by remember { mutableStateOf<List<InstrumentSearchResult>>(emptyList()) }
    var selected by remember { mutableStateOf<InstrumentSearchResult?>(null) }
    var snapshot by remember { mutableStateOf<MarketSnapshot?>(null) }
    var flow by remember { mutableStateOf<ClientTypeDailyActivity?>(null) }
    var searching by remember { mutableStateOf(false) }
    var loadingDetails by remember { mutableStateOf(false) }
    var pendingDetailRequests by remember { mutableIntStateOf(0) }
    var detailRequestGeneration by remember { mutableIntStateOf(0) }
    var searchRequestGeneration by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var lastUpdated by remember { mutableStateOf<String?>(null) }
    var codalState by remember { mutableStateOf(CodalSearchUiState()) }
    var quarterlyHistory by remember { mutableStateOf<CodalQuarterlyFinancialHistory?>(null) }
    var quarterlyLoading by remember { mutableStateOf(false) }
    var quarterlyError by remember { mutableStateOf<String?>(null) }
    var quarterlyRequestGeneration by remember { mutableIntStateOf(0) }
    val codalController = remember(codalGateway) {
        CodalSearchController(codalGateway) { codalState = it }
    }

    DisposableEffect(codalController) {
        onDispose { codalController.dispose() }
    }

    fun searchCodal(symbol: String) {
        codalController.search(symbol)
    }

    fun loadQuarterlyFinancials(symbol: String) {
        val requestGeneration = ++quarterlyRequestGeneration
        quarterlyLoading = true
        quarterlyError = null
        quarterlyHistory = null
        codalGateway.loadQuarterlyFinancials(symbol) quarterlyResult@{ response ->
            if (requestGeneration != quarterlyRequestGeneration) return@quarterlyResult
            quarterlyLoading = false
            when (response) {
                is ProviderResult.Success -> quarterlyHistory = response.value
                is ProviderResult.Failure -> quarterlyError = response.error.message
            }
        }
    }

    fun loadInstrument(item: InstrumentSearchResult) {
        // Ignore older searches and detail responses after selecting another symbol.
        searchRequestGeneration++
        searching = false
        val requestGeneration = ++detailRequestGeneration
        pendingDetailRequests = 2
        loadingDetails = true
        codalController.invalidate()
        quarterlyRequestGeneration++
        quarterlyHistory = null
        quarterlyLoading = false
        quarterlyError = null
        selected = item
        snapshot = null
        flow = null
        error = null
        lastUpdated = null
        val id = item.instrumentId
        gateway.fetchSnapshot(id) snapshotResult@{ response ->
            if (requestGeneration != detailRequestGeneration) return@snapshotResult
            when (response) {
                is ProviderResult.Success -> {
                    snapshot = response.value
                    lastUpdated = response.value.receivedTime.toString()
                }
                is ProviderResult.Failure -> error = response.error.message
            }
            pendingDetailRequests--
            loadingDetails = pendingDetailRequests > 0
        }
        val throughDate = LocalDate.now(ZoneId.of("Asia/Tehran"))
        val fromDate = throughDate.minusDays(14)
        gateway.fetchClientTypeHistory(id, fromDate, throughDate) flowResult@{ response ->
            if (requestGeneration != detailRequestGeneration) return@flowResult
            when (response) {
                is ProviderResult.Success -> {
                    flow = response.value
                        .asSequence()
                        .filter { !it.tradingDate.isAfter(throughDate) }
                        .maxByOrNull { it.tradingDate }
                }
                is ProviderResult.Failure -> if (snapshot == null) error = response.error.message
            }
            pendingDetailRequests--
            loadingDetails = pendingDetailRequests > 0
        }
    }

    fun searchSymbols(text: String) {
        if (text.isBlank()) return
        val requestGeneration = ++searchRequestGeneration
        searching = true
        error = null
        gateway.search(text.trim()) searchResult@{ response ->
            if (requestGeneration != searchRequestGeneration) return@searchResult
            searching = false
            when (response) {
                is ProviderResult.Success -> {
                    results = response.value
                    if (response.value.isEmpty()) error = "نمادی پیدا نشد"
                    else if (selected == null || response.value.none { it.instrumentId == selected?.instrumentId }) {
                        loadInstrument(response.value.first())
                    }
                }
                is ProviderResult.Failure -> error = response.error.message
            }
        }
    }

    LaunchedEffect(Unit) { searchSymbols("فولاد") }

    CompositionLocalProviderRtl {
        Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("سرمایه‌یار", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        Text("بازار بورس · نسخه بومی اندروید", color = Muted, fontSize = 12.sp)
                    }
                    Surface(color = PanelSoft, shape = CircleShape) {
                        Text("TSETMC DATA", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("جست‌وجوی نماد") },
                        placeholder = { Text("مثلاً فولاد") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { searchSymbols(query) }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Mint,
                            unfocusedBorderColor = PanelSoft,
                            focusedLabelColor = Mint,
                            cursorColor = Mint
                        )
                    )
                    Button(
                        onClick = { searchSymbols(query) },
                        enabled = !searching,
                        colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        if (searching) CircularProgressIndicator(modifier = Modifier.height(18.dp), strokeWidth = 2.dp, color = Ink)
                        else Text("جست‌وجو", fontWeight = FontWeight.Bold)
                    }
                }

                if (results.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(if (results.size > 1) 116.dp else 58.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(results.take(8), key = { it.instrumentId.value }) { item ->
                            Surface(
                                onClick = { loadInstrument(item) },
                                color = if (selected?.instrumentId == item.instrumentId) PanelSoft else Panel,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.symbol, color = Mint, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    Text(item.fullName, color = Muted, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }

                selected?.let { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.symbol, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                    Text(item.fullName, color = Muted, fontSize = 12.sp)
                                }
                                Surface(color = PanelSoft, shape = RoundedCornerShape(10.dp)) {
                                    Text(item.marketTitle ?: "بازار", color = Muted, fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp))
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricTile("قیمت پایانی", snapshot?.observation("closing_price")?.value, Modifier.weight(1f))
                                MetricTile("آخرین معامله", snapshot?.observation("last_trade_price")?.value, Modifier.weight(1f))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                MetricTile("تغییر قیمت", snapshot?.observation("price_change")?.value, Modifier.weight(1f))
                                MetricTile("درصد تغییر", snapshot?.observation("price_change_percent")?.value, Modifier.weight(1f), "%")
                            }
                            if (loadingDetails) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = Mint)
                                    Text("در حال دریافت اطلاعات نماد…", color = Muted, fontSize = 11.sp)
                                }
                            }
                            Text("خرید و فروش حقیقی / حقوقی", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            if (flow == null) {
                                Text("اطلاعات جریان حقیقی و حقوقی هنوز دریافت نشده است.", color = Muted, fontSize = 11.sp)
                            } else {
                                FlowLine("حجم خرید حقیقی", flow!!.naturalBuyVolume)
                                FlowLine("حجم فروش حقیقی", flow!!.naturalSellVolume)
                                FlowLine("حجم خرید حقوقی", flow!!.legalBuyVolume)
                                FlowLine("حجم فروش حقوقی", flow!!.legalSellVolume)
                                FlowLine("تعداد خریدار حقیقی", BigDecimal.valueOf(flow!!.naturalBuyCount))
                                FlowLine("تعداد فروشنده حقیقی", BigDecimal.valueOf(flow!!.naturalSellCount))
                                FlowLine("ارزش خرید حقیقی (ریال)", flow!!.naturalBuyValue)
                                FlowLine("ارزش فروش حقیقی (ریال)", flow!!.naturalSellValue)
                                FlowLine("خالص ارزش حقیقی (ریال)", flow!!.naturalNetValue)
                                FlowLine("خالص ارزش حقوقی (ریال)", flow!!.legalNetValue)
                                FlowLine("خالص حجم حقیقی", flow!!.naturalNetVolume)
                                FlowLine("خالص حجم حقوقی", flow!!.legalNetVolume)
                                flow!!.naturalBuyerPower?.let { FlowLine("قدرت خریدار حقیقی", it) }
                                    ?: Text("قدرت خریدار حقیقی: —", color = Muted, fontSize = 11.sp)
                            }
                            lastUpdated?.let { Text("دریافت: $it", color = Muted, fontSize = 9.sp) }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("اطلاعیه‌های کدال", color = Color.White, fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Button(
                                    onClick = { searchCodal(item.symbol) },
                                    enabled = !codalState.loading,
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (codalState.loading) CircularProgressIndicator(modifier = Modifier.height(16.dp),
                                        strokeWidth = 2.dp, color = Ink)
                                    else Text("دریافت")
                                }
                            }
                            codalState.error?.let { Text(it, color = Danger, fontSize = 11.sp) }
                            if (codalState.total > 0) {
                                Text(
                                    "نمایش ${fa(codalState.rows.size.toString())} از ${fa(codalState.total.toString())} اطلاعیه · " +
                                        "صفحه ${fa(codalState.page.toString())}",
                                    color = Muted,
                                    fontSize = 10.sp
                                )
                            }
                            if (codalState.rows.isNotEmpty()) {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth().height(220.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(codalState.rows, key = { it.tracingNumber }) { filing ->
                                        val documentUrl = CodalDocumentUrl.resolve(filing.url)
                                        val filingContent: @Composable () -> Unit = {
                                            Column(
                                                Modifier.fillMaxWidth().padding(9.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp)
                                            ) {
                                                Text(filing.title, color = Color(0xFFEAF0F2), fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold, maxLines = 2)
                                                Text("${filing.publishedDate.value}  ·  شماره پیگیری ${filing.tracingNumber}",
                                                    color = Muted, fontSize = 10.sp)
                                                if (documentUrl != null) {
                                                    Text("مشاهده اطلاعیه", color = Mint, fontSize = 10.sp)
                                                }
                                            }
                                        }
                                        if (documentUrl != null) {
                                            Surface(
                                                onClick = {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(documentUrl)))
                                                },
                                                color = PanelSoft,
                                                shape = RoundedCornerShape(10.dp)
                                            ) { filingContent() }
                                        } else {
                                            filingContent()
                                        }
                                    }
                                }
                            }
                            if (codalState.hasNextPage) {
                                Button(
                                    onClick = { codalController.loadNextPage() },
                                    enabled = !codalState.loadingMore && !codalState.loading,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = PanelSoft, contentColor = Mint),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (codalState.loadingMore) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.height(16.dp),
                                            strokeWidth = 2.dp,
                                            color = Mint
                                        )
                                    } else {
                                        Text("بارگذاری صفحه بعد")
                                    }
                                }
                            }
                        }
                    }
                }

                selected?.let { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("روند سودآوری · ۸ فصل", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                    Text("صورت‌های مالی میان‌دوره‌ای و سالانه کدال", color = Muted, fontSize = 10.sp)
                                }
                                Button(
                                    onClick = { loadQuarterlyFinancials(item.symbol) },
                                    enabled = !quarterlyLoading,
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    if (quarterlyLoading) CircularProgressIndicator(
                                        modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = Ink
                                    ) else Text("دریافت ۸ فصل")
                                }
                            }
                            quarterlyError?.let { Text(it, color = Danger, fontSize = 11.sp) }
                            if (quarterlyLoading) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CircularProgressIndicator(modifier = Modifier.height(16.dp), strokeWidth = 2.dp, color = Mint)
                                    Text("در حال دریافت گزارش‌های فصلی از کدال…", color = Muted, fontSize = 11.sp)
                                }
                            }
                            quarterlyHistory?.let { history ->
                                val analysis = history.analysis
                                Text(
                                    "گزارش دریافت‌شده: " + fa(history.displayReports.size.toString()) + " از " +
                                        fa(history.requestedQuarterCount.toString()) + " فصل · صفحات جست‌وجو: " +
                                        fa(history.searchPagesRead.toString()),
                                    color = Muted, fontSize = 10.sp
                                )
                                Text(
                                    "رشد سالانه درآمد فصل آخر: " +
                                        (analysis.latestRevenueYearOverYearGrowthPercent?.let {
                                            fa(it.stripTrailingZeros().toPlainString()) + "%"
                                        } ?: "—"),
                                    color = Color.White, fontSize = 11.sp
                                )
                                Text(
                                    "رشد سالانه سود عملیاتی فصل آخر: " +
                                        (analysis.latestOperatingProfitYearOverYearGrowthPercent?.let {
                                            fa(it.stripTrailingZeros().toPlainString()) + "%"
                                        } ?: "—"),
                                    color = Color.White, fontSize = 11.sp
                                )
                                Text(
                                    "رشد سالانه سود خالص فصل آخر: " +
                                        (analysis.latestNetProfitYearOverYearGrowthPercent?.let {
                                            fa(it.stripTrailingZeros().toPlainString()) + "%"
                                        } ?: "—"),
                                    color = Color.White, fontSize = 11.sp
                                )
                                Text(
                                    "رشد سالانه EPS فصل آخر: " +
                                        (analysis.latestEpsYearOverYearGrowthPercent?.let {
                                            fa(it.stripTrailingZeros().toPlainString()) + "%"
                                        } ?: "—"),
                                    color = Color.White, fontSize = 11.sp
                                )
                                val canSlimText = when (if (history.isComplete) analysis.canSlimQuarterlyEpsGrowthPass else null) {
                                    true -> "شرط C در CAN SLIM: رشد EPS فصلی حداقل ۲۵٪"
                                    false -> "شرط C در CAN SLIM: رشد EPS فصلی کمتر از ۲۵٪"
                                    null -> "شرط C در CAN SLIM: نامشخص؛ دادهٔ کافی و قابل‌مقایسه موجود نیست"
                                }
                                Text(canSlimText, color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                if (history.searchError != null) {
                                    Text(
                                        "جست‌وجوی کدال کامل نشد: ${history.searchError}",
                                        color = Danger,
                                        fontSize = 10.sp
                                    )
                                } else if (!history.isComplete || !analysis.hasEightConsecutiveQuarters) {
                                    Text(
                                        "سری ۸ فصل کامل یا پیوسته نیست؛ امتیاز CAN SLIM قطعی محاسبه نمی‌شود.",
                                        color = Danger,
                                        fontSize = 10.sp
                                    )
                                }
                                history.displayReports.forEach { report ->
                                    val point = analysis.points.firstOrNull { it.period == report.period }
                                    Surface(color = PanelSoft, shape = RoundedCornerShape(10.dp)) {
                                        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                fa(report.period.year.toString()) + " · فصل " +
                                                    fa(report.period.quarter.toString()) + " · " + report.periodEnd.value,
                                                color = Mint, fontWeight = FontWeight.SemiBold, fontSize = 11.sp
                                            )
                                            Text(
                                                "سود خالص فصل: " +
                                                    (point?.standaloneNetProfit?.let {
                                                        fa(it.stripTrailingZeros().toPlainString())
                                                    } ?: "—") +
                                                    " · EPS: " +
                                                    (point?.standaloneEarningsPerShare?.let {
                                                        fa(it.stripTrailingZeros().toPlainString())
                                                    } ?: "—"),
                                                color = Color.White, fontSize = 10.sp
                                            )
                                            report.sheetFailure?.let { Text(it, color = Danger, fontSize = 9.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                error?.let {
                    Text(it, color = Danger, fontSize = 12.sp)
                }
                Spacer(Modifier.weight(1f))
                Text("داده‌ها مستقیماً از سرویس TSETMC دریافت می‌شوند؛ زمان دریافت با زمان معامله یکسان نیست.",
                    color = Muted, fontSize = 10.sp, modifier = Modifier.padding(bottom = 14.dp))
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: BigDecimal?, modifier: Modifier = Modifier, suffix: String = "") {
    Surface(modifier = modifier, color = PanelSoft, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, color = Muted, fontSize = 10.sp)
            Text(value?.let { fa(it.toPlainString()) + suffix } ?: "—", color = Color.White,
                fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        }
    }
}

@Composable
private fun FlowLine(label: String, value: BigDecimal) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Text(fa(value.stripTrailingZeros().toPlainString()), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CompositionLocalProviderRtl(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl, content = content)
}

private fun fa(value: String): String = value.map { ch ->
    when (ch) {
        '0' -> '۰'; '1' -> '۱'; '2' -> '۲'; '3' -> '۳'; '4' -> '۴'
        '5' -> '۵'; '6' -> '۶'; '7' -> '۷'; '8' -> '۸'; '9' -> '۹'
        else -> ch
    }
}.joinToString("")
