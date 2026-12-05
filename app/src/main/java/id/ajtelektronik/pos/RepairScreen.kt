package id.ajtelektronik.pos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.util.UUID

private enum class Step(val label: String) {
    START("Mulai pengerjaan"), ASSIGN("Ubah teknisi"), PART("Atur suku cadang"), QUOTE("Minta persetujuan"),
    APPROVE("Catat persetujuan"), CANCEL("Batalkan servis"), READY("Siap diambil"), REPRICE("Ubah harga final"), COLLECT("Catat pengambilan")
}

@Composable
fun RepairScreen(model: StoreViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var stage by rememberSaveable { mutableStateOf<Stage?>(null) }
    var limit by rememberSaveable(query, stage) { mutableStateOf(50) }
    var active by rememberSaveable { mutableStateOf<String?>(null) }
    var newTicket by rememberSaveable { mutableStateOf(false) }
    val results by remember(query, stage, limit) {
        model.repairs.tickets(query, stage, limit + 1)
    }.collectAsStateWithLifecycle(null)
    androidx.activity.compose.BackHandler(enabled = active != null && !newTicket) { active = null }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= Space.twoPane
        Row(Modifier.fillMaxSize()) {
            if (wide || active == null) {
                Column(Modifier.weight(1f).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Tiket servis", style = MaterialTheme.typography.headlineSmall)
                        Button(onClick = { model.clearError(); newTicket = true }) { Text("Tiket baru") }
                    }
                    Field("Cari nomor servis, nama, atau telepon", query) { query = it }
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        item { FilterChip(selected = stage == null, onClick = { stage = null }, label = { Text("Semua") }) }
                        items(Stage.entries.toList()) { option ->
                            FilterChip(selected = stage == option, onClick = { stage = option }, label = { Text(option.label) })
                        }
                    }
                    val rows = results
                    if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (rows.isEmpty()) item {
                            Text(if (query.isBlank() && stage == null) "Belum ada tiket. Pilih Tiket baru untuk menerima barang."
                                else "Tidak ada tiket yang cocok. Ubah nama, nomor, atau tahap.")
                        }
                        items(rows.take(limit), key = { it.id }) { row ->
                            Card(Modifier.fillMaxWidth().clickable { active = row.id },
                                colors = CardDefaults.cardColors(containerColor = if (active == row.id)
                                    MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)) {
                                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                                    Text("${row.customer} · ${row.device}", style = MaterialTheme.typography.titleMedium)
                                    Text(row.id, style = MaterialTheme.typography.bodySmall)
                                    TicketStatus(row)
                                }
                            }
                        }
                        if (rows.size > limit) item {
                            TextButton(onClick = { limit += 50 }) { Text("Tampilkan tiket berikutnya") }
                        }
                    }
                }
            }
            if (wide && active == null) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text("Pilih tiket untuk melihat rincian.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            active?.let { id ->
                key(id) {
                    val ticket by remember(id) { model.repairs.observeTicket(id) }.collectAsStateWithLifecycle(null)
                    Box(Modifier.weight(if (wide) 1.2f else 1f)) {
                        val current = ticket
                        if (current == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else TicketDetail(model, current) { active = null }
                    }
                }
            }
        }
    }
    if (newTicket) NewTicket(model, { newTicket = false }) { active = it; newTicket = false }
}

@Composable
private fun TicketStatus(t: Ticket) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when {
        t.cancelled -> colors.errorContainer to colors.onErrorContainer
        t.stage == Stage.READY.name -> colors.primaryContainer to colors.onPrimaryContainer
        t.stage == Stage.WAITING.name -> colors.tertiaryContainer to colors.onTertiaryContainer
        else -> colors.surfaceContainer to colors.onSurfaceVariant
    }
    Surface(color = background, contentColor = foreground, shape = MaterialTheme.shapes.small) {
        Text(status(t), Modifier.padding(horizontal = Space.sm, vertical = Space.xs), style = MaterialTheme.typography.labelMedium)
    }
}

private fun status(t: Ticket) = Stage.valueOf(t.stage).label + if (t.cancelled) " · Batal servis" else ""

@Composable
private fun NewTicket(model: StoreViewModel, close: () -> Unit, select: (String) -> Unit) {
    val id = rememberSaveable { "AJT-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase() }
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var device by rememberSaveable { mutableStateOf("") }
    var complaint by rememberSaveable { mutableStateOf("") }
    FormDialog(model, "Terima barang servis", "Simpan", close, {
        model.createTicket(id, name, phone, address, device, complaint) { select(id) }
    }, enabled = listOf(name, phone, address, device, complaint).all { it.isNotBlank() }) {
        Text("Nomor label: $id")
        Field("Nama pelanggan", name) { name = it }
        Field("Nomor telepon", phone, KeyboardType.Phone) { phone = it }
        Field("Alamat", address) { address = it }
        Field("Barang", device) { device = it }
        Field("Keluhan", complaint) { complaint = it }
    }
}

@Composable
private fun TicketDetail(model: StoreViewModel, t: Ticket, close: () -> Unit) {
    val loadedParts by remember(t.id) { model.repairs.parts(t.id) }.collectAsStateWithLifecycle(null)
    val parts = loadedParts.orEmpty()
    val products by model.products.collectAsStateWithLifecycle()
    var step by remember(t.id) { mutableStateOf<Step?>(null) }
    val stage = Stage.valueOf(t.stage)
    val options = when (stage) {
        Stage.RECEIVED -> listOf(Step.START, Step.ASSIGN, Step.CANCEL)
        Stage.WORKING -> listOf(Step.PART, Step.ASSIGN, Step.QUOTE, Step.READY, Step.CANCEL)
        Stage.WAITING -> listOf(Step.APPROVE, Step.ASSIGN, Step.CANCEL)
        Stage.READY -> if (t.cancelled) listOf(Step.COLLECT) else listOf(Step.COLLECT, Step.REPRICE, Step.PART, Step.CANCEL)
        Stage.COLLECTED -> emptyList()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        TextButton(onClick = close) { Text("Kembali ke daftar") }
        Text(t.id, style = MaterialTheme.typography.headlineSmall)
        TicketStatus(t)
        Text("${t.device} · ${t.complaint}")
        Text("${t.customer} · ${t.phone}\n${t.address}")
        Text("Teknisi: ${t.technician.ifBlank { "Belum ditentukan" }}")
        t.estimate?.let { Text("Estimasi: ${moneyLabel(it)}") }
        t.approved?.let { Text("Disetujui: ${moneyLabel(it)}") }
        t.price?.let { Text("Harga final: ${moneyLabel(it)}") }
        t.cash?.let { Text("${t.paymentMethod ?: CASH_METHOD}: ${moneyLabel(it)} · Kembali: ${moneyLabel(it - requireNotNull(t.price))}") }
        t.pickedAt?.let { Text("Diambil: ${dateFormat.format(Instant.ofEpochMilli(it))}") }
        if (loadedParts == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (part in parts) {
            products.find { it.id == part.productId }?.let { item ->
                Text("${item.name} · ${quantityLabel(part.quantity)} ${item.unitOfSale.label}")
                part.consumed?.let { Text("Terpakai ${quantityLabel(it)} · Kembali layak jual ${quantityLabel(part.quantity - it)}") }
            }
        }
        options.forEachIndexed { index, option ->
            val enabled = !model.busy && loadedParts != null && parts.all { part -> products.any { it.id == part.productId } }
            val choose = {
                model.clearError()
                if (option == Step.START) model.repairAction(t, RepairAction.Start, "") {} else step = option
            }
            if (index == 0) Button(onClick = choose, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(option.label) }
            else OutlinedButton(onClick = choose, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(option.label) }
        }
        if (step == null) ErrorText(model.error)
    }
    step?.let { selected ->
        key(selected, t.id) { ChangeTicket(model, t, selected, parts, products) { step = null } }
    }
}

@Composable
private fun ChangeTicket(model: StoreViewModel, t: Ticket, step: Step, parts: List<RepairPart>,
                         products: List<StockItem>, close: () -> Unit) {
    var value by remember { mutableStateOf(when (step) {
        Step.READY -> t.approved?.toString().orEmpty()
        Step.REPRICE -> t.price?.toString().orEmpty()
        Step.ASSIGN -> t.technician
        Step.APPROVE -> t.estimate?.toString().orEmpty()
        Step.COLLECT -> t.price?.toString().orEmpty()
        else -> ""
    }) }
    var priceReason by rememberSaveable { mutableStateOf("") }
    val setsPrice = step == Step.READY || step == Step.REPRICE
    val needsPin = step == Step.CANCEL || (setsPrice && (t.approved == null || value.toLongOrNull() != t.approved))
    val needsReason = step == Step.REPRICE || (setsPrice && needsPin && t.approved != null)
    val expected = remember { t }
    var query by remember { mutableStateOf("") }
    var product by remember { mutableStateOf<StockItem?>(null) }
    val used = remember { mutableStateMapOf<String, String>() }
    var pin by remember { mutableStateOf("") }
    FormDialog(model, step.label, "Konfirmasi", close, {
        val action = when (step) {
            Step.START -> RepairAction.Start
            Step.ASSIGN -> RepairAction.Assign(value)
            Step.PART -> RepairAction.Reserve(requireNotNull(product).id, value)
            Step.QUOTE -> RepairAction.Quote(value)
            Step.APPROVE -> RepairAction.Approve(value)
            Step.READY -> RepairAction.Ready(value, priceReason)
            Step.REPRICE -> RepairAction.Reprice(value, priceReason)
            Step.CANCEL -> RepairAction.Cancel(used.toMap())
            Step.COLLECT -> RepairAction.Collect(value)
        }
        model.repairAction(expected, action, pin, close)
    }, enabled = (step != Step.PART || product != null) && (!needsPin || validExistingPin(pin)) && (!needsReason || priceReason.isNotBlank())) {
        when (step) {
            Step.START -> Text("Mulai pengerjaan ${t.device}?")
            Step.ASSIGN -> {
                Field("Nama teknisi (boleh kosong)", value) { value = it }
                model.operatorName?.let { name ->
                    TextButton(onClick = { value = name }) { Text("Tugaskan ke saya · $name") }
                }
            }
            Step.PART -> {
                Field("Cari suku cadang", query) { query = it }
                LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(findProducts(products, query), key = { it.id }) { item ->
                        TextButton(onClick = {
                            product = item
                            value = parts.find { it.productId == item.id }?.quantity?.let(::quantityLabel).orEmpty()
                        }) { Text("${item.name} · tersedia ${quantityLabel(item.available)} ${item.unitOfSale.label}") }
                    }
                }
                product?.let { Field("Total ${it.name} (${it.unitOfSale.label}), 0 untuk melepas", value, quantityKeyboard(it.unitOfSale)) { v -> value = v } }
            }
            Step.CANCEL -> {
                Text("Pengecekan gratis. Isi jumlah terpakai setiap part, termasuk 0 bila semua kembali layak jual.")
                for (p in parts) {
                    val item = products.find { it.id == p.productId } ?: continue
                    val count = used[p.productId].orEmpty()
                    Field("Terpakai dari ${quantityLabel(p.quantity)} ${item.unitOfSale.label} ${item.name}", count, quantityKeyboard(item.unitOfSale)) {
                        used[p.productId] = it
                    }
                    runCatching { quantity(count, item.unitOfSale, true) }.getOrNull()?.takeIf { it <= p.quantity }?.let {
                        Text("Kembali layak jual: ${quantityLabel(p.quantity - it)} ${item.unitOfSale.label}")
                    }
                }
            }
            Step.COLLECT -> {
                Text("Tagihan ${moneyLabel(requireNotNull(t.price))}. Konfirmasi jumlah akhir suku cadang:")
                if (parts.isEmpty()) Text("Tanpa suku cadang")
                for (p in parts) products.find { it.id == p.productId }?.let {
                    Text("${it.name}: ${quantityLabel(p.consumed ?: p.quantity)} ${it.unitOfSale.label}")
                }
                Field("Uang tunai diterima (Rp)", value, KeyboardType.Number, enabled = !t.cancelled) { value = it }
            }
            else -> Field(when (step) {
                Step.QUOTE -> "Estimasi (Rp)"
                Step.APPROVE -> "Nominal disetujui pelanggan (Rp)"
                else -> "Harga final (Rp)"
            }, value, KeyboardType.Number) { value = it }
        }
        if (needsReason) Field("Alasan perubahan harga", priceReason) { priceReason = it }
        if (needsPin) PinField(pin) { pin = it }
    }
}

