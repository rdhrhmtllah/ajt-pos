package id.ajtelektronik.pos

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn

@Composable
fun BackupControl(model: StoreViewModel, restore: Boolean) {
    var uri by rememberSaveable { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri = it?.toString() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri = it?.toString() }
    val title = if (restore) "Pulihkan cadangan" else "Cadangkan data"
    val launch = {
        model.clearError()
        if (restore) open.launch(arrayOf("*/*")) else save.launch("AJT-${java.time.LocalDate.now()}.ajt")
    }
    if (restore) androidx.compose.material3.OutlinedButton(enabled = !model.busy, onClick = launch,
        modifier = androidx.compose.ui.Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text(title) }
    else androidx.compose.material3.Button(enabled = !model.busy, onClick = launch,
        modifier = androidx.compose.ui.Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text("Cadangkan sekarang") }
    uri?.let { destination ->
        var password by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        FormDialog(model, title, title, { uri = null }, {
            model.backup(Uri.parse(destination), password, pin, restore) { uri = null }
        }, enabled = password.length >= 10 && (restore || password == confirm) &&
            if (restore) (validExistingPin(pin) || validRecoveryCode(pin)) else validExistingPin(pin),
            kind = FormKind.Sheet) {
            if (restore) InlineBanner("Memulihkan data menggantikan seluruh isi aplikasi ini. Pastikan berkas dan sandi benar.", tone = Tone.Warning)
            Text(if (restore) "Masukkan sandi cadangan, lalu PIN pemilik yang berlaku saat cadangan dibuat. Bila PIN lupa, isi kode pemulihan pemilik."
                 else "Simpan sandi cadangan terpisah dari berkas. Sandi ini diperlukan untuk mengembalikan inventori, transaksi, tiket, dan PIN.")
            Field("Sandi cadangan (minimal 10 karakter)", password, KeyboardType.Password, PasswordVisualTransformation()) { password = it }
            if (!restore) {
                Field("Ulangi sandi cadangan", confirm, KeyboardType.Password, PasswordVisualTransformation()) { confirm = it }
            }
            if (restore) {
                SecureScreen()
                Field("PIN atau kode pemulihan", pin, KeyboardType.Password, PasswordVisualTransformation()) { pin = it.uppercase().take(14) }
            } else PinField(pin) { pin = it }
        }
    }
}

