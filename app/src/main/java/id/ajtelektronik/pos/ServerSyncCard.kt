package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.launch
import java.time.Instant

/** Status sinkron ke server pusat. Menghubungkan dan memutuskan HP hanya bisa di mode pemilik. */
@Composable
internal fun ServerSyncCard(sync: ServerSync, ownerMode: Boolean) {
    val s = sync.status
    val scope = rememberCoroutineScope()
    var server by remember(s.server) { mutableStateOf(s.server.ifBlank { ServerSync.DEFAULT_SERVER }) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmUnpair by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf(false) }
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            when {
                !s.paired && s.enrolling -> StatusChip(Tone.Info, "Menghubungkan…")
                !s.paired && s.canEnroll && s.lastError != null -> StatusChip(Tone.Warning, "Belum tersambung")
                !s.paired -> StatusChip(Tone.Neutral, "Belum terhubung")
                s.lastError != null -> StatusChip(Tone.Warning, if (s.pending > 0) "${s.pending} perubahan menunggu" else "Ada kendala")
                s.pending > 0 || s.sending -> StatusChip(Tone.Info, "Mengirim ${s.pending} perubahan")
                else -> StatusChip(Tone.Success, "Tersinkron")
            }
            if (s.paired) {
                AmountRow("Server", s.server.removePrefix("https://"))
                AmountRow("Terakhir terkirim", if (s.lastSuccessAt == 0L) "Belum ada" else timeLabel(s.lastSuccessAt))
                s.lastError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Setiap transaksi langsung dikirim ke server. Saat offline, data tetap aman di HP dan dikirim otomatis begitu tersambung lagi.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { sync.kick() }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Kirim sekarang") }
                    if (ownerMode) TextButton(onClick = { confirmUnpair = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Putuskan") }
                }
                if (confirmUnpair) {
                    Text("Putuskan HP ini dari server? Data di HP dan data yang sudah di server tetap ada, tapi transaksi baru tidak dikirim lagi." +
                        if (s.pending > 0) " ${s.pending} perubahan yang belum terkirim tidak akan dikirim." else "",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        TextButton(onClick = { confirmUnpair = false }) { Text("Batal") }
                        Button(onClick = { confirmUnpair = false; scope.launch { sync.unpair() } }) { Text("Putuskan") }
                    }
                }
            } else if (s.canEnroll && !manual) {
                Text("HP ini terhubung otomatis ke server pusat, tanpa kode pairing. Seluruh data di HP dikirim sekali, setelah itu setiap transaksi langsung terkirim.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                s.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { sync.enrollIfNeeded() }, enabled = !s.enrolling, modifier = Modifier.heightIn(min = Space.tap)) { Text("Coba lagi") }
                    if (ownerMode) TextButton(onClick = { manual = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Pakai kode pairing") }
                }
            } else if (sync.hasEnrollKey && !manual && ownerMode) {
                Text("HP ini sengaja diputuskan dari server pusat. Data tetap tersimpan di HP.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Button(onClick = { sync.reconnect() }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Hubungkan lagi") }
                    TextButton(onClick = { manual = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Pakai kode pairing") }
                }
            } else if (!ownerMode) {
                Text("Data saat ini hanya tersimpan di HP ini. Buka mode pemilik untuk menghubungkan ke server pusat.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Buat kode pairing di web admin (menu Perangkat), lalu masukkan di sini. Seluruh data di HP akan dikirim sekali, setelah itu setiap transaksi langsung terkirim.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(server, { server = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("Alamat server") }, singleLine = true,
                    enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(code, { code = it.take(12) }, Modifier.fillMaxWidth(), label = { Text("Kode pairing") }, singleLine = true,
                    enabled = !busy, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Button(onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { sync.pair(server, code, "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()) }
                            .onSuccess { code = "" }
                            .onFailure { error = it.message ?: "Gagal menghubungkan." }
                        busy = false
                    }
                }, enabled = !busy && code.isNotBlank() && server.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
                    Text(if (busy) "Menghubungkan…" else "Hubungkan")
                }
            }
        }
    }
}

private fun timeLabel(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(storeZone)
    return "%02d.%02d · %d/%d".format(t.hour, t.minute, t.dayOfMonth, t.monthValue)
}
