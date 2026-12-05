package id.ajtelektronik.pos

import androidx.compose.material3.*
import androidx.compose.runtime.*

@Composable
internal fun OwnerGate(model: StoreViewModel, close: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    if (model.upgradePin) ChangeOwnerPin(model, close) else
        FormDialog(model, "Konfirmasi pemilik", "Buka", close, { model.confirmOwner(pin) {} }, enabled = validExistingPin(pin)) {
            Text("Masukkan PIN pemilik untuk melihat data keuangan dan mengelola katalog.")
            PinField(pin) { pin = it }
        }
}

@Composable
private fun ChangeOwnerPin(model: StoreViewModel, close: () -> Unit) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    FormDialog(model, "Ganti PIN pemilik", "Simpan PIN", close, {
        model.changePin(old, new, confirm, close)
    }, enabled = validExistingPin(old) && new.length in 6..12 && new == confirm) {
        if (model.upgradePin) Text("Ganti PIN empat digit lama dengan PIN baru untuk membuka mode pemilik.")
        PinField(old, "PIN saat ini") { old = it }
        PinField(new, "PIN baru (6–12 angka)") { new = it }
        PinField(confirm, "Ulangi PIN baru") { confirm = it }
    }
}

@Composable
internal fun OwnerSettings(model: StoreViewModel) {
    var opening by remember { mutableStateOf(false) }
    var changing by remember { mutableStateOf(false) }
    if (model.ownerMode) {
        TextButton(onClick = { changing = true }) { Text("Ganti PIN pemilik") }
        TextButton(onClick = model::closeOwnerMode) { Text("Tutup mode pemilik") }
    } else TextButton(onClick = { model.clearError(); opening = true }) { Text("Buka mode pemilik") }
    if (opening && !model.ownerMode) OwnerGate(model) { opening = false }
    if (opening && model.ownerMode) LaunchedEffect(Unit) { opening = false }
    if (changing) ChangeOwnerPin(model) { changing = false }
}

