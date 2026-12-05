package id.ajtelektronik.pos

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

private const val SHOWN_ERRORS = 30
private const val SHOWN_NAMES = 8

/** Impor barang dan stok awal dari CSV: pilih berkas, tinjau pratinjau, lalu konfirmasi dengan PIN pemilik. */
@Composable
internal fun ImportDialog(model: StoreViewModel, close: () -> Unit) {
    val preview = model.importPreview
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) model.loadImport(uri) }
    val template = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> if (uri != null) model.writeTemplate(uri) }
    val requestId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var mode by rememberSaveable { mutableStateOf(ExistingMode.SKIP) }
    var pin by remember { mutableStateOf("") }
    val plan = preview?.plan
    val valid = plan?.let { it.create.size + it.update.size } ?: 0
    val errors = preview?.let { it.parsed.errors + it.plan.errors }?.sortedBy { it.line }.orEmpty()
    val dismiss = { model.clearImport(); close() }
    FormDialog(model, "Impor barang dari CSV", if (preview == null) "Pilih berkas CSV" else "Impor $valid barang", dismiss, {
        if (preview == null) pick.launch(arrayOf("text/*", "application/vnd.ms-excel", "application/octet-stream"))
        else model.runImport(mode, requestId, pin) { dismiss() }
    }, enabled = preview == null || (valid > 0 && validExistingPin(pin))) {
        if (preview == null) {
            Text("Isi daftar barang dan stok awal di Excel atau Google Sheets, simpan sebagai CSV UTF-8, lalu pilih berkas di sini. " +
                "Kolom: nama, kategori, satuan (pcs atau m), harga jual, modal, stok awal, stok minimum, barcode (boleh kosong). Maksimal 5.000 baris dan 2 MB.",
                style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { template.launch("templat-barang-ajt.csv") }, enabled = !model.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Unduh templat CSV") }
            if (model.busy) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Membaca berkas…", style = MaterialTheme.typography.bodySmall) }
        } else {
            val plan = preview.plan
            Text(preview.fileName, style = MaterialTheme.typography.titleSmall)
            Text("${preview.parsed.dataRows} baris dibaca", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                StatusChip(Tone.Success, "Baru ${plan.create.size}", Icons.Default.Check)
                StatusChip(Tone.Info, "Sudah ada ${plan.update.size}", Icons.Default.Info)
                if (errors.isNotEmpty()) StatusChip(Tone.Danger, "Error ${errors.size}", Icons.Default.Close)
            }
            if (errors.isNotEmpty()) {
                SectionHeader("Baris error (dilewati)")
                errors.take(SHOWN_ERRORS).forEach { Text("Baris ${it.line}: ${it.reason}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (errors.size > SHOWN_ERRORS) Text("dan ${errors.size - SHOWN_ERRORS} baris error lain", style = MaterialTheme.typography.bodySmall)
            }
            if (plan.create.isNotEmpty()) {
                SectionHeader("Akan dibuat")
                plan.create.take(SHOWN_NAMES).forEach {
                    Text("${it.name} · ${moneyLabel(it.price)} · stok awal ${quantityLabel(it.stock)} ${it.unit.label}", style = MaterialTheme.typography.bodySmall)
                }
                if (plan.create.size > SHOWN_NAMES) Text("dan ${plan.create.size - SHOWN_NAMES} barang lain", style = MaterialTheme.typography.bodySmall)
            }
            if (plan.update.isNotEmpty()) {
                SectionHeader("Sudah ada di inventori")
                plan.update.take(SHOWN_NAMES).forEach { (row, old) ->
                    Text("${old.name}: harga ${moneyLabel(old.price)} → ${moneyLabel(row.price)}", style = MaterialTheme.typography.bodySmall)
                }
                if (plan.update.size > SHOWN_NAMES) Text("dan ${plan.update.size - SHOWN_NAMES} barang lain", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    FilterChip(selected = mode == ExistingMode.SKIP, onClick = { mode = ExistingMode.SKIP }, label = { Text("Lewati") })
                    FilterChip(selected = mode == ExistingMode.UPDATE, onClick = { mode = ExistingMode.UPDATE }, label = { Text("Perbarui harga dan minimum") })
                }
                Text("Stok awal hanya berlaku untuk barang baru. Stok barang yang sudah ada diubah lewat Barang masuk atau Opname.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (valid == 0) InlineBanner("Tidak ada baris yang bisa diimpor. Perbaiki berkas lalu pilih lagi.", tone = Tone.Warning)
            else {
                if (model.busy) {
                    LinearProgressIndicator(progress = { if (plan.create.isEmpty()) 0f else model.importProgress.toFloat() / plan.create.size }, modifier = Modifier.fillMaxWidth())
                    Text("Menyimpan ${model.importProgress} dari ${plan.create.size} barang baru…", style = MaterialTheme.typography.bodySmall)
                }
                PinField(pin) { pin = it }
            }
            OutlinedButton(onClick = { model.clearImport() }, enabled = !model.busy, modifier = Modifier.padding(top = Space.xs).heightIn(min = Space.tap)) { Text("Pilih berkas lain") }
        }
    }
}
