package id.ajtelektronik.pos

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.UUID

@Composable
private fun PrinterHelp(problem: PrinterProblem?, refresh: () -> Unit = {}) {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val enable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    when (problem) {
        PrinterProblem.PERMISSION -> {
            TextButton(onClick = { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Izinkan perangkat di sekitar") }
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }) { Text("Buka setelan izin") }
        }
        PrinterProblem.BLUETOOTH_OFF -> TextButton(onClick = {
            runCatching { enable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }) { Text("Nyalakan Bluetooth") }
        else -> Unit
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PrinterSettingsScreen(model: StoreViewModel, close: () -> Unit) {
    val saved by model.receiptSettings.collectAsStateWithLifecycle()
    var printerAddress by rememberSaveable(saved) { mutableStateOf(saved.printerAddress) }
    var printerName by rememberSaveable(saved) { mutableStateOf(saved.printerName) }
    var columns by rememberSaveable(saved) { mutableStateOf(saved.paperColumns) }
    var auto by rememberSaveable(saved) { mutableStateOf(saved.autoPrint) }
    var cutter by rememberSaveable(saved) { mutableStateOf(saved.cutPaper) }
    var name by rememberSaveable(saved) { mutableStateOf(saved.storeName) }
    var address by rememberSaveable(saved) { mutableStateOf(saved.address) }
    var phone by rememberSaveable(saved) { mutableStateOf(saved.phone) }
    var footer by rememberSaveable(saved) { mutableStateOf(saved.footer) }
    var hours by rememberSaveable(saved) { mutableStateOf(saved.openHours) }
    var warranty by rememberSaveable(saved) { mutableStateOf(saved.serviceWarranty) }
    var style by rememberSaveable(saved) { mutableStateOf(saved.receiptStyle) }
    var website by rememberSaveable(saved) { mutableStateOf(saved.website) }
    var logo by rememberSaveable(model.receiptLogo) { mutableStateOf(model.receiptLogo) }
    val draft = ReceiptSettings(printerAddress = printerAddress, printerName = printerName, paperColumns = columns,
        autoPrint = auto, cutPaper = cutter, storeName = name, address = address, phone = phone, footer = footer,
        openHours = hours, serviceWarranty = warranty, receiptStyle = style, website = website)
    var availability by remember { mutableStateOf(model.printerAvailability()) }
    val refresh = { availability = model.printerAvailability() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val testKey = rememberSaveable { "receipt:test:${UUID.randomUUID()}" }
    val testState = model.printStates[testKey]
    val chosen = availability.devices.firstOrNull { it.address == printerAddress }
    val setupProblem = availability.problem ?: if (printerAddress != null && chosen == null) PrinterProblem.NOT_PAIRED else null
    FullScreenFrame("Printer struk", close, enabled = !model.busy, bottomBar = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(onClick = { model.updateReceiptLogo(logo); model.saveReceiptSettings(draft, close) },
                enabled = !model.busy && (draft != saved || logo != model.receiptLogo),
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = Space.tap)) { Text("Simpan setelan") }
        }
    }) {
        CenteredContent(640.dp) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                SectionHeader("Koneksi Bluetooth")
                Text(setupProblem?.message ?: when {
                    availability.devices.isEmpty() -> "Belum ada perangkat terpasang."
                    chosen == null -> "Pilih printer dari perangkat terpasang."
                    else -> "Printer terpasang. Koneksi diperiksa saat mencetak."
                }, style = MaterialTheme.typography.bodyMedium)
                PrinterHelp(setupProblem, refresh)
                Box {
                    var showDevices by remember { mutableStateOf(false) }
                    OutlinedButton(onClick = { refresh(); showDevices = true }, enabled = availability.devices.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text(printerName ?: "Pilih printer") }
                    DropdownMenu(expanded = showDevices, onDismissRequest = { showDevices = false }) {
                        availability.devices.forEach { device ->
                            DropdownMenuItem(text = { Column { Text(device.name); Text(device.address, style = MaterialTheme.typography.bodySmall) } },
                                onClick = { printerAddress = device.address; printerName = device.name; showDevices = false })
                        }
                    }
                }
                TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
                    Text("Buka pengaturan Bluetooth HP")
                }
                SectionHeader("Lebar kertas")
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    PaperWidth.entries.forEach { width ->
                        FilterChip(selected = columns == width.columns, onClick = { columns = width.columns }, label = { Text(width.label) })
                    }
                }
                val shared = model.serverSync?.sharedProfile == true
                SectionHeader("Gaya struk")
                if (shared) Text("${ReceiptStyle.of(style).label} (dipilih di web admin, Pengaturan › Toko)", style = MaterialTheme.typography.bodyLarge)
                else FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    ReceiptStyle.entries.forEach { s ->
                        FilterChip(selected = ReceiptStyle.of(style) == s, onClick = { style = s.code }, label = { Text(s.label, maxLines = 1) })
                    }
                }
                Text(when (ReceiptStyle.of(style)) {
                    ReceiptStyle.LINES -> "Garis: logo, judul bagian BELANJA/SERVIS, dan subtotal. Paling lengkap."
                    ReceiptStyle.COMPACT -> "Ringkas: hemat kertas. Logo kecil, tanpa judul bagian dan subtotal, jumlah x harga huruf kecil."
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ReceiptSwitch("Cetak struk otomatis setelah bayar", auto) { auto = it }
                ReceiptSwitch("Printer memiliki pemotong otomatis", cutter) { cutter = it }
                ReceiptSwitch("Cetak logo AJT di kepala struk", logo) { logo = it }
                Text("Matikan bila printer mencetak tanda aneh di atas struk. Periksa dengan Cetak tes.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PrintStatus(testState)
                if (testState?.problem != setupProblem) PrinterHelp(testState?.problem, refresh)
                var testKind by remember { mutableStateOf(TestKind.BOTH) }
                var testLength by remember { mutableStateOf(TestLength.MEDIUM) }
                Text("Contoh struk untuk Cetak tes", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    TestKind.entries.forEach { kind ->
                        FilterChip(selected = testKind == kind, onClick = { testKind = kind }, label = { Text(kind.label, maxLines = 1) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    TestLength.entries.forEach { length ->
                        FilterChip(selected = testLength == length, onClick = { testLength = length }, label = { Text(length.label, maxLines = 1) })
                    }
                }
                Text(when (testLength) {
                    TestLength.SHORT -> "Pendek: 1 barang, tanpa diskon."
                    TestLength.MEDIUM -> "Sedang: 3 barang dengan diskon."
                    TestLength.LONG -> "Panjang: 8 barang, diskon, dan keluhan servis panjang."
                } + " Data contoh, tidak tercatat sebagai transaksi.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = {
                    model.printReceipt(PrintRequest(ReceiptContent.Test(testKind, testLength), "", testKey), draft, logo)
                }, enabled = chosen != null && testState?.inProgress != true,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                    Text(if (testState?.problem != null) "Coba lagi" else "Cetak tes")
                }
                SectionHeader("Identitas toko")
                if (shared) InlineBanner("Identitas toko, gaya dan penutup struk, serta garansi diatur di web admin (Pengaturan › Toko) dan sama di semua HP. " +
                    "Ukuran kertas, printer, dan logo tetap diatur per HP.", tone = Tone.Info)
                if (!shared) {
                Field("Nama toko", name) { name = it.take(120) }
                Text("Nama toko dicetak di kepala struk bila logo AJT dimatikan. Dengan logo, struk langsung memuat alamat dan nomor WA.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field("Alamat", address) { address = it.take(200) }
                Field("Nomor WA", phone) { phone = it.take(60) }
                Field("Website", website) { website = it.take(80) }
                Text("Dicetak di struk ringkas setelah nomor WA. Kosongkan bila tidak ada.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field("Jam buka", hours) { hours = it.take(60) }
                Text("Contoh: 08.00-17.00. Dicetak di kepala struk setelah nomor WA. Kosongkan bila tidak perlu.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field("Penutup struk", footer) { footer = it.take(200) }
                Text("Ucapan terima kasih di bagian bawah struk. Bisa lebih dari satu baris.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Field("Masa garansi servis", warranty) { warranty = it.take(40) }
                Text("Contoh: 30 hari. Dicetak \"Garansi servis ...\" hanya di struk pengambilan servis. Kosongkan bila tidak ada garansi.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    AmountRow("Nama toko", name.ifBlank { "—" })
                    AmountRow("Alamat", address.ifBlank { "—" })
                    AmountRow("Nomor WA", phone.ifBlank { "—" })
                    AmountRow("Website", website.ifBlank { "—" })
                    AmountRow("Jam buka", hours.ifBlank { "—" })
                    AmountRow("Garansi servis", warranty.ifBlank { "—" })
                }
                ErrorText(model.error)
            }
        }
    }
}

@Composable
private fun ReceiptSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = change)
    }
}

@Composable
private fun PrintStatus(state: PrintState?) {
    val message = state?.message ?: return
    val modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    if (state.problem != null) InlineBanner(message, modifier)
    else Text(message, modifier, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun ReceiptPrintSection(model: StoreViewModel, original: PrintRequest, copyOnly: Boolean = false) {
    val settings by model.receiptSettings.collectAsStateWithLifecycle()
    var copyKey by rememberSaveable(original.originalKey) { mutableStateOf<String?>(null) }
    val originalState = model.printStates[original.key]
    val isCopy = copyOnly || originalState?.phase == PrintPhase.SENT || originalState?.problem == PrinterProblem.UNKNOWN
    val shownCopy = copyKey
    val stateKey = shownCopy ?: original.key.takeUnless { copyOnly }
    val state = stateKey?.let(model.printStates::get)
    LaunchedEffect(original.key, copyKey) {
        if (!copyOnly) model.previousPrint(original.key)
        copyKey?.let { model.previousPrint(it) }
    }
    val previewCopy = copyOnly || copyKey != null
    val document = remember(settings, original, previewCopy) {
        ReceiptRenderer.render(settings.header, settings.width, original.content, previewCopy)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        PrintStatus(state)
        PrinterHelp(state?.problem)
        OutlinedButton(
            onClick = {
                if (copyKey != shownCopy || stateKey?.let(model.printStates::get) != state) return@OutlinedButton
                val request = when {
                    shownCopy != null && state?.problem != null && state.problem != PrinterProblem.UNKNOWN ->
                        original.copy(copy = true, key = shownCopy)
                    isCopy -> original.asCopy().also { copyKey = it.key }
                    else -> original
                }
                model.printReceipt(request)
            },
            enabled = state?.inProgress != true,
            modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap),
        ) {
            Text(when {
                state?.problem == PrinterProblem.UNKNOWN -> "Cetak salinan setelah memeriksa"
                state?.problem != null -> "Coba lagi"
                isCopy -> "Cetak ulang struk"
                else -> "Cetak struk"
            })
        }
        OutlinedPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Pratinjau struk", style = MaterialTheme.typography.titleSmall)
                Text(document.preview(), Modifier.horizontalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall, softWrap = false)
            }
        }
    }
}

@Composable
internal fun ServiceReceiptScreen(model: StoreViewModel, request: PrintRequest, close: () -> Unit, success: Boolean = false) {
    val content = request.content as ReceiptContent.Service
    val title = when {
        success -> "Pengambilan tercatat"
        content.pickup -> "Struk pengambilan"
        else -> "Struk penerimaan"
    }
    FullScreenFrame(title, close, bottomBar = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(onClick = close, modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(min = Space.tap)) { Text("Selesai") }
        }
    }) {
        CenteredContent(640.dp) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (success) {
                    val price = requireNotNull(content.ticket.price)
                    AmountRow("Kembalian", moneyLabel(requireNotNull(content.ticket.cash) - maxOf(price - content.deposit, 0)), emphasis = true)
                    if (content.deposit > price) AmountRow("DP dikembalikan", moneyLabel(content.deposit - price), emphasis = true)
                }
                val context = LocalContext.current
                val settings by model.receiptSettings.collectAsStateWithLifecycle()
                val number = whatsappNumber(content.ticket.phone)
                Button(onClick = { if (number != null && openWhatsapp(context, number, serviceNoteMessage(content, settings))) model.noteOpened(content) },
                    enabled = number != null && !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                    Text(if (number != null) "Kirim nota lewat WhatsApp" else "Nomor pelanggan bukan WhatsApp")
                }
                ReceiptPrintSection(model, request)
            }
        }
    }
}
