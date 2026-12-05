package id.ajtelektronik.pos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val storeZone = ZoneId.of("Asia/Jakarta")
internal val dateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(storeZone)
private enum class Page(val label: String, val icon: ImageVector) {
    CASHIER("Kasir", Icons.Default.ShoppingCart),
    STOCK("Stok", Icons.AutoMirrored.Filled.List),
    SALES("Penjualan", Icons.Default.DateRange),
    REPAIRS("Servis", Icons.AutoMirrored.Filled.List),
    AUDIT("Log", Icons.Default.Info)
}

@Composable
fun StoreApp(model: StoreViewModel) {
    val count by model.operatorCount.collectAsStateWithLifecycle()
    val operator = model.operatorName
    var page by rememberSaveable { mutableStateOf(Page.CASHIER) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun navigate(destination: Page) {
        model.clearError()
        page = destination
    }

    val snack = remember { androidx.compose.material3.SnackbarHostState() }
    val messages = androidx.compose.runtime.rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(model.notice) {
        model.notice?.let { text ->
            model.clearNotice()
            snack.currentSnackbarData?.dismiss()
            messages.launch { snack.showSnackbar(text) }
        }
    }
    Scaffold(
        snackbarHost = { androidx.compose.material3.SnackbarHost(snack) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().height(48.dp).padding(horizontal = Space.md),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_ajt_pos), contentDescription = null, modifier = Modifier.size(32.dp))
                        Text("AJT POS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    if (operator != null) {
                        TextButton(onClick = model::lock, enabled = !model.busy) { Text("Ganti petugas · $operator", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                    }
                }
            }
        },
        bottomBar = {
            if (operator != null && !keyboardOpen) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    NavigationBar(
                        modifier = Modifier.navigationBarsPadding().height(64.dp),
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets(0, 0, 0, 0),
                    ) {
                        Page.entries.forEach { destination ->
                            NavigationBarItem(
                                selected = page == destination,
                                onClick = { navigate(destination) },
                                icon = { Icon(destination.icon, contentDescription = null) },
                                label = { Text(destination.label) },
                                alwaysShowLabel = true,
                            )
                        }
                    }
                }
            }
        },
    ) { inset ->
        Box(Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset).imePadding()) {
            when {
                count == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                operator == null -> SignIn(model, count == 0)
                else -> when (page) {
                    Page.CASHIER -> CashierScreen(model, openInventory = { navigate(Page.STOCK) })
                    Page.STOCK -> Inventory(model)
                    Page.SALES -> SalesHistory(model)
                    Page.REPAIRS -> RepairScreen(model)
                    Page.AUDIT -> ActivityLog(model)
                }
            }
        }
    }
    model.receipt?.takeUnless { it.justPaid }?.let { receipt ->
        ReceiptHistorySheet(receipt, close = model::closeReceipt)
    }
}

@Composable
private fun SignIn(model: StoreViewModel, setup: Boolean) {
    var name by rememberSaveable { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(if (setup) "Siapkan pemilik" else "Pilih petugas", style = MaterialTheme.typography.headlineMedium)
        if (setup) {
            Field("Nama pemilik", name) { name = it }
            PinField(pin) { pin = it }
            PinField(confirm, "Ulangi PIN") { confirm = it }
            BackupControl(model, restore = true)
        } else {
            val names by model.staffNames.collectAsStateWithLifecycle()
            Field("Cari atau isi nama petugas", name) { name = it }
            names.filter { it.contains(name.trim(), ignoreCase = true) }.take(8).forEach { candidate ->
                OutlinedStaffButton(candidate, !model.busy) { model.unlock(candidate, "", false, "") }
            }
        }
        ErrorText(model.error)
        Button(
            onClick = { model.unlock(name, pin, setup, confirm) },
            enabled = !model.busy && name.isNotBlank() && (!setup || (pin.length in 6..12 && confirm == pin)),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (setup) "Simpan dan buka kasir" else "Buka kasir") }
    }
}

@Composable
private fun OutlinedStaffButton(name: String, enabled: Boolean, open: () -> Unit) {
    androidx.compose.material3.OutlinedButton(onClick = open, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(name) }
}

@Composable
private fun Inventory(model: StoreViewModel) {
    val products by model.products.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    var adding by rememberSaveable { mutableStateOf(false) }
    var receiving by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var correcting by rememberSaveable { mutableStateOf<String?>(null) }
    var takingStock by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("Inventori", style = MaterialTheme.typography.headlineSmall)
            Button(onClick = { model.clearError(); adding = true }) { Text("Barang baru") }
        }
        Field("Cari nama, kategori, atau barcode", search) { search = it }
        TextButton(onClick = { model.clearError(); takingStock = true }, enabled = products.isNotEmpty()) {
            Text("Stok opname")
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            val matches = findProducts(products, search)
            if (matches.isEmpty()) {
                item { Text(if (search.isBlank()) "Belum ada barang. Tambahkan barang untuk mencatat stok masuk."
                    else "Barang tidak ditemukan.") }
            }
            items(matches, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = Space.md)) {
                        ProductRow(item)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            if (model.ownerMode) Text("Modal ${moneyLabel(item.averageCost)}")
                            TextButton(onClick = { model.clearError(); editing = item.id }) { Text("Ubah") }
                            TextButton(onClick = { model.clearError(); receiving = item.id }) { Text("Barang masuk") }
                        }
                        TextButton(onClick = { model.clearError(); correcting = item.id }) { Text("Koreksi stok") }
                    }
                }
            }
        }
    }
    if (adding) ProductDialog(model, null) { adding = false }
    products.firstOrNull { it.id == editing }?.let { item ->
        if (model.ownerMode) ProductDialog(model, item) { editing = null }
        else OwnerGate(model, { editing = null })
    }
    products.firstOrNull { it.id == receiving }?.let { item ->
        ReceiveStockDialog(model, item) { receiving = null }
    }
    products.firstOrNull { it.id == correcting }?.let { item ->
        CorrectionDialog(model, item) { correcting = null }
    }
    if (takingStock) StocktakeDialog(model, products) { takingStock = false }
}

@Composable
private fun ProductDialog(model: StoreViewModel, item: StockItem?, close: () -> Unit) {
    var draft by remember(item?.id) {
        mutableStateOf(if (item == null) ProductDraft() else ProductDraft(
            item.name, item.category, item.unitOfSale, item.price.toString(), item.averageCost.toString(),
            quantityLabel(item.minimum), item.barcode.orEmpty(), item.purchaseUnit.orEmpty(),
            item.purchaseFactor?.let(::quantityLabel).orEmpty(),
        ))
    }
    var pin by remember { mutableStateOf("") }
    FormDialog(model, if (item == null) "Barang baru" else "Ubah barang", "Simpan", close,
        { model.saveProduct(item?.id, draft, pin, close) }) {
        Field("Nama barang", draft.name) { draft = draft.copy(name = it) }
        Field("Kategori", draft.category) { draft = draft.copy(category = it) }
        Text("Satuan jual", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            UnitOfSale.entries.forEach { unit ->
                FilterChip(selected = draft.unit == unit, onClick = { draft = draft.copy(unit = unit) }, enabled = item == null,
                    label = { Text(unit.label) })
            }
        }
        Field("Harga jual per ${draft.unit.label} (Rp)", draft.price, KeyboardType.Number) { draft = draft.copy(price = it) }
        Field("Harga modal per ${draft.unit.label} (Rp)", draft.cost, KeyboardType.Number) { draft = draft.copy(cost = it) }
        Field("Stok minimum", draft.minimum, quantityKeyboard(draft.unit)) { draft = draft.copy(minimum = it) }
        Field("Barcode (opsional)", draft.barcode) { draft = draft.copy(barcode = it) }
        Field("Satuan beli (opsional)", draft.purchaseUnit) { draft = draft.copy(purchaseUnit = it) }
        if (draft.purchaseUnit.isNotBlank() || draft.purchaseFactor.isNotBlank()) {
            Field("Jumlah ${draft.unit.label} per satuan beli", draft.purchaseFactor, quantityKeyboard(draft.unit)) {
                draft = draft.copy(purchaseFactor = it)
            }
        }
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
    var pin by remember { mutableStateOf("") }
    FormDialog(model, "Koreksi stok", "Simpan", close,
        { reason?.let { model.adjustStock(mapOf(item.id to CountedStock(count, baseline)), it, note, pin, requestId, close) } },
        enabled = reason != null) {
        Text(item.name, style = MaterialTheme.typography.titleMedium)
        CountField(item, count, baseline) { count = it }
        Text("Alasan", style = MaterialTheme.typography.labelLarge)
        StockAdjustment.entries.filter { it != StockAdjustment.STOCKTAKE }.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                row.forEach { option ->
                    FilterChip(selected = reason == option, onClick = { reason = option },
                        label = { Text(option.label) })
                }
            }
        }
        Field(if (reason == StockAdjustment.OTHER) "Keterangan" else "Keterangan (opsional)", note) { note = it }
        PinField(pin) { pin = it }
    }
}

@Composable
private fun StocktakeDialog(model: StoreViewModel, products: List<StockItem>, close: () -> Unit) {
    var category by rememberSaveable { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    val counts = model.counts
    var review by rememberSaveable { mutableStateOf(false) }
    val visible = remember(products, category) {
        products.filter { it.category.contains(category.trim(), ignoreCase = true) }
    }
    FormDialog(model, "Stok opname", if (review) "Simpan opname" else "Tinjau selisih", close, {
        if (review) model.submitOpname(pin, close) else review = true
    }, enabled = counts.isNotEmpty() && (!review || pin.isNotEmpty())) {
        if (!review) Field("Saring kategori", category) { category = it }
        Text("Isi barang yang dihitung. Kolom kosong dilewati.")
        LazyColumn(Modifier.heightIn(max = 270.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (visible.isEmpty()) item { Text("Kategori tidak ditemukan.") }
            items(if (review) products.filter { it.id in counts } else visible, key = { it.id }) { item ->
                Column {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    val entry = counts[item.id]
                    if (review && entry != null) {
                        Text("Acuan ${quantityLabel(entry.baseline)} · Fisik ${entry.text} ${item.unitOfSale.label}")
                    } else CountField(item, entry?.text.orEmpty(), entry?.baseline ?: item.stock) { model.countStock(item, it) }
                }
            }
        }
        Text("${counts.size} barang diisi · Draf tersimpan")
        if (review) {
            TextButton(onClick = { review = false }) { Text("Ubah hitungan") }
            PinField(pin) { pin = it }
        }
    }
}

@Composable
private fun CountField(item: StockItem, count: String, baseline: Long, change: (String) -> Unit) {
    val delta = runCatching { quantity(count, item.unitOfSale, allowZero = true) - baseline }.getOrNull()
    val unit = item.unitOfSale.label
    Text("Stok acuan ${quantityLabel(baseline)} $unit")
    Field("Jumlah fisik ($unit)", count, quantityKeyboard(item.unitOfSale), change = change)
    if (delta != null) Text("Selisih ${if (delta > 0) "+" else ""}${quantityLabel(delta)} $unit")
}

@Composable
private fun ReceiveStockDialog(model: StoreViewModel, item: StockItem, close: () -> Unit) {
    val requestId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var packages by rememberSaveable { mutableStateOf(false) }
    var amount by rememberSaveable { mutableStateOf("") }
    var paid by rememberSaveable { mutableStateOf("") }
    var supplier by rememberSaveable { mutableStateOf("") }
    val unit = if (packages) item.purchaseUnit.orEmpty() else item.unitOfSale.label
    FormDialog(model, "Barang masuk", "Simpan", close,
        { model.receiveStock(item, amount, packages, paid, supplier, requestId, close) }) {
        Text(item.name, style = MaterialTheme.typography.titleMedium)
        item.purchaseUnit?.let { pack ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(selected = !packages, onClick = { packages = false }, label = { Text(item.unitOfSale.label) })
                FilterChip(selected = packages, onClick = { packages = true }, label = { Text(pack) })
            }
        }
        val keyboard = if (packages) KeyboardType.Number else quantityKeyboard(item.unitOfSale)
        Field("Jumlah ($unit)", amount, keyboard) { amount = it }
        Field("Total harga beli (Rp)", paid, KeyboardType.Number) { paid = it }
        Field("Pemasok (opsional)", supplier) { supplier = it }
    }
}

@Composable
private fun SalesHistory(model: StoreViewModel) {
    val sales by model.sales.collectAsStateWithLifecycle()
    val today = LocalDate.now(storeZone)
    val totalToday = remember(sales, today) {
        sales.filter { Instant.ofEpochMilli(it.createdAt).atZone(storeZone).toLocalDate() == today }
            .fold(java.math.BigInteger.ZERO) { total, sale -> total.add(java.math.BigInteger.valueOf(sale.total)) }
    }
    LazyColumn(contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item {
            Text("Penjualan hari ini", style = MaterialTheme.typography.titleMedium)
            Text("Rp" + java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("id-ID"))
                .format(totalToday), style = MaterialTheme.typography.headlineMedium)
            ErrorText(model.error)
        }
        if (sales.isEmpty()) item { Text("Belum ada penjualan.") }
        items(sales, key = { it.id }) { sale ->
            Card(Modifier.fillMaxWidth().clickable { model.showReceipt(sale) }) {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    AmountRow(dateFormat.format(Instant.ofEpochMilli(sale.createdAt)), moneyLabel(sale.total))
                    Text(sale.operatorName, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ActivityLog(model: StoreViewModel) {
    val events by model.audit.collectAsStateWithLifecycle()
    LazyColumn(contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { BackupControl(model, restore = false) }
        item { OwnerSettings(model) }
        if (model.ownerMode) items(events, key = { it.id }) { event ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(event.description, style = MaterialTheme.typography.titleSmall)
                    Text("${event.operatorName} · ${dateFormat.format(Instant.ofEpochMilli(event.createdAt))}",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ProductRow(item: StockItem) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        AmountRow(item.name, moneyLabel(item.price))
        val stock = "${item.category} · Fisik ${quantityLabel(item.stock)} · Tersedia ${quantityLabel(item.available)} ${item.unitOfSale.label}"
        Text(if (item.available <= item.minimum) "$stock · Menipis" else stock,
            style = MaterialTheme.typography.bodySmall,
            color = if (item.available <= item.minimum) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AmountRow(label: String, amount: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(amount, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun FormDialog(
    model: StoreViewModel, title: String, action: String, close: () -> Unit, submit: () -> Unit,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dismiss = { model.clearError(); close() }
    AlertDialog(
        onDismissRequest = { if (!model.busy) dismiss() },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                    content = content,
                )
                ErrorText(model.error)
            }
        },
        confirmButton = { Button(onClick = submit, enabled = enabled && !model.busy) { Text(if (model.busy) "Menyimpan…" else action) } },
        dismissButton = { TextButton(onClick = dismiss, enabled = !model.busy) { Text("Batal") } },
    )
}

@Composable
internal fun ErrorText(message: String?) {
    if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun PinField(
    value: String, label: String = "PIN pemilik", enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(), change: (String) -> Unit,
) {
    Field(label, value, KeyboardType.NumberPassword, PasswordVisualTransformation(), enabled, modifier) {
        change(it.filter { digit -> digit in '0'..'9' }.take(12))
    }
}

@Composable
internal fun Field(
    label: String, value: String, keyboard: KeyboardType = KeyboardType.Text,
    transformation: VisualTransformation = VisualTransformation.None, enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(), change: (String) -> Unit,
) {
    OutlinedTextField(value = value, onValueChange = { if (it.length <= 2048) change(it) }, label = { Text(label) }, enabled = enabled,
        singleLine = true, modifier = modifier, shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), visualTransformation = transformation)
}

internal fun quantityKeyboard(unit: UnitOfSale) =
    if (unit == UnitOfSale.PCS) KeyboardType.Number else KeyboardType.Decimal

internal fun findProducts(products: List<StockItem>, search: String): List<StockItem> {
    val query = search.trim()
    if (query.isEmpty()) return products
    return products.filter {
        it.name.contains(query, ignoreCase = true) || it.category.contains(query, ignoreCase = true)
            || it.barcode?.contains(query, ignoreCase = true) == true
    }
}
