package id.ajtelektronik.pos

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
internal fun PaymentPanel(model: StoreViewModel, subtotal: Long, itemCount: Int) {
    var cash by rememberSaveable { mutableStateOf("") }
    var discount by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    var editDiscount by rememberSaveable { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf(CASH_METHOD) }
    val tunai = method == CASH_METHOD
    val focus = LocalFocusManager.current
    val busy = model.busy
    val discountValue = discount.ifBlank { "0" }.toLongOrNull()?.takeIf { it <= subtotal }
    val total = discountValue?.let { subtotal - it }
    val paid = cash.toLongOrNull()

    Column(
        Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(start = Space.lg, end = Space.lg, bottom = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Pembayaran", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("$itemCount jenis barang · Subtotal ${moneyLabel(subtotal)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = MaterialTheme.shapes.large,
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Total yang harus dibayar", style = MaterialTheme.typography.bodySmall)
                    Text(total?.let(::moneyLabel) ?: "Periksa potongan",
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
            }
            MethodPicker(method, !busy) { focus.clearFocus(); method = it; model.clearError() }
            if (!tunai && total != null) InlineBanner("Pastikan ${moneyLabel(total)} sudah masuk lewat $method sebelum menekan Bayar.", tone = Tone.Info)
            if (tunai && total != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(total) + cashSuggestions(total)).forEach { amount ->
                        val choose = { focus.clearFocus(); cash = amount.toString(); model.clearError() }
                        val label = if (amount == total) "Uang pas" else moneyLabel(amount)
                        val buttonModifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        if (paid == amount) {
                            FilledTonalButton(onClick = choose, enabled = !busy, modifier = buttonModifier,
                                contentPadding = PaddingValues(horizontal = 6.dp)) { Text(label) }
                        } else {
                            OutlinedButton(onClick = choose, enabled = !busy, modifier = buttonModifier,
                                contentPadding = PaddingValues(horizontal = 6.dp)) { Text(label) }
                        }
                    }
                }
            }
            if (tunai) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), horizontalAlignment = Alignment.End) {
                    Text("Uang diterima", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Rp " + (if (cash.isEmpty()) "0" else groupedRupiahDigits(cash)), style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
            if (tunai) Numpad("000") { key -> if (!busy) { cash = appendRupiah(cash, key); model.clearError() } }
            if (tunai) Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = MaterialTheme.shapes.medium,
            ) {
                Box(Modifier.fillMaxWidth().padding(Space.md).semantics { liveRegion = LiveRegionMode.Polite }) {
                    val short = total != null && paid != null && paid < total
                    val value = if (total == null || paid == null) "—" else moneyLabel(if (short) total - paid else paid - total)
                    AmountRow(if (short) "Kurang" else "Kembalian", value)
                }
            }
            if (editDiscount) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Potongan", style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = {
                        editDiscount = false
                        discount = ""
                        reason = ""
                        pin = ""
                        model.clearError()
                    }, enabled = !busy) { Text("Hapus potongan") }
                }
                RupiahField("Nominal potongan", discount, enabled = !busy) { discount = it; model.clearError() }
                if (discountValue != null && discountValue > 0 && !model.discountAllowed(discountValue, subtotal)) {
                    InlineBanner(model.discountHint(discountValue, subtotal), tone = Tone.Info)
                    PinField(pin, "PIN atasan", enabled = !busy) { pin = it.take(6) }
                }
                if (discountValue != null && discountValue > 0) Field("Alasan potongan", reason,
                    enabled = !busy) { reason = it; model.clearError() }
            } else {
                TextButton(onClick = { editDiscount = true }, enabled = !busy) { Text("+ Tambah potongan") }
            }
        }
        ErrorText(model.error)
        Button(
            onClick = { focus.clearFocus(); model.checkout(discount, reason, if (tunai) cash else "", pin, method) },
            enabled = !busy && total != null && (!tunai || paid != null && paid >= total) && (discountValue == 0L || ((model.discountAllowed(discountValue ?: 0, subtotal) || pin.length == 6) && reason.isNotBlank())),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            if (busy) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Memproses pembayaran…")
                }
            } else Text("Bayar")
        }
    }
}

@Composable
internal fun RupiahField(
    label: String, value: String, enabled: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { rupiahInputDigits(it)?.let(onChange) },
        modifier = modifier,
        enabled = enabled,
        label = { Text(label) },
        prefix = { Text("Rp") },
        placeholder = { Text("0") },
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        visualTransformation = RupiahGrouping,
    )
}

internal object RupiahGrouping : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val grouped = groupedRupiahDigits(text.text)
        val digitEnds = grouped.indices.filter { grouped[it] != '.' }.map { it + 1 }
        return TransformedText(AnnotatedString(grouped), object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = if (offset == 0) 0 else digitEnds[offset - 1]
            override fun transformedToOriginal(offset: Int): Int = digitEnds.count { it <= offset }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReceiptHistorySheet(model: StoreViewModel, receipt: SaleReceipt, close: () -> Unit) {
    var voiding by rememberSaveable { mutableStateOf(false) }
    var returning by rememberSaveable { mutableStateOf(false) }
    val sale = receipt.sale
    val sameDay = java.time.Instant.ofEpochMilli(sale.createdAt).atZone(storeZone).toLocalDate() == java.time.LocalDate.now(storeZone)
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        ReceiptPanel(model, receipt, close, onVoid = if (sale.voidedAt == null && sameDay && receipt.returns.isEmpty()) ({ model.clearError(); voiding = true }) else null,
            onReturn = if (model.can(Perm.RETURN) && sale.voidedAt == null && returnAllowed(sale, receipt.returnDays, System.currentTimeMillis()) &&
                receipt.returns.sumOf { it.quantity } < receipt.lines.sumOf { it.quantity }) ({ model.clearError(); returning = true }) else null)
    }
    if (returning) ReturnDialog(model, receipt) { returning = false }
    if (voiding) {
        var reason by rememberSaveable { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        FormDialog(model, "Batalkan nota", "Batalkan nota", { voiding = false }, { model.voidSale(sale.id, reason, pin) { voiding = false } },
            enabled = reason.isNotBlank() && (model.voidAllowed(sale) || pin.length == 6)) {
            Text("Stok barang dikembalikan dan total hari ini disesuaikan. Nota tetap tersimpan dengan tanda batal dan tercatat di log.",
                style = MaterialTheme.typography.bodyMedium)
            Field("Alasan pembatalan", reason) { reason = it }
            if (!model.voidAllowed(sale)) {
                InlineBanner("Nota ini perlu persetujuan atasan untuk dibatalkan.", tone = Tone.Info)
                PinField(pin, "PIN atasan") { pin = it.take(6) }
            }
        }
    }
}

@Composable
internal fun PaymentReceiptScreen(model: StoreViewModel, receipt: SaleReceipt) {
    FullScreenFrame("Pembayaran berhasil", model::closeReceipt, bottomBar = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(onClick = model::closeReceipt, modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = Space.tap)) { Text("Selesai") }
        }
    }) {
        CenteredContent(640.dp) { ReceiptPanel(model, receipt) }
    }
}

@Composable
private fun ReceiptPanel(model: StoreViewModel, receipt: SaleReceipt, finish: (() -> Unit)? = null, onVoid: (() -> Unit)? = null,
                         onReturn: (() -> Unit)? = null) {
    val sale = receipt.sale
    var expanded by rememberSaveable(sale.id) { mutableStateOf(!receipt.justPaid) }
    Column(
        Modifier.fillMaxWidth().then(if (receipt.justPaid) Modifier.fillMaxHeight() else Modifier.heightIn(max = 680.dp))
            .padding(horizontal = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        LazyColumn(Modifier.weight(1f, fill = receipt.justPaid),
            contentPadding = PaddingValues(top = Space.md, bottom = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { Column(
            Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = if (receipt.justPaid) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (receipt.justPaid) PaymentSuccessMark()
            if (!receipt.justPaid) Text(if (sale.voidedAt != null) "Nota dibatalkan" else "Rincian penjualan",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Nota ${receipt.number}", style = MaterialTheme.typography.titleSmall)
            receipt.replaces?.let {
                Text("Pengganti nota sementara $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("${dateFormat.format(Instant.ofEpochMilli(sale.createdAt))} WIB · ${sale.paymentMethod}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Petugas ${sale.operatorName} · ${receipt.lines.size} jenis barang",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
            if (sale.voidedAt == null && sale.paymentMethod.equals(CASH_METHOD, ignoreCase = true)) item {
                Surface(color = Ajt.colors.success.container, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(Space.md)) {
                        Text("Kembalian", style = MaterialTheme.typography.bodyMedium, color = Ajt.colors.success.onContainer)
                        Text(moneyLabel(sale.cashReceived - sale.total),
                            style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                            color = Ajt.colors.success.onContainer)
                    }
                }
            }
            item { AmountRow("Total penjualan", moneyLabel(sale.total), struck = sale.voidedAt != null) }
            item { AmountRow("Uang diterima", moneyLabel(sale.cashReceived), struck = sale.voidedAt != null) }
            if (sale.discount > 0) item { AmountRow("Potongan", moneyLabel(sale.discount)) }
            if (sale.voidedAt != null) item {
                InlineBanner("Nota dibatalkan ${dateFormat.format(Instant.ofEpochMilli(sale.voidedAt))} oleh ${sale.voidedBy.orEmpty()}: ${sale.voidReason.orEmpty()}")
            }
            if (receipt.returns.isNotEmpty()) item {
                OutlinedPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text("Retur", style = MaterialTheme.typography.titleSmall)
                        receipt.returns.forEach { r ->
                            AmountRow("${r.productName} · ${quantityLabel(r.quantity)}", "−" + moneyLabel(r.amount))
                            Text("${dateFormat.format(Instant.ofEpochMilli(r.createdAt))} · ${r.operatorName} · ${if (r.resellable) "kembali ke stok" else "rusak"} · ${r.reason}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item { ReceiptPrintSection(model, PrintRequest.sale(receipt), copyOnly = !receipt.justPaid) }
            if (receipt.justPaid) item {
                OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (expanded) "Sembunyikan rincian barang" else "Rincian barang")
                }
            }
            if (expanded) {
                item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
                items(receipt.lines, key = { it.id }) { line ->
                    AmountRow("${line.productName} · ${quantityLabel(line.quantity)} ${UnitOfSale.valueOf(line.unit).label}",
                        moneyLabel(line.total))
                }
            }
        }
        if (finish != null) Button(onClick = finish, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Tutup rincian")
        }
        if (onReturn != null) OutlinedButton(onClick = onReturn, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Retur barang") }
        if (onVoid != null) TextButton(onClick = onVoid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (model.voidAllowed(receipt.sale)) "Batalkan nota" else "Batalkan nota (butuh PIN atasan)", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun PaymentSuccessMark() {
    val scale = remember { Animatable(0.72f) }
    val ripple = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { scale.animateTo(1f, tween(320)) }
        launch { ripple.animateTo(1f, tween(520)) }
    }
    val primary = Ajt.colors.success.color
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(56.dp).graphicsLayer {
            scaleX = 1f + ripple.value * 0.28f
            scaleY = scaleX
            alpha = (1f - ripple.value) * 0.45f
        }.border(BorderStroke(2.dp, primary), CircleShape))
        Box(Modifier.size(56.dp).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }.background(primary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(30.dp))
        }
    }
}
