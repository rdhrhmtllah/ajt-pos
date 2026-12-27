package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate

/** Pilihan cara bayar: Tunai, QRIS, Transfer. */
@Composable
internal fun MethodPicker(method: String, enabled: Boolean = true, change: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        PAYMENT_METHODS.forEach { option ->
            FilterChip(selected = method == option, onClick = { change(option) }, enabled = enabled, label = { Text(option) },
                modifier = Modifier.heightIn(min = Space.tap))
        }
    }
}

@Composable
private fun startOfToday(): Long {
    val day by produceState(LocalDate.now(storeZone)) { while (true) { delay(30_000); value = LocalDate.now(storeZone) } }
    return day.atStartOfDay(storeZone).toInstant().toEpochMilli()
}

/** Hari sudah berganti tetapi uang di laci belum dihitung: minta petugas menghitung. Bisa ditunda, tidak menghalangi jualan. */
@Composable
internal fun UncountedBanner(model: StoreViewModel) {
    if (!model.can(Perm.CASH)) return
    val today = startOfToday()
    val uncounted by remember(today) { model.cash.uncounted(today) }.collectAsStateWithLifecycle(false)
    var later by rememberSaveable(today) { mutableStateOf(false) }
    var counting by rememberSaveable { mutableStateOf(false) }
    if (uncounted && !later) OutlinedPanel(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm)) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Uang di laci belum dihitung", style = MaterialTheme.typography.titleSmall)
            Text("Hari sebelumnya sudah ditutup otomatis. Hitung uang fisik di laci sebelum mulai jualan.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button(onClick = { model.clearError(); counting = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Hitung sekarang") }
                TextButton(onClick = { later = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Nanti") }
            }
        }
    }
    if (counting) CountDialog(model) { counting = false }
}

/** Saldo sistem sengaja tidak ditampilkan: petugas menghitung dulu, selisihnya baru terlihat setelah disimpan. */
@Composable
private fun CountDialog(model: StoreViewModel, close: () -> Unit) {
    val request = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    FormDialog(model, "Hitung uang di laci", "Simpan hitungan", close, { model.countDrawer(amount, note, request, close) },
        enabled = amount.isNotBlank(), kind = FormKind.Sheet) {
        Text("Hitung semua uang tunai di laci toko, termasuk uang kembalian. Selisihnya dicatat atas nama ${model.operatorName}.",
            style = MaterialTheme.typography.bodyMedium)
        RupiahField("Jumlah uang di laci", amount, enabled = !model.busy) { amount = it }
        Field("Catatan (boleh kosong)", note) { note = it }
    }
}

@Composable
private fun EntryDialog(model: StoreViewModel, kind: CashKind, close: () -> Unit) {
    val request = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val optional = kind == CashKind.DEPOSIT
    FormDialog(model, kind.label, "Simpan", close, { model.cashEntry(kind, amount, note, request, close) },
        enabled = (amount.toLongOrNull() ?: 0) > 0 && (optional || note.isNotBlank()), kind = FormKind.Sheet) {
        RupiahField("Jumlah", amount, enabled = !model.busy) { amount = it }
        Field(if (optional) "Catatan (boleh kosong)" else "Keterangan, misalnya beli galon", note) { note = it }
    }
}

@Composable
internal fun CashScreen(model: StoreViewModel) {
    val today = startOfToday()
    val expected by remember { model.cash.expected() }.collectAsStateWithLifecycle(null)
    val last by remember { model.cash.lastCount() }.collectAsStateWithLifecycle(null)
    val entries by remember(today) { model.cash.entries(today - 6 * 86_400_000L) }.collectAsStateWithLifecycle(emptyList())
    var counting by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf<CashKind?>(null) }
    LazyColumn(contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        item {
            val count = last
            SummaryCard("Hitungan laci terakhir", count?.let { moneyLabel(it.counted) } ?: "Belum pernah dihitung",
                note = if (count == null) "Hitung uang di laci sekali untuk memulai pencatatan kas."
                else "${dateFormat.format(Instant.ofEpochMilli(count.createdAt))} · ${count.operatorName} · ${differenceLabel(count.counted - count.expected)}" +
                    count.note?.let { " · $it" }.orEmpty())
        }
        // Hanya yang boleh melihat laporan: supaya petugas menghitung uangnya sendiri, bukan menyalin angka sistem.
        if (last != null && model.can(Perm.REPORTS)) item {
            SummaryCard("Seharusnya ada di laci", expected?.let(::moneyLabel) ?: "—", note = "Hitungan terakhir ditambah dan dikurangi semua uang tunai sesudahnya.")
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button(onClick = { model.clearError(); counting = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Hitung uang di laci") }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    listOf(CashKind.OUT to "Uang keluar", CashKind.IN to "Uang masuk", CashKind.DEPOSIT to "Setoran").forEach { (kind, label) ->
                        OutlinedButton(onClick = { model.clearError(); adding = kind }, modifier = Modifier.weight(1f).heightIn(min = Space.tap),
                            contentPadding = PaddingValues(horizontal = Space.xs)) { Text(label, maxLines = 1) }
                    }
                }
            }
        }
        item { SectionHeader("Uang di luar penjualan", trailing = "7 hari terakhir") }
        if (entries.isEmpty()) item {
            Text("Belum ada uang keluar, setoran, DP, atau retur.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(entries, key = { it.id }) { e ->
            OutlinedPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    AmountRow(CashKind.label(e.kind), (if (e.amount < 0) "−" else "+") + moneyLabel(kotlin.math.abs(e.amount)))
                    e.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Text("${dateFormat.format(Instant.ofEpochMilli(e.createdAt))} · ${e.operatorName} · ${e.method}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (counting) CountDialog(model) { counting = false }
    adding?.let { kind -> EntryDialog(model, kind) { adding = null } }
}

/** Uang untuk satu tiket servis: terima DP, kembalikan DP, atau kembalikan uang servis yang sudah dibayar. */
@Composable
internal fun ServiceMoneyDialog(model: StoreViewModel, t: Ticket, kind: CashKind, held: Long, close: () -> Unit) {
    val request = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var amount by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf(CASH_METHOD) }
    val whole = kind == CashKind.DOWN_PAYMENT_BACK
    val title = when (kind) {
        CashKind.DOWN_PAYMENT -> "Terima DP"
        CashKind.DOWN_PAYMENT_BACK -> "Kembalikan DP"
        else -> "Kembalikan uang servis"
    }
    FormDialog(model, title, "Simpan", close, { model.serviceMoney(t, kind, amount, reason, method, request, close) },
        enabled = (whole || (amount.toLongOrNull() ?: 0) > 0) && (kind != CashKind.SERVICE_BACK || reason.isNotBlank()), kind = FormKind.Sheet) {
        if (whole) Text("Serahkan ${moneyLabel(held)} ke ${t.customer}.", style = MaterialTheme.typography.bodyLarge)
        else RupiahField("Jumlah", amount, enabled = !model.busy) { amount = it }
        MethodPicker(method, !model.busy) { method = it }
        if (kind == CashKind.SERVICE_BACK) Field("Alasan pengembalian", reason) { reason = it }
    }
}

/** Retur dari rincian nota: pilih jumlah per barang, tandai yang rusak, isi alasan. */
@Composable
internal fun ReturnDialog(model: StoreViewModel, receipt: SaleReceipt, close: () -> Unit) {
    val request = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val amounts = remember { mutableStateMapOf<String, String>() }
    val broken = remember { mutableStateMapOf<String, Boolean>() }
    var reason by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf(receipt.sale.paymentMethod.takeIf { it in PAYMENT_METHODS } ?: CASH_METHOD) }
    fun left(line: SaleLine) = line.quantity - receipt.returns.filter { it.saleLineId == line.id }.sumOf { it.quantity }
    val rows = receipt.lines.filter { left(it) > 0 }
    // null = isian tidak valid.
    val parsed = rows.associateWith { line ->
        val text = amounts[line.id].orEmpty()
        if (text.isBlank()) 0L else runCatching { quantity(text, UnitOfSale.of(line.unit, line.quantity % 100 != 0L), allowZero = true) }.getOrNull()?.takeIf { it <= left(line) }
    }
    val valid = parsed.values.all { it != null } && parsed.values.any { (it ?: 0) > 0 }
    val refund = if (!valid) 0L else parsed.entries.sumOf { (line, n) -> returnAmount(receipt.sale, line, receipt.returns, n ?: 0) }
    FormDialog(model, "Retur barang", "Simpan retur", close, {
        model.returnSale(receipt.sale.id, parsed.map { (line, n) -> ReturnItem(line.id, n ?: 0, broken[line.id] != true) }, reason, method, request, close)
    }, enabled = valid && reason.isNotBlank(), kind = FormKind.Sheet) {
        for (line in rows) OutlinedPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                val unit = UnitOfSale.of(line.unit, line.quantity % 100 != 0L)
                Text(line.productName, style = MaterialTheme.typography.titleSmall)
                Field("Jumlah retur (paling banyak ${quantityLabel(left(line))} ${unit.label})", amounts[line.id].orEmpty(), quantityKeyboard(unit)) { amounts[line.id] = it }
                if (parsed[line] == null) Text("Jumlah tidak sesuai.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(selected = broken[line.id] != true, onClick = { broken[line.id] = false }, label = { Text("Kembali ke stok") })
                    FilterChip(selected = broken[line.id] == true, onClick = { broken[line.id] = true }, label = { Text("Rusak") })
                }
            }
        }
        Field("Alasan retur", reason) { reason = it }
        Text("Uang dikembalikan lewat", style = MaterialTheme.typography.labelLarge)
        MethodPicker(method, !model.busy) { method = it }
        AmountRow("Uang kembali ke pelanggan", moneyLabel(refund), emphasis = true)
        Text("Untuk tukar barang: simpan retur ini, lalu buat penjualan baru untuk barang penggantinya.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
