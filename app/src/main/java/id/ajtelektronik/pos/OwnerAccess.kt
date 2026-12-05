package id.ajtelektronik.pos

import androidx.compose.material3.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

@Composable
internal fun OwnerGate(model: StoreViewModel, close: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var forgot by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (forgot) ResetPinDialog(model) { forgot = false }
    else if (model.upgradePin) ChangeOwnerPin(model, close) else
        FormDialog(model, "Konfirmasi pemilik", "Buka", close, { model.confirmOwner(pin) {} }, enabled = validExistingPin(pin)) {
            Text("Masukkan PIN pemilik untuk melihat data keuangan dan mengelola katalog.")
            PinField(pin) { pin = it }
            TextButton(onClick = { model.clearError(); forgot = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Lupa PIN?") }
        }
}

@Composable
internal fun ResetPinDialog(model: StoreViewModel, close: () -> Unit) {
    var code by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    FormDialog(model, "Atur ulang PIN", "Atur ulang", close, { model.resetPin(code, new, confirm, close) },
        enabled = validRecoveryCode(code) && new.length in 6..12 && new == confirm) {
        Text("Masukkan kode pemulihan 12 karakter yang dicatat saat toko disiapkan. Kode hangus setelah dipakai dan kode baru akan ditampilkan.")
        Field("Kode pemulihan", code) { code = it.uppercase().take(14) }
        PinField(new, "PIN baru (6–12 angka)") { new = it }
        PinField(confirm, "Ulangi PIN baru") { confirm = it }
    }
}

/** Tampil sekali; pemilik wajib menyatakan sudah mencatat sebelum bisa ditutup. */
@Composable
internal fun RecoveryCodeDialog(code: String, close: () -> Unit) {
    var noted by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    SecureScreen()
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Catat kode pemulihan") },
        text = {
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.md)) {
                Text("Kode ini hanya tampil sekali. Tulis di kertas dan simpan di tempat aman, terpisah dari perangkat. Dengan kode ini PIN pemilik bisa diatur ulang bila lupa.")
                androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                    Text(code, Modifier.fillMaxWidth().padding(Space.lg), style = MaterialTheme.typography.headlineSmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = noted, onCheckedChange = { noted = it })
                    Text("Saya sudah mencatat kode ini")
                }
            }
        },
        confirmButton = { Button(onClick = close, enabled = noted, modifier = Modifier.heightIn(min = Space.tap)) { Text("Selesai") } },
    )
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
    var regenerating by remember { mutableStateOf(false) }
    if (regenerating) {
        var pin by remember { mutableStateOf("") }
        FormDialog(model, "Buat ulang kode pemulihan", "Buat kode", { regenerating = false }, { model.regenerateRecovery(pin) { regenerating = false } },
            enabled = validExistingPin(pin)) {
            Text("Kode lama tidak berlaku lagi. Kode baru tampil sekali.")
            PinField(pin) { pin = it }
        }
    }
    if (model.ownerMode) {
        OutlinedButton(onClick = { changing = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Ganti PIN pemilik") }
        OutlinedButton(onClick = { model.clearError(); regenerating = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Buat ulang kode pemulihan") }
        OutlinedButton(onClick = model::closeOwnerMode, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Tutup mode pemilik") }
    } else Button(onClick = { model.clearError(); opening = true }, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Buka mode pemilik") }
    if (opening && !model.ownerMode) OwnerGate(model) { opening = false }
    if (opening && model.ownerMode) LaunchedEffect(Unit) { opening = false }
    if (changing) ChangeOwnerPin(model) { changing = false }
}

