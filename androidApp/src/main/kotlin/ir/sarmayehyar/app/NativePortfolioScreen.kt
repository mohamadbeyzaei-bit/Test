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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

private val PortfolioBackground = Color(0xFF0B0E11)
private val PortfolioPanel = Color(0xFF131722)
private val PortfolioMuted = Color(0xFF9298A2)
private val PortfolioAccent = Color(0xFF26A69A)
private val PortfolioText = Color(0xFFE5E7EB)

private enum class AssetKind(val title: String) {
    STOCK("سهام"),
    FUND("صندوق"),
    GOLD("طلا"),
    CURRENCY("ارز"),
    CASH("وجه نقد")
}

private data class PortfolioAsset(
    val id: String,
    val name: String,
    val kind: AssetKind,
    val quantity: BigDecimal,
    val unitPriceToman: BigDecimal
) {
    val totalToman: BigDecimal get() = quantity.multiply(unitPriceToman)
}

@Composable
fun NativePortfolioScreen() {
    val context = LocalContext.current
    val assets = remember {
        mutableStateListOf<PortfolioAsset>().apply { addAll(readPortfolio(context)) }
    }
    var showEditor by remember { mutableStateOf(false) }
    fun persist() = writePortfolio(context, assets.toList())
    val total = assets.fold(BigDecimal.ZERO) { sum, asset -> sum.add(asset.totalToman) }

    Column(
        modifier = Modifier.fillMaxSize().background(PortfolioBackground).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("سرمایه من", color = PortfolioText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("نمای یکپارچه دارایی‌ها بر حسب تومان", color = PortfolioMuted, fontSize = 11.sp)
        }
        Surface(modifier = Modifier.fillMaxWidth(), color = PortfolioPanel, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("ارزش ثبت‌شده کل", color = PortfolioMuted, fontSize = 11.sp)
                Text(
                    "${formatToman(total)} تومان",
                    color = PortfolioAccent,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("${assets.size} دارایی · ذخیره‌شده روی همین دستگاه", color = PortfolioMuted, fontSize = 10.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("دارایی‌ها", color = PortfolioText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Button(
                onClick = { showEditor = true },
                colors = ButtonDefaults.buttonColors(containerColor = PortfolioAccent, contentColor = Color.Black)
            ) { Text("افزودن دارایی", fontWeight = FontWeight.Bold) }
        }
        if (assets.isEmpty()) {
            Surface(color = PortfolioPanel, shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("هنوز دارایی ثبت نشده است", color = PortfolioText, fontWeight = FontWeight.SemiBold)
                    Text("با افزودن دارایی، ارزش کل سبد به‌صورت خودکار محاسبه می‌شود.", color = PortfolioMuted, fontSize = 11.sp)
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                items(assets, key = { it.id }) { asset ->
                    Surface(color = PortfolioPanel, shape = RoundedCornerShape(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(asset.name, color = PortfolioText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(
                                    "${asset.kind.title} · ${formatDecimal(asset.quantity)} × ${formatToman(asset.unitPriceToman)}",
                                    color = PortfolioMuted,
                                    fontSize = 10.sp
                                )
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "${formatToman(asset.totalToman)} تومان",
                                    color = PortfolioText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                TextButton(onClick = {
                                    assets.removeAll { it.id == asset.id }
                                    persist()
                                }) { Text("حذف", color = Color(0xFFFF8585), fontSize = 10.sp) }
                            }
                        }
                    }
                }
            }
        }
        Text(
            "قیمت‌ها فعلاً دستی ثبت می‌شوند؛ تا زمان اتصال منبع قیمت معتبر، هیچ نرخ ساختگی یا به‌روزرسانی خودکار نمایش داده نمی‌شود.",
            color = PortfolioMuted,
            fontSize = 10.sp,
            lineHeight = 16.sp
        )
    }

    if (showEditor) {
        PortfolioAssetDialog(
            onDismiss = { showEditor = false },
            onSave = { name, kind, quantity, price ->
                assets.add(PortfolioAsset(UUID.randomUUID().toString(), name, kind, quantity, price))
                persist()
                showEditor = false
            }
        )
    }
}

@Composable
private fun PortfolioAssetDialog(
    onDismiss: () -> Unit,
    onSave: (String, AssetKind, BigDecimal, BigDecimal) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("1") }
    var price by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf(AssetKind.STOCK) }
    var menuExpanded by remember { mutableStateOf(false) }
    val quantityValue = quantity.toBigDecimalOrNull()
    val priceValue = price.toBigDecimalOrNull()
    val valid = name.isNotBlank() && quantityValue != null && quantityValue.signum() > 0 &&
        priceValue != null && priceValue.signum() >= 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("افزودن دارایی") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("نام دارایی یا نماد") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Column {
                        TextButton(onClick = { menuExpanded = true }) { Text("نوع: ${kind.title}") }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            AssetKind.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.title) },
                                    onClick = { kind = option; menuExpanded = false }
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = quantity, onValueChange = { quantity = it },
                    label = { Text("تعداد / مقدار") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = price, onValueChange = { price = it },
                    label = { Text("قیمت واحد (تومان)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(name.trim(), kind, quantityValue!!, priceValue!!)
            }) { Text("ذخیره") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}

private fun readPortfolio(context: Context): List<PortfolioAsset> {
    val raw = context.getSharedPreferences("portfolio_v1", Context.MODE_PRIVATE)
        .getString("assets", "[]") ?: "[]"
    return runCatching {
        val array = JSONArray(raw)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val kind = AssetKind.entries.firstOrNull { it.name == item.optString("kind") } ?: continue
                val quantity = item.optString("quantity").toBigDecimalOrNull() ?: continue
                val price = item.optString("price").toBigDecimalOrNull() ?: continue
                val name = item.optString("name").takeIf { it.isNotBlank() } ?: continue
                if (quantity.signum() <= 0 || price.signum() < 0) continue
                add(PortfolioAsset(item.optString("id"), name, kind, quantity, price))
            }
        }
    }.getOrDefault(emptyList())
}

private fun writePortfolio(context: Context, assets: List<PortfolioAsset>) {
    val array = JSONArray()
    assets.forEach { asset ->
        array.put(
            JSONObject()
                .put("id", asset.id)
                .put("name", asset.name)
                .put("kind", asset.kind.name)
                .put("quantity", asset.quantity.toPlainString())
                .put("price", asset.unitPriceToman.toPlainString())
        )
    }
    context.getSharedPreferences("portfolio_v1", Context.MODE_PRIVATE)
        .edit().putString("assets", array.toString()).apply()
}

private fun formatToman(value: BigDecimal): String =
    value.setScale(0, RoundingMode.HALF_UP).toBigInteger().toString()
        .reversed().chunked(3).joinToString(",").reversed()

private fun formatDecimal(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()
