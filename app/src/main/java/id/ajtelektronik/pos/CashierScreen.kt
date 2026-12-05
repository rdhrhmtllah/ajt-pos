package id.ajtelektronik.pos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

private enum class CashierPanel { CART, PAYMENT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CashierScreen(model: StoreViewModel, openInventory: () -> Unit) {
    val products by model.products.collectAsStateWithLifecycle()
    val ready by model.inventoryReady.collectAsStateWithLifecycle()
    val cart = model.cart
    val currentItems = remember(products) { products.associateBy { it.id } }
    val selected = remember(cart) { cart.associateBy { it.item.id } }
    val subtotal = remember(cart) { runCatching { cart.fold(0L) { sum, line -> Math.addExact(sum, line.total) } }.getOrNull() }
    val receipt = model.receipt?.takeIf { it.justPaid }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val snack = LocalSnack.current
    var panel by rememberSaveable { mutableStateOf<CashierPanel?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var quantityFor by rememberSaveable { mutableStateOf<String?>(null) }
    val categories = remember(products) { products.map { it.category }.distinct().sorted() }
    val matches = remember(products, search, category) {
        findProducts(products, search).filter { category == null || it.category == category }
    }

    fun showPanel(destination: CashierPanel) {
        focus.clearFocus()
        model.clearError()
        panel = destination
    }

    fun finishReceipt() {
        model.closeReceipt()
        panel = null
        search = ""
        category = null
        scope.launch { gridState.scrollToItem(0) }
    }

    fun add(item: StockItem) {
        val count = selected[item.id]?.quantity ?: 0L
        if (item.unitOfSale == UnitOfSale.METER) { quantityFor = item.id; return }
        if (count >= item.available) {
            scope.launch { snack?.show("Stok ${item.name} hanya ${quantityLabel(item.available)} ${item.unitOfSale.label}", Tone.Warning) }
            return
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        model.setLine(item, count + 100)
    }

    fun remove(item: StockItem, quantity: Long) {
        model.setLine(item, 0)
        scope.launch {
            if (snack?.show("${item.name} dihapus dari keranjang", Tone.Neutral, "Urungkan") == true) model.setLine(item, quantity)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= Space.twoPane
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, top = Space.md, bottom = Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it; scope.launch { gridState.scrollToItem(0) } },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Cari barang" },
                        placeholder = { Text("Cari nama atau pindai barcode", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val key = search.trim()
                            val exact = products.firstOrNull { key.isNotEmpty() && it.barcode.equals(key, ignoreCase = true) }
                            val match = exact ?: matches.singleOrNull()?.takeIf { key.isNotEmpty() }
                            when {
                                key.isEmpty() -> {}
                                match == null -> scope.launch { snack?.show("Barang \"$key\" tidak ditemukan", Tone.Warning) }
                                match.available <= 0 -> scope.launch { snack?.show("${match.name} sedang habis", Tone.Warning) }
                                else -> {
                                    val count = selected[match.id]?.quantity ?: 0L
                                    if (count < match.available) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        model.setLine(match, count + minOf(100L, match.available - count))
                                        search = ""
                                        if (exact != null) category = null
                                        scope.launch { gridState.scrollToItem(0) }
                                    } else scope.launch { snack?.show("Stok ${match.name} sudah semua di keranjang", Tone.Warning) }
                                }
                            }
                        }),
                    )
                    if (categories.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            item {
                                FilterChip(selected = category == null, onClick = {
                                    category = null
                                    scope.launch { gridState.scrollToItem(0) }
                                }, label = { Text("Semua") })
                            }
                            items(categories, key = { it }) { option ->
                                FilterChip(selected = category == option, onClick = {
                                    category = option
                                    scope.launch { gridState.scrollToItem(0) }
                                }, label = { Text(option) })
                            }
                        }
                    }
                }
                when {
                    !ready -> Box(Modifier.weight(1f).padding(Space.lg)) { LoadingList(6) }
                    matches.isEmpty() -> Box(Modifier.weight(1f)) {
                        EmptyState(
                            Icons.Default.Search.takeIf { products.isNotEmpty() } ?: AjtIcons.Stock,
                            if (products.isEmpty()) "Belum ada barang" else "Barang tidak ditemukan",
                            if (products.isEmpty()) "Tambahkan barang di menu Stok agar bisa dijual." else "Periksa ejaan atau pilih kategori lain.",
                            actionLabel = if (products.isEmpty()) "Buka Stok" else null,
                            onAction = if (products.isEmpty()) openInventory else null,
                        )
                    }
                    else -> LazyVerticalGrid(
                        GridCells.Adaptive(if (wide) 300.dp else 600.dp),
                        Modifier.weight(1f),
                        state = gridState,
                        contentPadding = PaddingValues(start = Space.lg, end = Space.lg, bottom = Space.md),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SectionHeader("Katalog barang", trailing = "${matches.size} barang")
                        }
                        items(matches, key = { it.id }) { item ->
                            val count = selected[item.id]?.quantity ?: 0L
                            CatalogRow(item, count, onAdd = { add(item) }, onChange = { model.setLine(item, it) },
                                onQuantity = { quantityFor = item.id })
                        }
                    }
                }
                if (!wide) {
                    CheckoutDock(cart.size, subtotal, onCart = { showPanel(CashierPanel.CART) },
                        onPay = { showPanel(CashierPanel.PAYMENT) })
                }
            }
            if (wide) {
                OutlinedPanel(Modifier.width(360.dp).fillMaxHeight().padding(end = Space.lg, bottom = Space.md, top = Space.md)) {
                    CartPanel(cart, currentItems, subtotal, model::setLine, ::remove, onPay = { showPanel(CashierPanel.PAYMENT) },
                        onQuantity = { quantityFor = it }, modifier = Modifier.padding(Space.lg))
                }
            }
        }
    }

    products.firstOrNull { it.id == quantityFor }?.let { item ->
        QuantitySheet(item, selected[item.id]?.quantity ?: 0L, close = { quantityFor = null }) { amount ->
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            model.setLine(item, amount)
            quantityFor = null
        }
    }

    if (panel != null || receipt != null) {
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { !model.busy },
        )
        ModalBottomSheet(
            onDismissRequest = {
                if (!model.busy) {
                    if (receipt != null) finishReceipt()
                    else {
                        panel = null
                        model.clearError()
                    }
                }
            },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            when {
                receipt != null -> ReceiptPanel(receipt, finish = ::finishReceipt)
                panel == CashierPanel.CART -> CartPanel(
                    cart, currentItems, subtotal, model::setLine, ::remove, onPay = { showPanel(CashierPanel.PAYMENT) },
                    onQuantity = { quantityFor = it },
                    modifier = Modifier.heightIn(max = 660.dp).padding(start = Space.lg, end = Space.lg, bottom = Space.lg),
                )
                subtotal != null -> PaymentPanel(model, subtotal, cart.size)
            }
        }
    }
}

@Composable
private fun CatalogRow(item: StockItem, count: Long, onAdd: () -> Unit, onChange: (Long) -> Unit, onQuantity: () -> Unit) {
    val soldOut = item.available <= 0
    val picked = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f).compositeOver(MaterialTheme.colorScheme.surface)
    OutlinedPanel(Modifier.fillMaxWidth(), onClick = if (soldOut) null else onAdd,
        container = if (count > 0) picked else MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.md, end = Space.sm, top = Space.xs, bottom = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    color = if (soldOut) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                Text("${moneyLabel(item.price)} / ${item.unitOfSale.label}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text("Stok ${quantityLabel(item.available)} ${item.unitOfSale.label}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (item.isLow) StockBadge(item.available, item.minimum)
            }
            QuantityStepper(item, count, onChange, onQuantity, compact = item.unitOfSale == UnitOfSale.PCS && count == 0L)
        }
    }
}

@Composable
private fun QuantityStepper(item: StockItem, count: Long, onChange: (Long) -> Unit, onQuantity: () -> Unit, compact: Boolean = false) {
    val focus = LocalFocusManager.current
    fun step(increase: Boolean) {
        focus.clearFocus()
        val amount = if (increase) count + minOf(100L, (item.available - count).coerceAtLeast(0))
            else (count - 100).coerceAtLeast(0).coerceAtMost(item.available)
        onChange(amount)
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                IconButton(onClick = { step(false) }, enabled = count > 0,
                    modifier = Modifier.size(Space.tap).semantics { contentDescription = "Kurangi ${item.name}" }) {
                    Text("−", style = MaterialTheme.typography.titleLarge)
                }
                if (item.unitOfSale == UnitOfSale.METER) {
                    androidx.compose.material3.TextButton(onClick = onQuantity, modifier = Modifier.heightIn(min = Space.tap).width(60.dp)
                        .semantics { contentDescription = "Ubah jumlah ${item.name} (meter)" },
                        contentPadding = PaddingValues(horizontal = Space.xs)) {
                        Text(quantityLabel(count), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    }
                } else {
                    Text(quantityLabel(count), Modifier.width(44.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
            }
            IconButton(
                onClick = { step(true) }, enabled = count < item.available,
                modifier = Modifier.size(Space.tap).semantics { contentDescription = "Tambah ${item.name}" },
            ) {
                Icon(Icons.Default.Add, contentDescription = null,
                    tint = if (count < item.available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
            }
        }
    }
}

/** Lembar jumlah untuk barang meter: angka besar, pilihan cepat, dan papan angka bersama koma. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuantitySheet(item: StockItem, current: Long, close: () -> Unit, set: (Long) -> Unit) {
    var text by rememberSaveable(item.id) { mutableStateOf(if (current > 0) quantityLabel(current) else "") }
    val amount = runCatching { quantity(text, item.unitOfSale, allowZero = true) }.getOrNull()
    val within = amount != null && amount <= item.available
    val total = if (amount != null && amount > 0) runCatching { lineTotal(amount, item.price) }.getOrNull() else null
    val quick = if (item.unitOfSale == UnitOfSale.METER) listOf("1", "2", "2,5", "5", "10", "25", "50") else listOf("1", "2", "5", "10")
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(start = Space.lg, end = Space.lg, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Column {
                Text(item.name, style = MaterialTheme.typography.titleLarge)
                Text("${moneyLabel(item.price)} / ${item.unitOfSale.label} · tersedia ${quantityLabel(item.available)} ${item.unitOfSale.label}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(Space.lg), horizontalAlignment = Alignment.End) {
                    Text("${text.ifEmpty { "0" }} ${item.unitOfSale.label}", style = MaterialTheme.typography.displaySmall, maxLines = 1)
                    Text(when {
                        text.isEmpty() -> "Masukkan jumlah"
                        amount == null -> "Periksa angka"
                        !within -> "Melebihi stok tersedia"
                        total != null -> "Total ${moneyLabel(total)}"
                        else -> " "
                    }, style = MaterialTheme.typography.bodyMedium,
                        color = if (text.isNotEmpty() && (amount == null || !within)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                items(quick) { chip ->
                    FilterChip(selected = text == chip, onClick = { text = chip }, label = { Text(chip) })
                }
            }
            Numpad(if (item.unitOfSale == UnitOfSale.METER) "," else "") { key ->
                text = appendQuantity(text, key, item.unitOfSale == UnitOfSale.METER)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (current > 0) OutlinedButton(onClick = { set(0) }, modifier = Modifier.heightIn(min = Space.primaryTap)) { Text("Hapus") }
                Button(onClick = { set(requireNotNull(amount)) }, enabled = amount != null && within,
                    modifier = Modifier.weight(1f).heightIn(min = Space.primaryTap)) { Text("Selesai") }
            }
        }
    }
}

/** Papan angka 3×4. Kunci kiri bawah dapat berupa "000", "," atau kosong. */
@Composable
internal fun Numpad(bottomLeft: String, modifier: Modifier = Modifier, onKey: (String) -> Unit) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(bottomLeft, "0", "⌫"))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                row.forEach { key ->
                    if (key.isEmpty()) Box(Modifier.weight(1f).height(Space.primaryTap))
                    else FilledTonalButton(onClick = { onKey(key) }, modifier = Modifier.weight(1f).height(Space.primaryTap)
                        .semantics { if (key == "⌫") contentDescription = "Hapus angka terakhir" },
                        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(0.dp)) {
                        Text(key, style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckoutDock(count: Int, subtotal: Long?, onCart: () -> Unit, onPay: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.sm),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                OutlinedButton(onClick = onCart, modifier = Modifier.heightIn(min = Space.primaryTap),
                    contentPadding = PaddingValues(horizontal = Space.md)) {
                    Icon(Icons.Default.ShoppingCart, null, Modifier.size(18.dp).padding(end = 0.dp))
                    Text(" ($count)")
                }
                Button(onClick = onPay, enabled = count > 0 && subtotal != null,
                    modifier = Modifier.weight(1f).heightIn(min = Space.primaryTap),
                    contentPadding = PaddingValues(horizontal = Space.sm)) {
                    Text(subtotal?.let { "Bayar ${moneyLabel(it)}" } ?: "Nilai terlalu besar", textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun CartPanel(
    cart: List<CartLine>,
    current: Map<String, StockItem>,
    subtotal: Long?,
    onCount: (StockItem, Long) -> Unit,
    onRemove: (StockItem, Long) -> Unit,
    onPay: () -> Unit,
    onQuantity: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Keranjang", style = MaterialTheme.typography.titleLarge)
            Text("${cart.size} jenis barang", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            if (cart.isEmpty()) item {
                Text("Keranjang kosong. Ketuk barang di katalog untuk menambahkannya.", Modifier.padding(vertical = Space.md),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(cart, key = { it.item.id }) { line ->
                val item = current[line.item.id] ?: line.item
                Column(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    AmountRow(line.item.name, runCatching { moneyLabel(line.total) }.getOrDefault("Nilai terlalu besar"))
                    Text("${moneyLabel(line.item.price)} / ${line.item.unitOfSale.label}", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        QuantityStepper(item, line.quantity, onChange = { onCount(item, it) }, onQuantity = { onQuantity(item.id) })
                        IconButton(onClick = { onRemove(item, line.quantity) }, modifier = Modifier.size(Space.tap)) {
                            Icon(Icons.Default.Delete, contentDescription = "Hapus ${line.item.name}")
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AmountRow("Subtotal", subtotal?.let(::moneyLabel) ?: "Nilai terlalu besar", emphasis = true)
        Button(onClick = { focus.clearFocus(); onPay() }, enabled = cart.isNotEmpty() && subtotal != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) {
            Text("Bayar tunai", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}
