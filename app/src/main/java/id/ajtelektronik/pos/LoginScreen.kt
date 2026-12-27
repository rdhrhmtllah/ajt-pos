package id.ajtelektronik.pos

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Masuk dengan akun yang sama seperti web admin. Akun yang pernah masuk di HP ini tampil sebagai daftar: cukup ketuk nama
 * lalu ketik PIN 6 angka. Data toko turun dari server otomatis; tidak ada langkah "siapkan toko".
 */
@Composable
internal fun AccountSignIn(model: StoreViewModel) {
    val known = remember(model.account, model.busy) { model.knownAccounts() }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var withPassword by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    SecureScreen()
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            val darkBackground = MaterialTheme.colorScheme.background.luminance() < 0.5f
            Image(painterResource(if (darkBackground) R.drawable.ajt_logo_gelap else R.drawable.ajt_logo_utama),
                "AJT Servis Elektronik",
                Modifier.align(Alignment.CenterHorizontally).padding(top = Space.lg, bottom = Space.md).width(200.dp))
            val pinAccount = chosen?.let { u -> known.firstOrNull { it.account.username == u } }
            when {
                pinAccount != null && pinAccount.hasPin && !withPassword -> {
                    Text("Halo, ${pinAccount.account.name}", style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Text("Ketik PIN 6 angka.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    PinField(pin, "PIN") {
                        pin = it.take(6)
                        if (pin.length == 6) model.signInPin(pinAccount.account.username, pin)
                    }
                    ErrorText(model.error)
                    Button(onClick = { model.signInPin(pinAccount.account.username, pin) }, enabled = !model.busy && pin.length == 6,
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text("Masuk") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { chosen = null; pin = ""; model.clearError() }) { Text("Akun lain") }
                        TextButton(onClick = { withPassword = true; username = pinAccount.account.username; pin = ""; model.clearError() }) {
                            Text("Pakai sandi")
                        }
                    }
                }
                known.isNotEmpty() && chosen == null && !withPassword -> {
                    Text("Siapa yang bertugas?", style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    known.take(8).forEach { k ->
                        OutlinedButton(onClick = {
                            model.clearError()
                            if (k.hasPin) chosen = k.account.username else { withPassword = true; username = k.account.username }
                        }, enabled = !model.busy, modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(k.account.name)
                                Text(k.account.roleName.ifBlank { k.account.username }, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    ErrorText(model.error)
                    TextButton(onClick = { withPassword = true; username = ""; model.clearError() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Masuk dengan akun lain")
                    }
                }
                else -> {
                    Text("Masuk", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Text("Pakai akun toko yang sama dengan web admin. Akun dibuat dan diatur pemilik di web admin.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Field("Nama pengguna", username) { username = it.trim() }
                    OutlinedTextField(value = password, onValueChange = { if (it.length <= 200) password = it }, label = { Text("Sandi") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
                    ErrorText(model.error)
                    Button(onClick = { model.signIn(username, password) }, enabled = !model.busy && username.isNotBlank() && password.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text(if (model.busy) "Memeriksa…" else "Masuk") }
                    if (known.isNotEmpty()) TextButton(onClick = { withPassword = false; chosen = null; password = ""; model.clearError() },
                        modifier = Modifier.fillMaxWidth()) { Text("Kembali ke daftar petugas") }
                    Text("Tanpa internet, akun yang pernah masuk di HP ini tetap bisa masuk sampai ${AccountStore.OFFLINE_DAYS} hari.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Setelah masuk dengan sandi pertama kali di HP ini: buat PIN 6 angka untuk berganti petugas cepat. */
@Composable
internal fun CreatePinDialog(model: StoreViewModel) {
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Buat PIN di HP ini") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("PIN 6 angka untuk masuk cepat dan menyetujui tindakan petugas lain di HP ini. Jangan beri tahu orang lain.",
                    style = MaterialTheme.typography.bodyMedium)
                PinField(pin, "PIN baru") { pin = it.take(6) }
                PinField(confirm, "Ulangi PIN") { confirm = it.take(6) }
                ErrorText(model.error)
            }
        },
        confirmButton = {
            Button(onClick = { model.savePin(pin, confirm) }, enabled = !model.busy && pin.length == 6 && confirm.length == 6) { Text("Simpan PIN") }
        },
        dismissButton = { TextButton(onClick = model::skipPin) { Text("Nanti") } },
    )
}

/** Pemberitahuan data pertama sedang diambil dari server. */
@Composable
internal fun FirstSyncBanner(model: StoreViewModel) {
    val status = model.serverSync?.status ?: return
    if (status.ready || !status.paired) return
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status.lastError?.let { "Mengambil data toko dari server… $it" } ?: "Mengambil data toko dari server…",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Kolom PIN atasan: hanya tampil bila akun yang bertugas tidak punya izin [permissions]. Atasan (akun yang pernah masuk di HP
 * ini dan berizin) mengetik PIN-nya; server mencatat dan memeriksa izin penyetuju.
 */
@Composable
internal fun ApprovalPin(model: StoreViewModel, pin: String, vararg permissions: String, enabled: Boolean = true, change: (String) -> Unit) {
    val missing = permissions.firstOrNull { !model.can(it) } ?: return
    InlineBanner("${model.account?.name ?: "Akun ini"} tidak boleh ${Perm.label(missing)}. Minta atasan yang berizin memasukkan PIN-nya.",
        tone = Tone.Info)
    PinField(pin, "PIN atasan", enabled) { change(it.take(6)) }
}

/** Formulir boleh dikirim: akun berizin, atau PIN atasan sudah 6 angka. */
internal fun StoreViewModel.approvalReady(pin: String, vararg permissions: String) = permissions.all { can(it) } || pin.length == 6
