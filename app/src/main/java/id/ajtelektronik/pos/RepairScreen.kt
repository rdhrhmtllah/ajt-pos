package id.ajtelektronik.pos

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant

private enum class Step(val label: String, val short: String = label) {
    START("Mulai pengerjaan"), ASSIGN("Ubah teknisi", "Teknisi"), PART("Atur suku cadang", "Suku cadang"),
    QUOTE("Minta persetujuan", "Estimasi"), APPROVE("Catat persetujuan"), CANCEL("Batalkan servis", "Pelanggan menolak"),
    READY("Siap diambil"), REPRICE("Ubah harga final", "Ubah harga"), COLLECT("Catat pengambilan"),
    ABANDON("Tutup tanpa pengambilan")
}

private const val TICKET_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

/** Nomor servis pendek tanpa huruf yang mudah tertukar (0/O, 1/I/L). */
internal fun newTicketNumber(random: java.util.Random = java.security.SecureRandom()): String =
    "AJT-" + (1..8).map { TICKET_ALPHABET[random.nextInt(TICKET_ALPHABET.length)] }.joinToString("")
        .let { it.substring(0, 4) + "-" + it.substring(4) }

/** Umur dihitung sejak pergantian tahap terakhir. Nama tahap sudah ada di chip, jadi tidak diulang. */
private fun ageText(t: Ticket): String {
    val days = ((System.currentTimeMillis() - (t.stageChangedAt ?: t.createdAt)) / 86_400_000L).toInt()
    return if (days <= 0) "sejak hari ini" else "$days hari di tahap ini"
}

@Composable
fun RepairScreen(model: StoreViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var stage by rememberSaveable { mutableStateOf<Stage?>(null) }
    var limit by rememberSaveable(query, stage) { mutableStateOf(50) }
    var active by rememberSaveable { mutableStateOf<String?>(null) }
    var newTicket by rememberSaveable { mutableStateOf(false) }
    var claim by rememberSaveable { mutableStateOf<String?>(null) }
    val results by remember(query, stage, limit) {
        model.repairs.tickets(query, stage, limit + 1)
    }.collectAsStateWithLifecycle(null)
    val ready by model.repairs.ready.collectAsStateWithLifecycle(emptyList())
    var toTell by rememberSaveable { mutableStateOf(false) }
    val due = ready.filter { newsDue(it.ticket.readyAt, it.told, System.currentTimeMillis()) != null }.map { it.ticket }
    val stageCounts by model.repairs.stageCounts.collectAsStateWithLifecycle(emptyList())
    androidx.activity.compose.BackHandler(enabled = active != null && !newTicket) { active = null }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= Space.twoPane
        Row(Modifier.fillMaxSize()) {
            if (wide || active == null) {
                Column(Modifier.weight(1f).padding(horizontal = Space.lg).padding(top = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SearchRow(query, { query = it; toTell = false }, "Cari tiket, nama, telepon",
                        actionLabel = "Tiket baru", onAction = { model.clearError(); newTicket = true })
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        item {
                            FilterChip(selected = stage == null && !toTell, onClick = { stage = null; toTell = false },
                                label = { Text("Semua (${stageCounts.sumOf { it.n }})") })
                        }
                        if (due.isNotEmpty() || toTell) item {
                            FilterChip(selected = toTell, onClick = { toTell = !toTell; stage = null; query = "" }, label = { Text("Perlu dikabari (${due.size})") })
                        }
                        items(Stage.entries.toList()) { option ->
                            val n = stageCounts.firstOrNull { it.stage == option.name }?.n ?: 0
                            FilterChip(selected = stage == option, onClick = { stage = option; toTell = false }, label = { Text("${option.label} ($n)") })
                        }
                    }
                    val rows = if (toTell) due else results
                    if (rows == null) LoadingList(5, Modifier.padding(top = Space.md))
                    else LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (rows.isEmpty()) item {
                            if (toTell) EmptyState(Icons.Default.Call, "Semua pelanggan sudah dikabari", "Servis yang siap diambil muncul di sini sampai pelanggannya dikabari.")
                            else if (query.isBlank() && stage == null) EmptyState(Icons.Default.Add, "Belum ada tiket servis",
                                "Terima barang pelanggan untuk membuat nomor servis dan label.", actionLabel = "Tiket baru",
                                onAction = { model.clearError(); newTicket = true })
                            else EmptyState(Icons.Default.Search, "Tiket tidak ditemukan", "Ubah nama, nomor, atau pilih tahap lain.")
                        }
                        items(rows.take(limit), key = { it.id }) { row ->
                            OutlinedPanel(Modifier.fillMaxWidth(), onClick = { active = row.id }) {
                                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(row.customer, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                                        Text(row.displayNumber, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(row.device, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        StageChip(row)
                                        Text(row.price?.let { moneyLabel(it) } ?: ageText(row), style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        if (rows.size > limit) item {
                            TextButton(onClick = { limit += 50 }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Tampilkan tiket berikutnya") }
                        }
                    }
                }
            }
            if (wide && active == null) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text("Pilih tiket untuk melihat rincian.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            active?.let { id ->
                key(id) {
                    val ticket by remember(id) { model.repairs.observeTicket(id) }.collectAsStateWithLifecycle(null)
                    Box(Modifier.weight(if (wide) 1.2f else 1f)) {
                        val current = ticket
                        if (current == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else TicketDetail(model, current, { model.clearError(); claim = current.id; newTicket = true }) { active = null }
                    }
                }
            }
        }
    }
    if (newTicket) {
        val origin by remember(claim) { model.repairs.observeTicket(claim.orEmpty()) }.collectAsStateWithLifecycle(null)
        val source = origin
        if (claim == null || source != null) NewTicket(model, source, { newTicket = false; claim = null }) { active = it; newTicket = false; claim = null }
    }
}

@Composable
private fun NewTicket(model: StoreViewModel, claim: Ticket?, close: () -> Unit, select: (String) -> Unit) {
    val id = rememberSaveable { newTicketNumber() }
    var name by rememberSaveable { mutableStateOf(claim?.customer.orEmpty()) }
    var phone by rememberSaveable { mutableStateOf(claim?.phone.orEmpty()) }
    var address by rememberSaveable { mutableStateOf(claim?.address.orEmpty()) }
    var device by rememberSaveable { mutableStateOf(claim?.device.orEmpty()) }
    var deposit by rememberSaveable { mutableStateOf("") }
    var method by rememberSaveable { mutableStateOf(CASH_METHOD) }
    var complaint by rememberSaveable { mutableStateOf("") }
    FormDialog(model, if (claim == null) "Terima barang servis" else "Klaim garansi", "Simpan tiket", close, {
        model.createTicket(id, name, phone, address, device, complaint, deposit, method, claim?.id) { select(id) }
    }, enabled = listOf(name, phone, address, device, complaint).all { it.isNotBlank() }, kind = FormKind.Screen) {
        if (claim != null) InlineBanner("Klaim garansi dari servis ${claim.displayNumber}. Isi harga Rp0 bila perbaikannya gratis.", tone = Tone.Info)
        SectionHeader("Pelanggan")
        Field("Nama pelanggan", name) { name = it }
        Field("Nomor telepon", phone, KeyboardType.Phone) { phone = it }
        Field("Alamat", address) { address = it }
        SectionHeader("Barang")
        Field("Barang", device) { device = it }
        Field("Keluhan", complaint) { complaint = it }
        SectionHeader("DP (boleh kosong)")
        // Cara bayar di atas isian: di bawahnya akan tertutup papan ketik, dan DP QRIS bisa tercatat tunai.
        MethodPicker(method, !model.busy) { method = it }
        RupiahField("Uang muka", deposit, enabled = !model.busy) { deposit = it }
    }
}

@Composable
private fun InfoBlock(title: String, content: @Composable () -> Unit) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** Pesan siap diambil: membuka WhatsApp di HP ini dengan isi terisi, lalu bertanya apakah sudah terkirim. */
@Composable
private fun CustomerNews(model: StoreViewModel, t: Ticket, held: Long, ready: Boolean) {
    val context = LocalContext.current
    val store by model.receiptSettings.collectAsStateWithLifecycle(null)
    val all by model.repairs.ready.collectAsStateWithLifecycle(null)
    var opened by rememberSaveable(t.id) { mutableStateOf(false) }
    val told = all?.firstOrNull { it.ticket.id == t.id }?.told
    val number = whatsappNumber(t.phone)
    InfoBlock("Kabar pelanggan") {
        Text(told?.let { "Terakhir dikabari ${dateFormat.format(Instant.ofEpochMilli(it))}" } ?: "Pelanggan belum dikabari.",
            style = MaterialTheme.typography.bodyMedium)
        if (number == null) {
            Text("Nomor ini bukan nomor WhatsApp. Kabari lewat telepon.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { model.newsSent(t) {} }, enabled = !model.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Sudah dikabari") }
        }
        else if (opened) {
            Text("Pesan sudah terkirim di WhatsApp?", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button(onClick = { model.newsSent(t) { opened = false } }, enabled = !model.busy,
                    modifier = Modifier.weight(1f).heightIn(min = Space.tap)) { Text("Sudah") }
                OutlinedButton(onClick = { opened = false }, modifier = Modifier.weight(1f).heightIn(min = Space.tap)) { Text("Belum") }
            }
        } else OutlinedButton(onClick = {
            val message = newsMessage(t, store ?: return@OutlinedButton, held, System.currentTimeMillis())
            val link = Uri.parse("https://wa.me/$number").buildUpon().appendQueryParameter("text", message).build()
            opened = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link)) }.isSuccess
        }, enabled = ready && store != null && all != null, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
            Text(if (told == null) "Kirim lewat WhatsApp" else "Kirim WhatsApp lagi")
        }
    }
}

@Composable
private fun TicketDetail(model: StoreViewModel, t: Ticket, claim: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val loadedParts by remember(t.id) { model.repairs.parts(t.id) }.collectAsStateWithLifecycle(null)
    val parts = loadedParts.orEmpty()
    val loadedHeld by remember(t.id) { model.cash.held(t.id) }.collectAsStateWithLifecycle(null)
    val held = loadedHeld ?: 0L
    val refunded by remember(t.id) { model.cash.refunded(t.id) }.collectAsStateWithLifecycle(0L)
    val origin by remember(t.warrantyOf) { model.repairs.observeTicket(t.warrantyOf.orEmpty()) }.collectAsStateWithLifecycle(null)
    var money by rememberSaveable(t.id) { mutableStateOf<CashKind?>(null) }
    val products by model.products.collectAsStateWithLifecycle()
    var stepName by rememberSaveable(t.id) { mutableStateOf<String?>(null) }
    val step = stepName?.let { Step.valueOf(it) }
    val stage = Stage.valueOf(t.stage)
    val primary: Step? = when (stage) {
        Stage.RECEIVED -> Step.START
        Stage.WORKING -> Step.READY
        Stage.WAITING -> Step.APPROVE
        Stage.READY -> Step.COLLECT
        Stage.COLLECTED -> null
    }
    val secondary = when (stage) {
        Stage.RECEIVED -> listOf(Step.ASSIGN)
        Stage.WORKING -> listOf(Step.PART, Step.QUOTE, Step.ASSIGN)
        Stage.WAITING -> listOf(Step.CANCEL, Step.ASSIGN)
        Stage.READY -> if (t.cancelled) emptyList() else listOf(Step.REPRICE, Step.PART)
        Stage.COLLECTED -> emptyList()
    }
    val destructive = when {
        stage == Stage.COLLECTED -> emptyList()
        t.cancelled -> listOf(Step.ABANDON)
        stage == Stage.WAITING -> listOf(Step.ABANDON)
        else -> listOf(Step.CANCEL, Step.ABANDON)
    }
    val enabled = !model.busy && loadedParts != null && loadedHeld != null && parts.all { part -> products.any { it.id == part.productId } }
    fun choose(option: Step) {
        model.clearError()
        if (option == Step.START) model.repairAction(t, RepairAction.Start, "") {} else stepName = option.name
    }
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close, modifier = Modifier.size(Space.tap)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali ke daftar tiket")
                }
                Column(Modifier.weight(1f)) {
                    Text(t.displayNumber, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    Text(t.customer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (destructive.isNotEmpty()) Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.size(Space.tap)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Tindakan lain")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        destructive.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label, color = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; choose(option) })
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                StageChip(t)
                Text(ageText(t), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StageStepper(t)
            // Nomor resmi baru ada setelah tiket disimpan, jadi label ditulis dari sini, bukan dari formulir.
            if (t.stage == Stage.RECEIVED.name) InlineBanner("Tulis nomor ${t.displayNumber} di label barang.", tone = Tone.Info)
            InfoBlock("Pelanggan") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.customer, style = MaterialTheme.typography.titleMedium)
                        Text(t.phone, style = MaterialTheme.typography.bodyMedium)
                        Text(t.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + t.phone.filter { it.isDigit() || it == '+' }))) }
                    }, modifier = Modifier.heightIn(min = Space.tap)) {
                        Icon(Icons.Default.Call, null, Modifier.padding(end = Space.xs)); Text("Telepon")
                    }
                }
            }
            if (stage == Stage.READY) CustomerNews(model, t, held, ready = loadedHeld != null)
            InfoBlock("Barang dan keluhan") {
                Text(t.device, style = MaterialTheme.typography.titleMedium)
                Text(t.complaint, style = MaterialTheme.typography.bodyMedium)
                if (t.warrantyOf != null) Text("Klaim garansi dari servis ${origin?.displayNumber ?: t.warrantyOf}", style = MaterialTheme.typography.bodyMedium)
                Text("Teknisi: ${t.technician.ifBlank { "Belum ditentukan" }}", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            InfoBlock("Struk servis") {
                OutlinedButton(onClick = { model.showServiceReceipt(t, pickup = false) },
                    enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                    Text("Struk penerimaan")
                }
                if (t.pickedAt != null && t.price != null && t.cash != null) {
                    OutlinedButton(onClick = { model.showServiceReceipt(t, pickup = true) },
                        enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                        Text("Struk pengambilan")
                    }
                }
            }
            val done = stage == Stage.COLLECTED
            val moneyActions = buildList {
                if (!done && !t.cancelled && model.can(Perm.SERVICE_IN)) add(CashKind.DOWN_PAYMENT to "Terima DP")
                if (held > 0 && (t.cancelled || !done) && model.can(Perm.SERVICE_OUT)) add(CashKind.DOWN_PAYMENT_BACK to "Kembalikan DP")
                if (done && !t.cancelled && refunded < (t.price ?: 0) && model.can(Perm.RETURN)) add(CashKind.SERVICE_BACK to "Kembalikan uang")
            }
            if (done && !t.cancelled || held > 0 || refunded > 0 || moneyActions.isNotEmpty()) InfoBlock(if (done) "Garansi dan pengembalian" else "DP") {
                if (held > 0) AmountRow(if (done && !t.cancelled) "DP yang sudah dibayar" else "DP dipegang toko", moneyLabel(held))
                if (refunded > 0) AmountRow("Uang sudah dikembalikan", moneyLabel(refunded))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (done && !t.cancelled && model.can(Perm.SERVICE_IN)) OutlinedButton(onClick = claim, enabled = !model.busy,
                        modifier = Modifier.weight(1f).heightIn(min = Space.tap), contentPadding = PaddingValues(horizontal = Space.sm)) { Text("Klaim garansi") }
                    moneyActions.forEach { (kind, label) ->
                        OutlinedButton(onClick = { model.clearError(); money = kind }, enabled = !model.busy,
                            modifier = Modifier.weight(1f).heightIn(min = Space.tap), contentPadding = PaddingValues(horizontal = Space.sm)) { Text(label) }
                    }
                }
            }
            if (t.estimate != null || t.approved != null || t.price != null || t.cash != null) InfoBlock("Biaya") {
                t.estimate?.let { AmountRow("Estimasi", moneyLabel(it)) }
                t.approved?.let { AmountRow("Disetujui pelanggan", moneyLabel(it)) }
                t.price?.let { AmountRow("Harga final", moneyLabel(it), emphasis = true) }
                t.cash?.let { AmountRow("${t.paymentMethod ?: CASH_METHOD} diterima", moneyLabel(it)) }
                t.cash?.let { cash -> t.price?.let { AmountRow("Kembalian", moneyLabel(cash - maxOf(it - held, 0))) } }
                t.pickedAt?.let { Text("Diambil ${dateFormat.format(Instant.ofEpochMilli(it))}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            InfoBlock("Suku cadang") {
                if (loadedParts == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (parts.isEmpty()) Text("Belum ada suku cadang dicatat.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                parts.forEach { part ->
                    products.find { it.id == part.productId }?.let { item ->
                        Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                            AmountRow(item.name, "${quantityLabel(part.quantity)} ${item.unitOfSale.label}")
                            if (part.consumed != null) {
                                val used = part.consumed
                                Text("Terpakai ${quantityLabel(used)} · kembali layak jual ${quantityLabel(part.quantity - used)} ${item.unitOfSale.label}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else Text("Tersedia di stok ${quantityLabel(item.available)} ${item.unitOfSale.label}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (step == null && money == null) ErrorText(model.error)
        }
        if (primary != null) Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button(onClick = { choose(primary) }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) {
                    Text(primary.label, style = MaterialTheme.typography.titleMedium)
                }
                if (secondary.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    secondary.forEach { option ->
                        OutlinedButton(onClick = { choose(option) }, enabled = enabled,
                            modifier = Modifier.weight(1f).heightIn(min = Space.tap), contentPadding = PaddingValues(horizontal = Space.sm)) {
                            Text(option.short, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    step?.let { selected ->
        key(selected, t.id) { ChangeTicket(model, t, selected, parts, products, held) { stepName = null } }
    }
    money?.let { kind -> ServiceMoneyDialog(model, t, kind, held) { money = null } }
}

private fun encodeChoices(map: Map<String, String>) = map.entries.joinToString("|") { "${it.key}=${it.value}" }
private fun decodeChoices(text: String): Map<String, String> =
    text.split("|").filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=") }

@Composable
private fun ChangeTicket(model: StoreViewModel, t: Ticket, step: Step, parts: List<RepairPart>,
                         products: List<StockItem>, held: Long, close: () -> Unit) {
    val due = maxOf((t.price ?: 0) - held, 0)
    var method by rememberSaveable { mutableStateOf(CASH_METHOD) }
    var value by rememberSaveable { mutableStateOf(when (step) {
        Step.READY -> t.approved?.toString().orEmpty()
        Step.REPRICE -> t.price?.toString().orEmpty()
        Step.ASSIGN -> t.technician
        Step.APPROVE -> t.estimate?.toString().orEmpty()
        Step.COLLECT -> due.toString()
        else -> ""
    }) }
    var priceReason by rememberSaveable { mutableStateOf("") }
    val setsPrice = step == Step.READY || step == Step.REPRICE
    val disposes = step == Step.CANCEL || step == Step.ABANDON
    val deviates = step == Step.READY && t.approved != null && value.toLongOrNull() != t.approved
    val permission = if (step == Step.COLLECT) Perm.SERVICE_OUT else Perm.SERVICE_WORK
    val needsPin = !model.can(permission)
    val needsReason = step == Step.REPRICE || step == Step.ABANDON || deviates
    val expected = remember { t }
    var query by remember { mutableStateOf("") }
    var product by remember { mutableStateOf<StockItem?>(null) }
    var encoded by rememberSaveable { mutableStateOf("") }
    val choices = decodeChoices(encoded)
    fun setChoice(id: String, v: String) { encoded = encodeChoices(choices + (id to v)) }
    fun consumed(p: RepairPart, item: StockItem): String? = when (val c = choices[p.productId]) {
        "L" -> "0"
        "T" -> quantityLabel(p.quantity)
        null -> null
        else -> c.removePrefix("S:").takeIf { it.isNotBlank() }
    }
    val staff by model.staffNames.collectAsStateWithLifecycle()
    var pin by remember { mutableStateOf("") }
    val partsComplete = !disposes || parts.all { p ->
        val item = products.find { it.id == p.productId }
        item != null && consumed(p, item)?.let { c -> runCatching { quantity(c, item.unitOfSale, true) }.getOrNull()?.let { it <= p.quantity } } == true
    }
    val title = if (step == Step.CANCEL) "Batalkan servis" else step.label
    FormDialog(model, title, "Konfirmasi", close, {
        val action = when (step) {
            Step.START -> RepairAction.Start
            Step.ASSIGN -> RepairAction.Assign(value)
            Step.PART -> RepairAction.Reserve(requireNotNull(product).id, value)
            Step.QUOTE -> RepairAction.Quote(value)
            Step.APPROVE -> RepairAction.Approve(value)
            Step.READY -> RepairAction.Ready(value, priceReason)
            Step.REPRICE -> RepairAction.Reprice(value, priceReason)
            Step.CANCEL -> RepairAction.Cancel(parts.associate { p -> p.productId to requireNotNull(consumed(p, requireNotNull(products.find { it.id == p.productId }))) })
            Step.ABANDON -> RepairAction.Abandon(priceReason, parts.associate { p -> p.productId to requireNotNull(consumed(p, requireNotNull(products.find { it.id == p.productId }))) })
            Step.COLLECT -> RepairAction.Collect(value, method)
        }
        model.repairAction(expected, action, pin, close)
    }, enabled = (step != Step.PART || product != null) && (!needsPin || pin.length == 6) &&
        (!needsReason || priceReason.isNotBlank()) && partsComplete, kind = FormKind.Sheet) {
        when (step) {
            Step.START -> Text("Mulai pengerjaan ${t.device}?")
            Step.ASSIGN -> {
                Field("Nama teknisi (boleh kosong)", value) { value = it }
                val names = (listOfNotNull(model.operatorName) + staff).distinct().take(8)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    items(names) { name -> FilterChip(selected = value == name, onClick = { value = name }, label = { Text(name) }) }
                }
            }
            Step.PART -> {
                Field("Cari suku cadang", query) { query = it }
                LazyColumn(Modifier.heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    items(findProducts(products, query), key = { it.id }) { item ->
                        val on = product?.id == item.id
                        Surface(color = if (on) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                            shape = MaterialTheme.shapes.medium, onClick = {
                                product = item
                                value = parts.find { it.productId == item.id }?.quantity?.let(::quantityLabel).orEmpty()
                            }, border = androidx.compose.foundation.BorderStroke(1.dp,
                                if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)) {
                            Column(Modifier.fillMaxWidth().padding(Space.md)) {
                                Text(item.name, style = MaterialTheme.typography.titleSmall)
                                Text("Tersedia ${quantityLabel(item.available)} ${item.unitOfSale.label}", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                product?.let {
                    Field("Jumlah ${it.name} (${it.unitOfSale.label})", value, quantityKeyboard(it.unitOfSale)) { v -> value = v }
                    Text("Isi 0 untuk melepas suku cadang dari tiket.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Step.CANCEL, Step.ABANDON -> {
                Text(if (step == Step.CANCEL) "Pengecekan gratis. Tentukan nasib setiap suku cadang yang sudah dicatat."
                    else "Tiket ditutup tanpa pelanggan mengambil barang. Biaya Rp0 dan reservasi dilepas.", style = MaterialTheme.typography.bodyMedium)
                if (parts.isEmpty()) Text("Tidak ada suku cadang dicatat.", style = MaterialTheme.typography.bodySmall)
                for (p in parts) {
                    val item = products.find { it.id == p.productId } ?: continue
                    val c = choices[p.productId]
                    OutlinedPanel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Text("${item.name} · ${quantityLabel(p.quantity)} ${item.unitOfSale.label}", style = MaterialTheme.typography.titleSmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                                item { FilterChip(selected = c == "L", onClick = { setChoice(p.productId, "L") }, label = { Text("Kembali layak jual") }) }
                                item { FilterChip(selected = c?.startsWith("S:") == true, onClick = { setChoice(p.productId, "S:") }, label = { Text("Terpakai sebagian") }) }
                                item { FilterChip(selected = c == "T", onClick = { setChoice(p.productId, "T") }, label = { Text("Terpakai semua") }) }
                            }
                            if (c?.startsWith("S:") == true) Field("Jumlah terpakai (${item.unitOfSale.label})", c.removePrefix("S:"),
                                quantityKeyboard(item.unitOfSale)) { setChoice(p.productId, "S:$it") }
                            consumed(p, item)?.let { text ->
                                runCatching { quantity(text, item.unitOfSale, true) }.getOrNull()?.let { used ->
                                    if (used <= p.quantity) Text("Terpakai ${quantityLabel(used)} · kembali layak jual ${quantityLabel(p.quantity - used)} ${item.unitOfSale.label}",
                                        style = MaterialTheme.typography.bodySmall, color = Ajt.colors.info.color)
                                    else Text("Melebihi jumlah yang dicatat.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
            Step.COLLECT -> {
                val price = requireNotNull(t.price)
                if (held > 0) {
                    AmountRow("Harga servis", moneyLabel(price))
                    AmountRow("DP sudah dibayar", "−" + moneyLabel(held))
                }
                AmountRow("Harus dibayar", moneyLabel(due), emphasis = true)
                Text("Pastikan jumlah akhir suku cadang di bawah sudah benar. Untuk mengubahnya, batalkan dialog ini dan pakai Suku cadang.", style = MaterialTheme.typography.bodyMedium)
                if (parts.isEmpty()) Text("Tanpa suku cadang", style = MaterialTheme.typography.bodySmall)
                for (p in parts) products.find { it.id == p.productId }?.let {
                    Text("${it.name}: ${quantityLabel(p.consumed ?: p.quantity)} ${it.unitOfSale.label}", style = MaterialTheme.typography.bodyMedium)
                }
                if (held > price) InlineBanner("Kembalikan DP ${moneyLabel(held - price)} ke pelanggan.", tone = Tone.Info)
                if (due > 0 || held > price) MethodPicker(method, !model.busy) { method = it }
                if (due > 0 && method != CASH_METHOD) InlineBanner("Pastikan ${moneyLabel(due)} sudah masuk lewat $method sebelum menyimpan.", tone = Tone.Info)
                if (!t.cancelled && method == CASH_METHOD) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        items(listOf(due) + cashSuggestions(due)) { amount ->
                            FilterChip(selected = value == amount.toString(), onClick = { value = amount.toString() },
                                label = { Text(if (amount == due) "Uang pas" else moneyLabel(amount)) })
                        }
                    }
                    RupiahField("Uang tunai diterima", value, enabled = true) { value = it }
                    val paid = value.toLongOrNull()
                    if (paid != null) Text(if (paid >= due) "Kembalian ${moneyLabel(paid - due)}" else "Kurang ${moneyLabel(due - paid)}",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (paid >= due) Ajt.colors.success.color else MaterialTheme.colorScheme.error)
                } else if (t.cancelled) Text("Servis batal gratis. Tidak ada pembayaran.", style = MaterialTheme.typography.bodyMedium)
            }
            else -> RupiahField(when (step) {
                Step.QUOTE -> "Estimasi"
                Step.APPROVE -> "Nominal disetujui pelanggan"
                else -> "Harga final"
            }, value, enabled = true) { value = it }
        }
        if (needsReason) Field(if (step == Step.ABANDON) "Alasan penutupan" else "Alasan perubahan harga", priceReason) { priceReason = it }
        if (needsPin) {
            InlineBanner("${model.account?.name ?: "Akun ini"} tidak boleh ${Perm.label(permission)}. Minta atasan memasukkan PIN-nya.", tone = Tone.Info)
            PinField(pin, "PIN atasan") { pin = it.take(6) }
        }
    }
}
