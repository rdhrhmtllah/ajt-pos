package id.ajtelektronik.pos

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

private enum class CashierPanel { CART, PAYMENT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CashierScreen(model: StoreViewModel, openInventory: () -> Unit) {
    val products by model.products.collectAsStateWithLifecycle()
    val cart = model.cart
    val currentItems = remember(products) { products.associateBy { it.id } }
    val selected = remember(cart) { cart.associateBy { it.item.id } }
    val subtotal = remember(cart) { runCatching { cart.fold(0L) { sum, line -> Math.addExact(sum, line.total) } }.getOrNull() }
    val receipt = model.receipt?.takeIf { it.justPaid }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var panel by rememberSaveable { mutableStateOf<CashierPanel?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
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
        scope.launch { listState.scrollToItem(0) }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= Space.twoPane
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(
                    Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    Text("Kasir", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it; scope.launch { listState.scrollToItem(0) } },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Cari barang" },
                        placeholder = { Text("Cari nama atau barcode", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            val key = search.trim()
                            val exact = products.firstOrNull { key.isNotEmpty() && it.barcode.equals(key, ignoreCase = true) }
                            val match = exact ?: matches.singleOrNull()?.takeIf { key.isNotEmpty() }
                            val count = selected[match?.id]?.quantity ?: 0L
                            if (match != null && count < match.available) {
                                model.setLine(match, count + minOf(100L, match.available - count))
                                search = ""
                                if (exact != null) category = null
                                scope.launch { listState.scrollToItem(0) }
                            }
                        }),
                    )
                    if (categories.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            item {
                                FilterChip(selected = category == null, onClick = {
                                    category = null
                                    scope.launch { listState.scrollToItem(0) }
                                }, label = { Text("Semua") })
                            }
                            items(categories, key = { it }) { option ->
                                FilterChip(selected = category == option, onClick = {
                                    category = option
                                    scope.launch { listState.scrollToItem(0) }
                                }, label = { Text(option) })
                            }
                        }
                    }
                }
                LazyColumn(
                    Modifier.weight(1f),
                    state = listState,
                    contentPadding = PaddingValues(start = Space.lg, end = Space.lg, bottom = Space.md),
                ) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(bottom = Space.sm), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Katalog barang", style = MaterialTheme.typography.titleMedium)
                            Text("${matches.size} barang", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (matches.isEmpty()) {
                        item {
                            Surface(shape = MaterialTheme.shapes.large) {
                                Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                                    Text(if (products.isEmpty()) "Belum ada barang di inventori." else "Barang tidak ditemukan.")
                                    if (products.isEmpty()) OutlinedButton(onClick = openInventory) { Text("Buka inventori") }
                                }
                            }
                        }
                    }
                    items(matches, key = { it.id }) { item ->
                        val count = selected[item.id]?.quantity ?: 0L
                        CatalogRow(item, count) { model.setLine(item, it) }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                if (!wide) {
                    CheckoutDock(cart.size, subtotal, onCart = { showPanel(CashierPanel.CART) },
                        onPay = { showPanel(CashierPanel.PAYMENT) })
                }
            }
            if (wide) {
                Surface(
                    modifier = Modifier.width(330.dp).fillMaxHeight().padding(end = Space.lg, bottom = Space.md),
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    CartPanel(cart, currentItems, subtotal, model::setLine, onPay = { showPanel(CashierPanel.PAYMENT) },
                        modifier = Modifier.padding(Space.lg))
                }
            }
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
                    cart, currentItems, subtotal, model::setLine, onPay = { showPanel(CashierPanel.PAYMENT) },
                    modifier = Modifier.heightIn(max = 660.dp).padding(start = Space.lg, end = Space.lg, bottom = Space.lg),
                )
                subtotal != null -> PaymentPanel(model, subtotal, cart.size)
            }
        }
    }
}

@Composable
private fun CatalogRow(item: StockItem, count: Long, onChange: (Long) -> Unit) {
    Surface(color = if (count > 0) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleSmall)
                Text("${moneyLabel(item.price)} / ${item.unitOfSale.label}", style = MaterialTheme.typography.bodySmall)
                Text(
                    if (item.available == 0L) "Stok habis" else "Stok ${quantityLabel(item.available)} ${item.unitOfSale.label}",
                    color = if (item.available <= item.minimum) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            QuantityStepper(item, count, onChange, compact = item.unitOfSale == UnitOfSale.PCS && count == 0L)
        }
    }
}

@Composable
private fun QuantityStepper(item: StockItem, count: Long, onChange: (Long) -> Unit, compact: Boolean = false) {
    val focus = LocalFocusManager.current
    val display = quantityLabel(count)
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var issue by remember { mutableStateOf<String?>(null) }

    fun validDraft(): Long? = runCatching { quantity(draft.text, item.unitOfSale, allowZero = true) }
        .getOrNull()?.takeIf { it <= item.available }

    fun commit() {
        if (editing && draft.text.isNotBlank()) {
            val amount = validDraft()
            issue = if (amount == null) "Periksa jumlah. Stok ${quantityLabel(item.available)} ${item.unitOfSale.label}." else null
            if (amount != null) onChange(amount)
        }
        editing = false
    }

    fun step(increase: Boolean) {
        val starting = if (editing) validDraft() ?: count else count
        focus.clearFocus()
        issue = null
        val amount = if (increase) starting + minOf(100L, (item.available - starting).coerceAtLeast(0))
            else (starting - 100).coerceAtLeast(0).coerceAtMost(item.available)
        onChange(amount)
    }

    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!compact) {
                    IconButton(onClick = { step(false) }, enabled = count > 0,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "Kurangi ${item.name}" }) {
                        Text("−", style = MaterialTheme.typography.titleMedium)
                    }
                    BasicTextField(
                        value = if (editing) draft else TextFieldValue(display),
                        onValueChange = { draft = it },
                        modifier = Modifier.width(48.dp).heightIn(min = 48.dp)
                            .semantics { contentDescription = "Jumlah ${item.name} (${item.unitOfSale.label})" }
                            .onFocusChanged { state ->
                                if (state.isFocused && !editing) {
                                    draft = TextFieldValue(display, TextRange(0, display.length))
                                    issue = null
                                    editing = true
                                } else if (!state.isFocused && editing) {
                                    commit()
                                }
                            },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(keyboardType = quantityKeyboard(item.unitOfSale), imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        decorationBox = { input -> Box(contentAlignment = Alignment.Center) { input() } },
                    )
                }
                IconButton(
                    onClick = { step(true) }, enabled = count < item.available,
                    modifier = Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer)
                        .semantics { contentDescription = "Tambah ${item.name}" },
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        issue?.let { Text(it, Modifier.width(144.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End) }
    }
}

@Composable
private fun CheckoutDock(count: Int, subtotal: Long?, onCart: () -> Unit, onPay: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                OutlinedButton(onClick = onCart, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = Space.md)) { Text("Keranjang ($count)") }
                Button(onClick = onPay, enabled = count > 0 && subtotal != null,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = Space.sm)) {
                    Text(subtotal?.let { "Bayar ${moneyLabel(it)}" } ?: "Nilai terlalu besar", textAlign = TextAlign.Center)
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
    onPay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Keranjang", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("${cart.size} jenis barang", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.weight(1f, fill = false)) {
            if (cart.isEmpty()) item { Text("Keranjang kosong.", Modifier.padding(vertical = Space.md)) }
            items(cart, key = { it.item.id }) { line ->
                val item = current[line.item.id] ?: line.item
                Column(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AmountRow(line.item.name, runCatching { moneyLabel(line.total) }.getOrDefault("Nilai terlalu besar"))
                    Text("${moneyLabel(line.item.price)} / ${line.item.unitOfSale.label}", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        QuantityStepper(item, line.quantity, onChange = { onCount(item, it) })
                        IconButton(onClick = { onCount(item, 0) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Hapus ${line.item.name}")
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        AmountRow("Subtotal", subtotal?.let(::moneyLabel) ?: "Nilai terlalu besar")
        Button(onClick = { focus.clearFocus(); onPay() }, enabled = cart.isNotEmpty() && subtotal != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Bayar tunai") }
    }
}
