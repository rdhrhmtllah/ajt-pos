package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant

private enum class StockFilter(val label: String) { ALL("Semua"), LOW("Perlu perhatian"), OUT("Habis") }

private val DraftSaver = listSaver<ProductDraft, String>(
    save = { listOf(it.name, it.category, it.unit.name, it.price, it.cost, it.minimum, it.barcode, it.purchaseUnit, it.purchaseFactor) },
    restore = { ProductDraft(it[0], it[1], UnitOfSale.valueOf(it[2]), it[3], it[4], it[5], it[6], it[7], it[8]) },
)

private fun movementLabel(kind: String) = when (kind) {
    "PENJUALAN" -> "Penjualan"
    "MASUK" -> "Barang masuk"
    "SERVIS" -> "Pemakaian servis"
    "OPNAME" -> "Opname"
    "KOREKSI" -> "Koreksi stok"
    "BATAL MASUK" -> "Batal penerimaan"
    else -> kind.lowercase().replaceFirstChar { it.uppercase() }
}

@Composable
internal fun Inventory(model: StoreViewModel, openImport: () -> Unit) {
    val products by model.products.collectAsStateWithLifecycle()
    val ready by model.inventoryReady.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(StockFilter.ALL) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var receiving by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var correcting by rememberSaveable { mutableStateOf<String?>(null) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var takingStock by rememberSaveable { mutableStateOf(false) }
    val low = products.count { it.isLow }
    val out = products.count { it.available <= 0 }
    val matches = findProducts(products, search).filter {
        when (filter) {
            StockFilter.ALL -> true
            StockFilter.LOW -> it.isLow
            StockFilter.OUT -> it.available <= 0
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(Modifier.fillMaxWidth().padding(top = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column {
                Text("${products.size} barang", style = MaterialTheme.typography.titleMedium)
                Text(if (low == 0) "Semua stok aman" else "$low perlu perhatian",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton(onClick = { model.clearError(); takingStock = true }, enabled = products.isNotEmpty(),
                    modifier = Modifier.weight(1f).heightIn(min = Space.tap)) { Text("Opname", maxLines = 1) }
                Button(onClick = { model.clearError(); adding = true }, modifier = Modifier.weight(1f).heightIn(min = Space.tap)) {
                    Icon(Icons.Default.Add, null, Modifier.padding(end = Space.xs)); Text("Barang", maxLines = 1)
                }
            }
            TextButton(onClick = { model.clearError(); model.clearImport(); openImport() },
                modifier = Modifier.heightIn(min = Space.tap)) { Text("Impor barang dari CSV") }
        }
        if (model.ownerMode && products.isNotEmpty()) {
            val value = runCatching { products.fold(0L) { sum, p -> Math.addExact(sum, lineTotal(p.stock.coerceAtLeast(0), p.averageCost)) } }.getOrNull()
            if (value != null) Text("Nilai persediaan (modal): ${moneyLabel(value)}", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SearchRow(search, { search = it }, "Cari barang atau barcode")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(StockFilter.entries.toList()) { option ->
                val n = when (option) { StockFilter.ALL -> products.size; StockFilter.LOW -> low; StockFilter.OUT -> out }
                FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text("${option.label} ($n)") })
            }
        }
        if (!ready) LoadingList(6)
        else if (matches.isEmpty()) {
            EmptyState(
                Icons.Default.Search.takeIf { search.isNotBlank() || filter != StockFilter.ALL } ?: AjtIcons.Stock,
                if (products.isEmpty()) "Belum ada barang" else "Barang tidak ditemukan",
                if (products.isEmpty()) "Tambahkan barang pertama untuk mulai mencatat stok." else "Ubah kata kunci atau pilih filter lain.",
                actionLabel = if (products.isEmpty()) "Tambah barang" else null,
                onAction = if (products.isEmpty()) ({ adding = true }) else null,
            )
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(matches, key = { it.id }) { item ->
                OutlinedPanel(Modifier.fillMaxWidth(), onClick = { model.clearError(); detail = item.id }) {
                    Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(AjtIcons.Stock)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                            Text("${item.category} · ${moneyLabel(item.price)} / ${item.unitOfSale.label}",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            StockBadge(item.available, item.minimum)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${quantityLabel(item.stock)} ${item.unitOfSale.label}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            if (item.reserved > 0) Text("ditahan ${quantityLabel(item.reserved)}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (adding) ProductDialog(model, null, products) { adding = false }
    products.firstOrNull { it.id == editing }?.let { item ->
        if (model.ownerMode) ProductDialog(model, item, products) { editing = null }
        else OwnerGate(model) { editing = null }
    }
    products.firstOrNull { it.id == receiving }?.let { item -> ReceiveStockDialog(model, item) { receiving = null } }
    products.firstOrNull { it.id == correcting }?.let { item -> CorrectionDialog(model, item) { correcting = null } }
    products.firstOrNull { it.id == detail }?.let { item ->
        StockDetailSheet(model, item, close = { detail = null },
            receive = { detail = null; receiving = item.id }, edit = { detail = null; editing = item.id },
            correct = { detail = null; correcting = item.id })
    }
    if (takingStock) StocktakeDialog(model, products) { takingStock = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StockDetailSheet(model: StoreViewModel, item: StockItem, close: () -> Unit, receive: () -> Unit, edit: () -> Unit, correct: () -> Unit) {
    val movements by observeMovements(model, item.id)
    val lastReceipt by model.lastReceipt(item.id).collectAsStateWithLifecycle(null)
    var reversing by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        LazyColumn(Modifier.padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(item.name, style = MaterialTheme.typography.titleLarge)
                    Text("${item.category} · ${moneyLabel(item.price)} / ${item.unitOfSale.label}", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    StockBadge(item.available, item.minimum)
                }
            }
            item { AmountRow("Stok fisik", "${quantityLabel(item.stock)} ${item.unitOfSale.label}") }
            item { AmountRow("Ditahan servis", "${quantityLabel(item.reserved)} ${item.unitOfSale.label}") }
            item { AmountRow("Tersedia", "${quantityLabel(item.available)} ${item.unitOfSale.label}", emphasis = true) }
            item { AmountRow("Stok minimum", "${quantityLabel(item.minimum)} ${item.unitOfSale.label}") }
            if (model.ownerMode) item { AmountRow("Modal rata-rata", moneyLabel(item.averageCost)) }
            item {
                Row(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Button(onClick = receive, Modifier.weight(1f).heightIn(min = Space.primaryTap)) { Text("Barang masuk") }
                    OutlinedButton(onClick = correct, Modifier.weight(1f).heightIn(min = Space.primaryTap)) { Text("Koreksi stok") }
                }
                TextButton(onClick = edit, modifier = Modifier.heightIn(min = Space.tap)) {
                    Text(if (model.ownerMode) "Ubah barang dan harga" else "Ubah barang (butuh PIN pemilik)")
                }
            }
            lastReceipt?.takeIf { it.reversalReason == null }?.let { receipt ->
                item {
                    OutlinedPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                            Text("Penerimaan terakhir", style = MaterialTheme.typography.titleSmall)
                            Text("+${quantityLabel(receipt.quantity)} ${item.unitOfSale.label} · ${dateFormat.format(Instant.ofEpochMilli(receipt.createdAt))}",
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { model.clearError(); reversing = true }, modifier = Modifier.heightIn(min = Space.tap)) {
                                Text("Batalkan penerimaan ini", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            item { SectionHeader("Riwayat stok", trailing = "${movements.size} terakhir") }
            if (movements.isEmpty()) item { Text("Belum ada pergerakan stok.", style = MaterialTheme.typography.bodyMedium) }
            items(movements, key = { it.id }) { m ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Column(Modifier.weight(1f)) {
                        Text(movementLabel(m.kind), style = MaterialTheme.typography.bodyLarge)
                        Text(dateFormat.format(Instant.ofEpochMilli(m.createdAt)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text((if (m.quantityDelta > 0) "+" else "") + quantityLabel(m.quantityDelta), style = MaterialTheme.typography.titleSmall,
                        color = if (m.quantityDelta < 0) Ajt.colors.danger.color else Ajt.colors.success.color)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(Space.xl)) }
        }
    }
    if (reversing) lastReceipt?.let { receipt -> ReverseReceiptDialog(model, receipt) { reversing = false } }
}

@Composable
private fun observeMovements(model: StoreViewModel, id: String) =
    model.movements(id).collectAsStateWithLifecycle(emptyList())

@Composable
private fun ReverseReceiptDialog(model: StoreViewModel, receipt: StockReceipt, close: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
    FormDialog(model, "Batalkan penerimaan", "Batalkan penerimaan", close, {
        model.reverseReceipt(receipt.id, reason, pin) { close() }
    }, enabled = reason.isNotBlank() && validExistingPin(pin)) {
        Text("Stok dan modal dikembalikan seperti sebelum penerimaan ini. Hanya bisa dilakukan bila belum ada pergerakan stok sesudahnya.",
            style = MaterialTheme.typography.bodyMedium)
        Field("Alasan pembatalan", reason) { reason = it }
        PinField(pin) { pin = it }
    }
}

@Composable
private fun ProductDialog(model: StoreViewModel, item: StockItem?, all: List<StockItem>, close: () -> Unit) {
    var draft by rememberSaveable(item?.id, stateSaver = DraftSaver) {
        mutableStateOf(if (item == null) ProductDraft() else ProductDraft(
            item.name, item.category, item.unitOfSale, item.price.toString(), item.averageCost.toString(),
            quantityLabel(item.minimum), item.barcode.orEmpty(), item.purchaseUnit.orEmpty(),
            item.purchaseFactor?.let(::quantityLabel).orEmpty(),
        ))
    }
    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
    val categories = androidx.compose.runtime.remember(all) { all.map { it.category }.distinct().sorted().take(8) }
    val price = draft.price.toLongOrNull()
    val cost = draft.cost.toLongOrNull()
    FormDialog(model, if (item == null) "Barang baru" else "Ubah barang", "Simpan", close,
        { model.saveProduct(item?.id, draft, pin, close) },
        enabled = draft.name.isNotBlank() && draft.category.isNotBlank() && validExistingPin(pin), kind = FormKind.Screen) {
        SectionHeader("Identitas")
        Field("Nama barang", draft.name) { draft = draft.copy(name = it) }
        Field("Kategori", draft.category) { draft = draft.copy(category = it) }
        if (categories.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(categories) { c -> FilterChip(selected = draft.category == c, onClick = { draft = draft.copy(category = c) }, label = { Text(c) }) }
        }
        Text("Satuan jual", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            UnitOfSale.entries.forEach { unit ->
                FilterChip(selected = draft.unit == unit, onClick = { draft = draft.copy(unit = unit) }, enabled = item == null,
                    label = { Text(unit.label) })
            }
        }
        if (item != null) Text("Satuan tidak bisa diubah setelah barang dibuat karena stok lama memakai satuan ini.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionHeader("Harga")
        RupiahField("Harga jual per ${draft.unit.label}", draft.price, enabled = true) { draft = draft.copy(price = it) }
        RupiahField("Harga modal per ${draft.unit.label}", draft.cost, enabled = true) { draft = draft.copy(cost = it) }
        if (price != null && cost != null && price > 0) {
            val margin = price - cost
            Text("Margin ${moneyLabel(margin)} (${margin * 100 / price}%)", style = MaterialTheme.typography.bodyMedium,
                color = if (margin < 0) Ajt.colors.danger.color else Ajt.colors.success.color)
        }
        SectionHeader("Stok dan pembelian")
        Field("Stok minimum", draft.minimum, quantityKeyboard(draft.unit)) { draft = draft.copy(minimum = it) }
        Field("Barcode (opsional)", draft.barcode) { draft = draft.copy(barcode = it) }
        Field("Satuan beli (opsional, mis. gulungan)", draft.purchaseUnit) { draft = draft.copy(purchaseUnit = it) }
        if (draft.purchaseUnit.isNotBlank() || draft.purchaseFactor.isNotBlank()) {
            Field("Jumlah ${draft.unit.label} per satuan beli", draft.purchaseFactor, quantityKeyboard(draft.unit)) {
                draft = draft.copy(purchaseFactor = it)
            }
        }
        SectionHeader("Konfirmasi")
        PinField(pin) { pin = it }
    }
}

@Composable
private fun CorrectionDialog(model: StoreViewModel, item: StockItem, close: () -> Unit) {
    var count by rememberSaveable { mutableStateOf("") }
    val requestId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val baseline = rememberSaveable(item.id) { item.stock }
    var reason by rememberSaveable { mutableStateOf<StockAdjustment?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
    FormDialog(model, "Koreksi stok", "Simpan", close,
        { reason?.let { model.adjustStock(mapOf(item.id to CountedStock(count, baseline)), it, note, pin, requestId, close) } },
        enabled = reason != null && count.isNotBlank() && validExistingPin(pin), kind = FormKind.Sheet) {
        Text(item.name, style = MaterialTheme.typography.titleMedium)
        CountField(item, count, baseline) { count = it }
        Text("Alasan (wajib dipilih)", style = MaterialTheme.typography.labelLarge)
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            StockAdjustment.entries.filter { it != StockAdjustment.STOCKTAKE }.forEach { option ->
                FilterChip(selected = reason == option, onClick = { reason = option }, label = { Text(option.label) })
            }
        }
        Field(if (reason == StockAdjustment.OTHER) "Keterangan" else "Keterangan (opsional)", note) { note = it }
        PinField(pin) { pin = it }
    }
}

@Composable
private fun StocktakeDialog(model: StoreViewModel, products: List<StockItem>, close: () -> Unit) {
    var category by rememberSaveable { mutableStateOf("") }
    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
    val counts = model.counts
    var review by rememberSaveable { mutableStateOf(false) }
    val visible = androidx.compose.runtime.remember(products, category) {
        products.filter { it.category.contains(category.trim(), ignoreCase = true) }
    }
    FormDialog(model, "Stok opname", if (review) "Simpan opname" else "Tinjau selisih", close, {
        if (review) model.submitOpname(pin, close) else review = true
    }, enabled = counts.isNotEmpty() && (!review || validExistingPin(pin)), kind = FormKind.Screen, scrollable = false) {
        if (!review) Field("Saring kategori", category) { category = it }
        Text(if (review) "Periksa selisih sebelum disimpan." else "Isi barang yang dihitung. Kolom kosong dilewati. Draf tersimpan otomatis.",
            style = MaterialTheme.typography.bodyMedium)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (visible.isEmpty()) item { Text("Kategori tidak ditemukan.") }
            items(if (review) products.filter { it.id in counts } else visible, key = { it.id }) { item ->
                OutlinedPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        val entry = counts[item.id]
                        if (review && entry != null) {
                            val delta = runCatching { quantity(entry.text, item.unitOfSale, allowZero = true) - entry.baseline }.getOrNull()
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Acuan ${quantityLabel(entry.baseline)} → Fisik ${entry.text} ${item.unitOfSale.label}", Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium)
                                if (delta != null) StatusChip(if (delta == 0L) Tone.Neutral else Tone.Warning,
                                    (if (delta > 0) "+" else "") + quantityLabel(delta))
                            }
                        } else CountField(item, entry?.text.orEmpty(), entry?.baseline ?: item.stock) { model.countStock(item, it) }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${counts.size} barang diisi", style = MaterialTheme.typography.labelLarge)
            if (review) TextButton(onClick = { review = false }) { Text("Ubah hitungan") }
        }
        if (review) PinField(pin) { pin = it }
    }
}

@Composable
private fun CountField(item: StockItem, count: String, baseline: Long, change: (String) -> Unit) {
    val delta = runCatching { quantity(count, item.unitOfSale, allowZero = true) - baseline }.getOrNull()
    val unit = item.unitOfSale.label
    Text("Stok acuan ${quantityLabel(baseline)} $unit", style = MaterialTheme.typography.bodySmall)
    Field("Jumlah fisik ($unit)", count, quantityKeyboard(item.unitOfSale), change = change)
    if (delta != null) Text("Selisih ${if (delta > 0) "+" else ""}${quantityLabel(delta)} $unit", style = MaterialTheme.typography.bodyMedium,
        color = if (delta == 0L) MaterialTheme.colorScheme.onSurfaceVariant else Ajt.colors.warning.color)
}

@Composable
private fun ReceiveStockDialog(model: StoreViewModel, item: StockItem, close: () -> Unit) {
    val requestId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var packages by rememberSaveable { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf("") }
    var paid by rememberSaveable { mutableStateOf("") }
    var supplier by rememberSaveable { mutableStateOf("") }
    val unit = if (packages) item.purchaseUnit.orEmpty() else item.unitOfSale.label
    val received = runCatching {
        if (packages) convertedQuantity(amount, requireNotNull(item.purchaseFactor)) else quantity(amount, item.unitOfSale)
    }.getOrNull()
    val total = paid.toLongOrNull()
    val check = if (received != null && total != null) receiptCostCheck(item.averageCost, received, total) else CostCheck.OK
    var confirmed by rememberSaveable { mutableStateOf(false) }
    var pin by androidx.compose.runtime.remember { mutableStateOf("") }
    FormDialog(model, "Barang masuk", "Simpan", close,
        { model.receiveStock(item, amount, packages, paid, supplier, requestId, confirmed, pin, close) },
        enabled = received != null && total != null && (check == CostCheck.OK || confirmed) &&
            (check != CostCheck.OWNER || validExistingPin(pin)), kind = FormKind.Sheet) {
        Text(item.name, style = MaterialTheme.typography.titleMedium)
        item.purchaseUnit?.let { pack ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(selected = !packages, onClick = { packages = false }, label = { Text(item.unitOfSale.label) })
                FilterChip(selected = packages, onClick = { packages = true }, label = { Text(pack) })
            }
        }
        val keyboard = if (packages) KeyboardType.Number else quantityKeyboard(item.unitOfSale)
        Field("Jumlah ($unit)", amount, keyboard) { amount = it }
        RupiahField("Total harga beli", paid, enabled = true) { paid = it }
        if (received != null && total != null) {
            val each = runCatching { BigDecimalDiv(total, received) }.getOrNull()
            Text("Masuk ${quantityLabel(received)} ${item.unitOfSale.label}" + (each?.let { " · ${moneyLabel(it)} per ${item.unitOfSale.label}" } ?: ""),
                style = MaterialTheme.typography.bodyMedium)
            if (model.ownerMode) Text("Modal rata-rata menjadi ${moneyLabel(averageCost(item.stock, item.averageCost, received, total))}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Field("Pemasok (opsional)", supplier) { supplier = it }
        if (check != CostCheck.OK) {
            InlineBanner(if (total == 0L) "Total harga beli Rp0 akan menurunkan modal rata-rata. Pastikan ini barang gratis atau bonus."
                else "Harga per ${item.unitOfSale.label} jauh berbeda dari modal sebelumnya. Periksa jumlah dan total harga.", tone = Tone.Warning)
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                Text("Saya sudah memeriksa angka ini")
            }
            if (check == CostCheck.OWNER) PinField(pin) { pin = it }
        }
    }
}

private fun BigDecimalDiv(total: Long, units: Long): Long =
    java.math.BigDecimal.valueOf(total).multiply(java.math.BigDecimal(100))
        .divide(java.math.BigDecimal.valueOf(units), 0, java.math.RoundingMode.HALF_UP).longValueExact()
