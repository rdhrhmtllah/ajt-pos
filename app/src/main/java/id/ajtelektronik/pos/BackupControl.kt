package id.ajtelektronik.pos

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext

@Composable
fun BackupControl(model: StoreViewModel, restore: Boolean) {
    val context = LocalContext.current
    var uri by rememberSaveable { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri = it?.toString() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri = it?.toString() }
    val title = if (restore) "Pulihkan cadangan" else "Cadangkan data"
    TextButton(enabled = !model.busy, onClick = {
        model.clearError()
        if (restore) open.launch(arrayOf("*/*")) else save.launch("AJT-${java.time.LocalDate.now()}.ajt")
    }) { Text(title) }
    uri?.let { destination ->
        var password by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var pin by remember { mutableStateOf("") }
        FormDialog(model, title, title, { uri = null }, {
            model.backup(Uri.parse(destination), password, pin, restore) {
                uri = null
                Toast.makeText(context, if (restore) "Data dipulihkan. Masuk dengan PIN asal." else "Cadangan disimpan.", Toast.LENGTH_LONG).show()
            }
        }, enabled = password.length >= 10 && (restore || (password == confirm && pin.length == 4))) {
            Text(if (restore) "Gunakan sandi cadangan asal. Setelah pemulihan, buka kasir dengan PIN pemilik asal."
                 else "Simpan sandi cadangan terpisah dari berkas. Sandi ini diperlukan untuk mengembalikan inventori, transaksi, tiket, dan PIN.")
            Field("Sandi cadangan (minimal 10 karakter)", password, KeyboardType.Password, PasswordVisualTransformation()) { password = it }
            if (!restore) {
                Field("Ulangi sandi cadangan", confirm, KeyboardType.Password, PasswordVisualTransformation()) { confirm = it }
                PinField(pin) { pin = it }
            }
        }
    }
}

