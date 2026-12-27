package id.ajtelektronik.pos

import androidx.compose.material3.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun OwnerGate(model: StoreViewModel, close: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    if (model.accounts != null) {
        // Data terpusat: modal, laba, dan log mengikuti izin "lihat laporan" di peran akun; selain itu persetujuan atasan.
        FormDialog(model, "Persetujuan atasan", "Buka", close, { model.confirmOwner(pin) { close() } }, enabled = pin.length == 6) {
            Text("${model.account?.name ?: "Akun ini"} tidak boleh melihat modal, laba, dan log. Minta atasan yang berizin memasukkan PIN-nya.")
            PinField(pin, "PIN atasan") { pin = it.take(6) }
        }
        return
    }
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
        enabled = validRecoveryCode(code) && new.length in 6..12 && new == confirm, kind = FormKind.Sheet) {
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
    androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(
        dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(Space.lg).widthIn(max = 440.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
            Column(Modifier.padding(Space.xl).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                Text("Catat kode pemulihan", style = MaterialTheme.typography.titleLarge)
                Text("Dengan kode ini PIN pemilik bisa diatur ulang bila lupa. Tulis di kertas dan simpan di tempat aman, terpisah dari perangkat.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = MaterialTheme.shapes.large) {
                    Text(code, Modifier.fillMaxWidth().padding(vertical = Space.xl, horizontal = Space.md), style = MaterialTheme.typography.headlineSmall,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                InlineBanner("Kode ini hanya tampil sekali. Setelah ditutup tidak bisa dilihat lagi.", tone = Tone.Warning)
                Row(Modifier.fillMaxWidth().selectable(noted, role = Role.Checkbox, onClick = { noted = !noted }).heightIn(min = Space.tap),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Checkbox(checked = noted, onCheckedChange = null)
                    Text("Saya sudah mencatat kode ini", style = MaterialTheme.typography.bodyLarge)
                }
                Button(onClick = close, enabled = noted, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text("Selesai") }
            }
        }
    }
}

@Composable
private fun ChangeOwnerPin(model: StoreViewModel, close: () -> Unit) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    FormDialog(model, "Ganti PIN pemilik", "Simpan PIN", close, {
        model.changePin(old, new, confirm, close)
    }, enabled = validExistingPin(old) && new.length in 6..12 && new == confirm, kind = FormKind.Sheet) {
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

