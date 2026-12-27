package id.ajtelektronik.pos

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

private enum class ImportTab(val label: String) { NEW("Baru"), EXISTING("Sudah ada"), ERRORS("Error") }

private val importPickTypes = arrayOf("text/*", "application/vnd.ms-excel", "application/octet-stream")

/**
 * Alur impor barang dari CSV sebagai layar penuh: langkah awal, tinjauan (daftar baris + panel ringkasan dan aksi),
 * lalu layar hasil. Dipasang di atas seluruh aplikasi oleh StoreApp.
 */
@Composable
internal fun ImportFlow(model: StoreViewModel, close: () -> Unit) {
    val preview = model.importPreview
    val outcome = model.importOutcome
    var requestId by rememberSaveable { mutableStateOf(java.util.UUID.randomUUID().toString()) }
    var mode by rememberSaveable { mutableStateOf(ExistingMode.SKIP) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { requestId = java.util.UUID.randomUUID().toString(); model.loadImport(uri) }
    }
    val template = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> if (uri != null) model.writeTemplate(uri) }
    val leave = { model.clearImport(); model.clearError(); close() }
    DisposableEffect(Unit) {
        model.formOpened()
        onDispose { model.formClosed() }
    }
    BackHandler(enabled = !model.busy) { leave() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) {
            ImportTopBar(onBack = leave, enabled = !model.busy)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    outcome != null -> ImportDone(model, outcome, onStock = leave,
                        onAgain = { model.clearImport(); mode = ExistingMode.SKIP })
                    preview == null -> ImportStart(model, pick = { pick.launch(importPickTypes) }, template = { template.launch("templat-barang-ajt.csv") })
                    else -> ImportReview(model, preview, mode, { mode = it }, requestId,
                        replace = { pick.launch(importPickTypes) }, cancel = leave)
                }
            }
        }
    }
}

@Composable
private fun ImportTopBar(onBack: () -> Unit, enabled: Boolean) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.size(Space.tap)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
            }
            Text("Impor barang", style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = Space.xs))
        }
    }
}

// ───────────────────────────── Layar awal ─────────────────────────────

@Composable
private fun ImportStart(model: StoreViewModel, pick: () -> Unit, template: () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Pindahkan daftar barang dari Excel", style = MaterialTheme.typography.titleLarge)
                Text("Cocok untuk memasukkan banyak barang dan stok awal sekaligus. Maksimal 5.000 baris dan 2 MB per berkas.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StepCard(1, "Unduh templat", "Berisi judul kolom dan dua contoh baris yang bisa langsung ditimpa.") {
                OutlinedButton(onClick = template, enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) {
                    Icon(AjtIcons.Download, null, Modifier.padding(end = Space.sm).size(20.dp))
                    Text("Unduh templat CSV", maxLines = 1)
                }
            }
            StepCard(2, "Isi di Excel, simpan sebagai CSV", "") {
                Text("Kolom: nama, kategori, satuan (pcs, m, atau satuan yang sudah terdaftar), harga jual, modal, stok awal, stok minimum, barcode (boleh kosong).",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Di Excel pilih Simpan Sebagai, lalu CSV UTF-8.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StepCard(3, "Pilih berkas", "Anda melihat pratinjau dulu. Belum ada yang tersimpan sebelum Anda mengonfirmasi dengan PIN.") {
                Button(onClick = pick, enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) {
                    if (model.busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Text("Membaca berkas…", Modifier.padding(start = Space.sm), maxLines = 1)
                    } else {
                        Icon(AjtIcons.File, null, Modifier.padding(end = Space.sm).size(20.dp))
                        Text("Pilih berkas CSV", maxLines = 1)
                    }
                }
            }
            ErrorText(model.error)
        }
    }
}

@Composable
private fun StepCard(number: Int, title: String, body: String, content: @Composable () -> Unit) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Text(number.toString(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 3.dp))
                if (body.isNotEmpty()) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                content()
            }
        }
    }
}

// ───────────────────────────── Tinjauan ─────────────────────────────

@Composable
private fun ImportReview(
    model: StoreViewModel, preview: StoreViewModel.ImportPreview, mode: ExistingMode, setMode: (ExistingMode) -> Unit,
    requestId: String, replace: () -> Unit, cancel: () -> Unit,
) {
    val plan = preview.plan
    val errors = remember(preview) { (preview.parsed.errors + plan.errors).sortedBy { it.line } }
    var tab by rememberSaveable {
        mutableStateOf(when {
            plan.create.isNotEmpty() -> ImportTab.NEW
            plan.update.isNotEmpty() -> ImportTab.EXISTING
            else -> ImportTab.ERRORS
        })
    }
    var pin by remember { mutableStateOf("") }
    val importable = plan.create.size + plan.update.size
    val count = plan.create.size + if (mode == ExistingMode.UPDATE) plan.update.size else 0
    val reason = when {
        importable == 0 -> "Tidak ada baris yang bisa diimpor. Perbaiki berkas lalu pilih lagi."
        count == 0 -> "Semua barang sudah ada dan Anda memilih Lewati. Pilih Perbarui atau ganti berkas."
        !model.approvalReady(pin, Perm.PRODUCTS) -> "Akun ini tidak boleh mengubah barang. Minta atasan memasukkan PIN di kartu Persetujuan."
        else -> null
    }
    val action = ActionState(count, reason, errors.size) {
        model.runImport(mode, requestId, pin)
    }
    val counts = listOf(plan.create.size, plan.update.size, errors.size)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= Space.twoPane) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1.3f).fillMaxHeight()) {
                    Box(Modifier.padding(horizontal = Space.lg).padding(top = Space.lg, bottom = Space.sm)) { ImportTabs(tab, counts) { tab = it } }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(Space.lg, Space.xs, Space.lg, Space.lg),
                        verticalArrangement = Arrangement.spacedBy(Space.sm)) { importRows(tab, preview, errors, mode) }
                }
                Surface(Modifier.width360().fillMaxHeight(), color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                    Column(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                            Summary(model, preview, mode, setMode, tab, counts, replace) { tab = it }
                            if (importable > 0 && !model.can(Perm.PRODUCTS)) PinCard(pin, { pin = it }, model.busy)
                        }
                        ImportActionBar(model, action, cancel)
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                PhoneList(Modifier.weight(1f), model, preview, errors, mode, setMode, tab, counts, replace, { tab = it }) { if (!model.can(Perm.PRODUCTS)) PinCard(pin, { pin = it }, model.busy) }
                ImportActionBar(model, action, cancel)
            }
        }
    }
}

private fun Modifier.width360(): Modifier = this.widthIn(min = 360.dp, max = 400.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneList(
    modifier: Modifier, model: StoreViewModel, preview: StoreViewModel.ImportPreview, errors: List<ImportError>,
    mode: ExistingMode, setMode: (ExistingMode) -> Unit, tab: ImportTab, counts: List<Int>, replace: () -> Unit, select: (ImportTab) -> Unit,
    pin: @Composable () -> Unit,
) {
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Space.lg, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item("file") { FileCard(preview, replace, !model.busy) }
        item("stats") { Box(Modifier.padding(top = Space.xs)) { StatRow(counts, tab, select) } }
        if (preview.plan.update.isNotEmpty()) item("mode") { Box(Modifier.padding(top = Space.xs)) { ExistingChoice(preview.plan.update.size, mode, setMode) } }
        item("note") { StockNote() }
        item("pin") { pin() }
        stickyHeader("tabs") {
            Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = Space.sm)) { ImportTabs(tab, counts, select) }
        }
        importRows(tab, preview, errors, mode)
    }
}

@Composable
private fun Summary(
    model: StoreViewModel, preview: StoreViewModel.ImportPreview, mode: ExistingMode, setMode: (ExistingMode) -> Unit,
    tab: ImportTab, counts: List<Int>, replace: () -> Unit, select: (ImportTab) -> Unit,
) {
    FileCard(preview, replace, !model.busy)
    StatRow(counts, tab, select)
    if (preview.plan.update.isNotEmpty()) ExistingChoice(preview.plan.update.size, mode, setMode)
    StockNote()
}

@Composable
private fun FileCard(preview: StoreViewModel.ImportPreview, replace: () -> Unit, enabled: Boolean) {
    val large = LocalDensity.current.fontScale > 1.15f
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                IconTile(AjtIcons.File)
                Column(Modifier.weight(1f)) {
                    Text(preview.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${preview.parsed.dataRows} baris dibaca", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!large) OutlinedButton(onClick = replace, enabled = enabled, modifier = Modifier.heightIn(min = Space.tap),
                    contentPadding = PaddingValues(horizontal = Space.md)) { Text("Ganti berkas", maxLines = 1) }
            }
            if (large) OutlinedButton(onClick = replace, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                Text("Ganti berkas", maxLines = 1)
            }
        }
    }
}

@Composable
private fun StatRow(counts: List<Int>, selected: ImportTab, select: (ImportTab) -> Unit) {
    val large = LocalDensity.current.fontScale > 1.15f
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        ImportTab.entries.forEachIndexed { i, tab ->
            val n = counts[i]
            val tone = when {
                tab == ImportTab.ERRORS && n == 0 -> Tone.Neutral
                tab == ImportTab.NEW -> Tone.Success
                tab == ImportTab.EXISTING -> Tone.Info
                else -> Tone.Danger
            }
            val c = Ajt.colors.tone(tone)
            val on = tab == selected
            Surface(
                onClick = { select(tab) }, modifier = Modifier.weight(1f), color = c.container, contentColor = c.onContainer,
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(if (on) 2.dp else 1.dp, if (on) c.color else c.color.copy(alpha = 0.25f)),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    Text(formatCount(n), style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                        maxLines = 1, color = c.onContainer)
                    Text(tab.label, style = MaterialTheme.typography.labelMedium, maxLines = 2, color = c.onContainer)
                }
            }
        }
    }
}

private fun formatCount(n: Int) = java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("id-ID")).format(n)

@Composable
private fun ImportTabs(selected: ImportTab, counts: List<Int>, select: (ImportTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Space.xs).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            ImportTab.entries.forEachIndexed { i, tab ->
                val on = tab == selected
                Surface(
                    modifier = Modifier.weight(1f).heightIn(min = Space.tap).selectable(on, onClick = { select(tab) }, role = Role.Tab),
                    color = if (on) MaterialTheme.colorScheme.surface else Color.Transparent,
                    shape = MaterialTheme.shapes.small, tonalElevation = if (on) 2.dp else 0.dp,
                    border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                ) {
                    Box(Modifier.padding(horizontal = Space.xs), contentAlignment = Alignment.Center) {
                        Text("${tab.label} ${counts[i]}", style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExistingChoice(count: Int, mode: ExistingMode, set: (ExistingMode) -> Unit) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column {
                Text("Barang yang sudah ada", style = MaterialTheme.typography.titleSmall)
                Text("$count barang di berkas sudah terdaftar. Pilih tindakannya.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                ModeOption(mode == ExistingMode.SKIP, "Lewati", "Harga dan stok tidak berubah.") { set(ExistingMode.SKIP) }
                ModeOption(mode == ExistingMode.UPDATE, "Perbarui harga dan stok minimum", "Harga jual dan stok minimum mengikuti berkas. Jumlah stok tidak berubah.") { set(ExistingMode.UPDATE) }
            }
        }
    }
}

@Composable
private fun ModeOption(selected: Boolean, title: String, hint: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().selectable(selected, onClick = onClick, role = Role.RadioButton),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = Space.sm, vertical = Space.sm).heightIn(min = Space.tap), horizontalArrangement = Arrangement.spacedBy(Space.xs),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(Space.sm))
            Column(Modifier.weight(1f).padding(end = Space.xs)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StockNote() {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Top) {
        Icon(Icons.Default.Info, null, Modifier.size(18.dp).padding(top = 1.dp), tint = Ajt.colors.info.color)
        Text("Stok awal hanya berlaku untuk barang baru. Stok barang yang sudah ada diubah lewat Barang masuk atau Opname.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────────── Daftar baris ─────────────────────────────

private fun LazyListScope.importRows(tab: ImportTab, preview: StoreViewModel.ImportPreview, errors: List<ImportError>, mode: ExistingMode) {
    when (tab) {
        ImportTab.NEW -> {
            if (preview.plan.create.isEmpty()) item("kosong-baru") { EmptyState(AjtIcons.Stock, "Tidak ada barang baru", "Semua barang di berkas sudah terdaftar atau bermasalah.") }
            items(preview.plan.create, key = { "n" + it.line }) { NewRowCard(it) }
        }
        ImportTab.EXISTING -> {
            if (preview.plan.update.isEmpty()) item("kosong-ada") { EmptyState(AjtIcons.Stock, "Tidak ada barang yang sudah terdaftar", "Semua barang di berkas akan dibuat sebagai barang baru.") }
            items(preview.plan.update, key = { "e" + it.first.line }) { (row, old) -> ExistingRowCard(row, old, mode) }
        }
        ImportTab.ERRORS -> {
            if (errors.isEmpty()) item("kosong-error") { EmptyState(Icons.Default.Check, "Tidak ada error", "Semua baris terbaca dengan benar.") }
            else item("info-error") {
                Text("Baris ini dilewati saat impor. Perbaiki di Excel lalu pilih berkas lagi bila perlu.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Space.xs))
            }
            itemsIndexed(errors, key = { i, e -> "x${e.line}-$i" }) { _, e -> ErrorRowCard(e) }
        }
    }
}

@Composable
private fun RowCard(modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.surface,
                    border: Color = MaterialTheme.colorScheme.outlineVariant, content: @Composable () -> Unit) {
    Surface(modifier.fillMaxWidth(), color = container, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, border), content = content)
}

@Composable
private fun MiniChip(text: String, tone: Tone = Tone.Neutral) {
    val c = Ajt.colors.tone(tone)
    Surface(color = c.container, contentColor = c.onContainer, shape = MaterialTheme.shapes.extraSmall) {
        Text(text, Modifier.padding(horizontal = Space.sm, vertical = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Nama dan chip di kiri, angka rata kanan; pada font besar angka turun ke bawah nama agar nama tidak terjepit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProductLine(name: String, chips: @Composable () -> Unit, right: @Composable () -> Unit) {
    val large = LocalDensity.current.fontScale > 1.15f
    val left: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) { chips() }
        }
    }
    if (large) Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        left(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) { right() }
    } else Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.Top) {
        left(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) { right() }
    }
}

@Composable
private fun NewRowCard(row: ImportRow) {
    RowCard {
        ProductLine(row.name, chips = { MiniChip(row.category); MiniChip(row.unit.label) }) {
            Text(moneyLabel(row.price), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, textAlign = TextAlign.End)
            Text("Stok awal ${quantityLabel(row.stock)} ${row.unit.label}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun ExistingRowCard(row: ImportRow, old: Product, mode: ExistingMode) {
    val priceChanged = old.price != row.price
    val minimumChanged = old.minimum != row.minimum
    val changed = priceChanged || minimumChanged
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val update = mode == ExistingMode.UPDATE
    RowCard(Modifier.alpha(if (update || !changed) 1f else 0.78f)) {
        ProductLine(old.name, chips = {
            MiniChip(old.category); MiniChip(row.unit.label)
            when {
                !update -> MiniChip("Dilewati")
                changed -> MiniChip("Diperbarui", Tone.Info)
                else -> MiniChip("Tidak berubah")
            }
        }) {
            if (priceChanged) Text(buildAnnotatedString {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = dim, fontWeight = FontWeight.Normal)) { append(moneyLabel(old.price)) }
                append("  →  ")
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = if (update) Ajt.colors.info.color else Color.Unspecified)) { append(moneyLabel(row.price)) }
            }, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End)
            else Text(moneyLabel(old.price), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(if (minimumChanged) "Minimum ${quantityLabel(old.minimum)} → ${quantityLabel(row.minimum)} ${row.unit.label}"
                else if (priceChanged) "Minimum tetap ${quantityLabel(old.minimum)} ${row.unit.label}" else "Harga dan minimum sama",
                style = MaterialTheme.typography.bodySmall, color = dim, textAlign = TextAlign.End)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ErrorRowCard(error: ImportError) {
    val scheme = MaterialTheme.colorScheme
    val soft = if (LocalDarkTheme.current) 0.3f else 0.55f
    RowCard(container = scheme.errorContainer.copy(alpha = soft), border = scheme.error.copy(alpha = 0.3f)) {
        Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.Top) {
            Surface(color = scheme.error, contentColor = scheme.onError, shape = MaterialTheme.shapes.extraSmall) {
                Text("Baris ${error.line}", Modifier.padding(horizontal = Space.sm, vertical = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(error.short, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = scheme.onErrorContainer)
                if (error.value != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    if (error.column != null) Text(error.column, style = MaterialTheme.typography.labelMedium, color = scheme.onErrorContainer.copy(alpha = 0.8f))
                    Surface(color = scheme.surface.copy(alpha = 0.7f), contentColor = scheme.onSurface, shape = MaterialTheme.shapes.extraSmall) {
                        Text(error.value.ifEmpty { "(kosong)" }, Modifier.padding(horizontal = Space.sm, vertical = 2.dp), fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// ───────────────────────────── Bilah aksi ─────────────────────────────

private class ActionState(val count: Int, val reason: String?, val errorRows: Int, val submit: () -> Unit)

@Composable
private fun PinCard(pin: String, setPin: (String) -> Unit, busy: Boolean) {
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Column {
                Text("Persetujuan", style = MaterialTheme.typography.titleSmall)
                Text("PIN atasan yang boleh mengubah barang diperlukan untuk menyimpan impor.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PinField(pin, "PIN atasan", enabled = !busy, modifier = Modifier.fillMaxWidth()) { setPin(it.take(6)) }
        }
    }
}

@Composable
private fun ImportActionBar(model: StoreViewModel, a: ActionState, cancel: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            ErrorText(model.error)
            if (model.busy) {
                val total = (model.importPreview?.plan?.create?.size ?: 0)
                if (total > 0) LinearProgressIndicator(progress = { (model.importProgress.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (total > 0) "Menyimpan ${model.importProgress} dari $total barang baru…" else "Menyimpan perubahan…",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                if (a.reason != null) Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Warning, null, Modifier.size(18.dp).padding(top = 1.dp), tint = Ajt.colors.warning.color)
                    Text(a.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (a.errorRows > 0) Text("${a.errorRows} baris error akan dilewati.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = cancel, enabled = !model.busy, modifier = Modifier.heightIn(min = Space.primaryTap)) { Text("Batal", maxLines = 1) }
                Button(onClick = a.submit, enabled = !model.busy && a.reason == null, modifier = Modifier.weight(1f).heightIn(min = Space.primaryTap)) {
                    if (model.busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Text("Menyimpan…", Modifier.padding(start = Space.sm), maxLines = 1)
                    } else Text("Impor ${formatCount(a.count)} barang", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ───────────────────────────── Hasil ─────────────────────────────

@Composable
private fun ImportDone(model: StoreViewModel, outcome: StoreViewModel.ImportOutcome, onStock: () -> Unit, onAgain: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(Space.lg), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Box(Modifier.padding(top = Space.lg)) { PaymentSuccessMark() }
                Text(if (outcome.alreadyDone) "Impor sudah pernah dijalankan" else "Impor selesai", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Text(outcome.fileName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (outcome.alreadyDone) InlineBanner("Berkas ini sudah diimpor sebelumnya, jadi tidak ada yang berubah.", tone = Tone.Info)
                OutlinedPanel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                        AmountRow("Barang baru ditambahkan", formatCount(outcome.created), emphasis = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        AmountRow("Harga dan minimum diperbarui", formatCount(outcome.updated))
                        AmountRow("Sudah ada, dilewati", formatCount(outcome.skipped))
                        AmountRow("Baris error dilewati", formatCount(outcome.errorRows))
                    }
                }
            }
        }
        Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp, shadowElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Button(onClick = onStock, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text("Lihat stok") }
                TextButton(onClick = onAgain, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Impor berkas lain") }
            }
        }
    }
}
