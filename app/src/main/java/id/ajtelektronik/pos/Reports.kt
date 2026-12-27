package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class ReportTab(val label: String) { SUMMARY("Ringkasan"), SALES("Nota"), CASH("Kas"), LOG("Log") }

private val dayHeading = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale.forLanguageTag("id-ID"))

private fun startOf(day: LocalDate) = day.atStartOfDay(storeZone).toInstant().toEpochMilli()

@Composable
internal fun ReportsScreen(model: StoreViewModel, openRepairs: () -> Unit, openStock: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(ReportTab.SUMMARY) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            ReportTab.entries.filter { it != ReportTab.CASH || model.can(Perm.CASH) }.forEach { option ->
                FilterChip(selected = tab == option, onClick = { tab = option }, label = { Text(option.label) })
            }
        }
        when (tab) {
            ReportTab.SUMMARY -> Summary(model, openRepairs, openStock)
            ReportTab.SALES -> SalesList(model)
            ReportTab.CASH -> CashScreen(model)
            ReportTab.LOG -> ActivityLog(model)
        }
    }
}

@Composable
private fun TwoUp(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 560.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Column(Modifier.weight(1f)) { first() }
                Column(Modifier.weight(1f)) { second() }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { first(); second() }
    }
}

private fun ageLabel(createdAt: Long): String {
    val days = ((System.currentTimeMillis() - createdAt) / 86_400_000L).toInt()
    return if (days <= 0) "hari ini" else "$days hari"
}

@Composable
private fun Summary(model: StoreViewModel, openRepairs: () -> Unit, openStock: () -> Unit) {
    val day by produceState(LocalDate.now(storeZone)) {
        while (true) { delay(30_000); value = LocalDate.now(storeZone) }
    }
    val from = startOf(day)
    val to = startOf(day.plusDays(1))
    val before = startOf(day.minusDays(1))
    val today by remember(from) { model.dayTotals(from, to) }.collectAsStateWithLifecycle(null)
    val yesterday by remember(from) { model.dayTotals(before, from) }.collectAsStateWithLifecycle(null)
    val service by remember(from) { model.serviceIncome(from, to) }.collectAsStateWithLifecycle(null)
    val lines by remember(from) { model.dayLines(from, to) }.collectAsStateWithLifecycle(emptyList())
    val products by model.products.collectAsStateWithLifecycle()
    val counts by model.repairs.stageCounts.collectAsStateWithLifecycle(emptyList())
    val waiting by model.repairs.oldest(Stage.WAITING, 3).collectAsStateWithLifecycle(emptyList())
    var unlocking by rememberSaveable { mutableStateOf(false) }
    val t = today
    val y = yesterday
    if (t == null || y == null || service == null) {
        Column(Modifier.padding(Space.lg)) { LoadingList(4) }
        return
    }
    val low = products.filter { it.isLow }
    val ready = counts.firstOrNull { it.stage == Stage.READY.name }?.n ?: 0
    val waitingCount = counts.firstOrNull { it.stage == Stage.WAITING.name }?.n ?: 0
    val delta = deltaPercent(t.total, y.total)
    LazyColumn(contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        item { SectionHeader(dayHeading.format(day), trailing = "WIB") }
        item {
            TwoUp({
                SummaryCard("Penjualan hari ini", moneyLabel(t.total), icon = Icons.Default.DateRange,
                    delta = when {
                        delta == null -> Tone.Neutral to "Kemarin ${moneyLabel(y.total)}"
                        delta > 0 -> Tone.Success to "+$delta% dibanding kemarin"
                        delta < 0 -> Tone.Danger to "$delta% dibanding kemarin"
                        else -> Tone.Neutral to "Sama dengan kemarin"
                    },
                    note = if (t.n == 0) "Belum ada nota" else "${t.n} nota · rata-rata ${moneyLabel(t.total / t.n)}" +
                        (if (t.discount > 0) " · potongan ${moneyLabel(t.discount)}" else "") +
                        (if (t.returned > 0) " · sudah dikurangi retur ${moneyLabel(t.returned)}" else ""))
            }, {
                SummaryCard("Pemasukan servis hari ini", moneyLabel(service ?: 0), icon = stageIcon(Stage.COLLECTED),
                    note = "Dihitung terpisah dari penjualan toko. Total keduanya ${moneyLabel((service ?: 0) + t.total)}.")
            })
        }
        item {
            TwoUp({
                if (model.ownerMode) {
                    val profit = runCatching { grossProfit(t.total, lines) + t.returnedCost }.getOrNull()
                    SummaryCard("Laba kotor penjualan", profit?.let(::moneyLabel) ?: "—", icon = Icons.Default.Lock,
                        note = "Total nota dikurangi modal rata-rata barang terjual.")
                } else {
                    SummaryCard("Laba kotor penjualan", "Terkunci", icon = Icons.Default.Lock,
                        note = "Modal dan laba hanya tampil untuk pemilik.", onClick = { model.clearError(); unlocking = true })
                }
            }, {
                SummaryCard("Stok menipis", if (low.isEmpty()) "Aman" else "${low.size} barang", icon = AjtIcons.Stock,
                    note = if (low.isEmpty()) "Tidak ada barang di bawah minimum."
                    else low.take(3).joinToString(" · ") { it.name } + if (low.size > 3) " · dan ${low.size - 3} lagi" else "",
                    onClick = openStock)
            })
        }
        item {
            SummaryCard("Servis perlu tindakan", "${waitingCount + ready} tiket", icon = stageIcon(Stage.WAITING),
                note = "$waitingCount menunggu persetujuan · $ready siap diambil", onClick = openRepairs)
        }
        if (waiting.isNotEmpty()) {
            item { SectionHeader("Menunggu persetujuan terlama") }
            items(waiting, key = { it.id }) { ticket ->
                OutlinedPanel(Modifier.fillMaxWidth(), onClick = openRepairs) {
                    Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${ticket.customer} · ${ticket.device}", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                            Text(ticket.displayNumber, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusChip(Tone.Warning, ageLabel(ticket.stageChangedAt ?: ticket.createdAt), stageIcon(Stage.WAITING))
                    }
                }
            }
        }
    }
    if (unlocking && !model.ownerMode) OwnerGate(model) { unlocking = false }
    if (unlocking && model.ownerMode) LaunchedEffect(Unit) { unlocking = false }
}

@Composable
private fun SalesList(model: StoreViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        SearchRow(query, { query = it }, "Cari nomor nota (PJ- atau S-)", Modifier.padding(horizontal = Space.lg))
        SalesResults(model, query.trim())
    }
}

@Composable
private fun SalesResults(model: StoreViewModel, query: String) {
    var limit by rememberSaveable(query) { mutableStateOf(60) }
    val page by remember(query, limit) {
        if (query.isEmpty()) model.salesPage(limit + 1) else model.salesByNumber(query, limit + 1)
    }.collectAsStateWithLifecycle(null)
    val loaded = page
    if (loaded == null) { Column(Modifier.padding(Space.lg)) { LoadingList(5) }; return }
    if (loaded.isEmpty() && query.isNotEmpty()) {
        EmptyState(Icons.Default.Search, "Nota tidak ditemukan", "Periksa lagi nomor di struk, misalnya PJ-2612-0042 atau S-K7-0012.")
        return
    }
    if (loaded.isEmpty()) {
        EmptyState(Icons.Default.DateRange, "Belum ada penjualan", "Nota akan muncul di sini setelah kasir menyelesaikan pembayaran.")
        return
    }
    val shown = loaded.take(limit)
    val returned by remember { model.cash.returnedSales() }.collectAsStateWithLifecycle(emptyList())
    val grouped = remember(shown) {
        shown.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(storeZone).toLocalDate() }
    }
    // Hari paling lama yang tampil mungkin terpotong; nomor nota memakai jumlah nota hari itu yang lebih tua.
    val oldest = shown.last()
    val offset by produceState(0, oldest.id) {
        value = model.saleSequence(oldest) - 1
    }
    val oldestDay = Instant.ofEpochMilli(oldest.createdAt).atZone(storeZone).toLocalDate()
    val numbers = remember(shown, offset) {
        grouped.flatMap { (date, list) ->
            list.asReversed().mapIndexed { i, s -> s.id to i + 1 + (if (date == oldestDay) offset else 0) }
        }.toMap()
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = Space.lg, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        grouped.forEach { (date, list) ->
            item(key = "h-$date") {
                val valid = list.filter { it.voidedAt == null }
                SectionHeader(dayHeading.format(date), trailing = if (query.isNotEmpty()) "${list.size} nota ditemukan" else if (date == oldestDay && loaded.size > limit) "${valid.size}+ nota"
                    else "${valid.size} nota · ${moneyLabel(valid.sumOf { it.total })}")
            }
            items(list, key = { it.id }) { sale ->
                OutlinedPanel(Modifier.fillMaxWidth(), onClick = { model.showReceipt(sale) }) {
                    Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        AmountRow("Nota ${sale.number ?: sale.tempNumber ?: "#%03d".format(numbers[sale.id] ?: 0)}", moneyLabel(sale.total), struck = sale.voidedAt != null)
                        if (sale.voidedAt != null) StatusChip(Tone.Danger, "Batal", Icons.Default.Close)
                        if (sale.id in returned) StatusChip(Tone.Warning, "Ada retur")
                        if (sale.number != null && sale.tempPrinted == 1L && sale.tempNumber != null) Text("Struk sementara ${sale.tempNumber}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("${dateFormat.format(Instant.ofEpochMilli(sale.createdAt))} · ${sale.operatorName} · ${sale.paymentMethod}" +
                            (if (sale.discount > 0) " · potongan ${moneyLabel(sale.discount)}" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (loaded.size > limit) item { TextButton(onClick = { limit += 60 }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Tampilkan nota sebelumnya") } }
        item { ErrorText(model.error) }
    }
}

@Composable
private fun ActivityLog(model: StoreViewModel) {
    var limit by rememberSaveable { mutableStateOf(100) }
    val page by remember(limit) { model.auditPage(limit + 1) }.collectAsStateWithLifecycle(emptyList())
    val events = page
    var unlocking by rememberSaveable { mutableStateOf(false) }
    if (!model.ownerMode) {
        EmptyState(Icons.Default.Lock, "Log aktivitas dikunci", "Riwayat perubahan stok, harga, dan servis hanya terbuka untuk pemilik.",
            actionLabel = "Buka dengan PIN", onAction = { model.clearError(); unlocking = true })
        if (unlocking) OwnerGate(model) { unlocking = false }
        return
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = Space.lg, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (events.isEmpty()) item { Text("Belum ada aktivitas.") }
        items(events.take(limit), key = { it.id }) { event ->
            OutlinedPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(event.description, style = MaterialTheme.typography.titleSmall)
                    Text("${event.operatorName} · ${dateFormat.format(Instant.ofEpochMilli(event.createdAt))}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (events.size > limit) item { TextButton(onClick = { limit += 100 }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Tampilkan aktivitas sebelumnya") } }
    }
}
