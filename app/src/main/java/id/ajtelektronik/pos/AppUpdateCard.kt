package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import java.time.Instant

/** Setelan > Pembaruan aplikasi: cek, unduh, dan pasang versi baru dari server pusat tanpa kabel. */
@Composable
internal fun AppUpdateCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val phase = AppUpdater.phase
    LifecycleResumeEffect(Unit) {
        scope.launch { AppUpdater.resume(context) }
        onPauseOrDispose {}
    }
    val note: @Composable (String) -> Unit = {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val check: () -> Unit = { scope.launch { AppUpdater.check(context) } }
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            when (phase) {
                UpdatePhase.Idle -> StatusChip(Tone.Neutral, "Belum diperiksa")
                UpdatePhase.Checking -> StatusChip(Tone.Info, "Memeriksa…")
                UpdatePhase.NotPaired -> StatusChip(Tone.Neutral, "Perlu server pusat")
                is UpdatePhase.UpToDate -> StatusChip(Tone.Success, "Sudah versi terbaru")
                is UpdatePhase.Available -> StatusChip(Tone.Info, "Versi ${phase.info.versionName} tersedia")
                is UpdatePhase.Downloading -> StatusChip(Tone.Info, "Mengunduh ${phase.info.versionName}")
                is UpdatePhase.NeedsPermission -> StatusChip(Tone.Warning, "Perlu izin sekali")
                is UpdatePhase.Installing -> StatusChip(Tone.Info, "Memasang ${phase.info.versionName}")
                is UpdatePhase.Failed -> StatusChip(Tone.Warning, "Belum berhasil")
            }
            when (phase) {
                UpdatePhase.Idle, UpdatePhase.Checking -> {
                    note("Versi baru diambil dari server pusat. Diperiksa otomatis saat aplikasi dibuka.")
                    OutlinedButton(onClick = check, enabled = phase == UpdatePhase.Idle, modifier = Modifier.heightIn(min = Space.tap)) { Text("Periksa sekarang") }
                }
                UpdatePhase.NotPaired -> note("Hubungkan HP ini ke server pusat (di atas) supaya pembaruan bisa diunduh tanpa kabel.")
                is UpdatePhase.UpToDate -> {
                    note("Diperiksa ${timeOf(phase.checkedAt)}.")
                    OutlinedButton(onClick = check, modifier = Modifier.heightIn(min = Space.tap)) { Text("Periksa lagi") }
                }
                is UpdatePhase.Available -> {
                    phase.message?.let { note(it) }
                    if (phase.info.notes.isNotBlank()) Text(phase.info.notes, style = MaterialTheme.typography.bodyMedium)
                    note("Ukuran ${phase.info.size / (1024 * 1024)} MB. Data di HP tetap ada. Aplikasi tertutup sebentar saat dipasang; setelah selesai, buka lagi AJT POS.")
                    Button(onClick = { scope.launch { AppUpdater.update(context, phase.info) } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Perbarui ke ${phase.info.versionName}") }
                }
                is UpdatePhase.Downloading -> {
                    LinearProgressIndicator(progress = { (phase.done.toFloat() / phase.info.size).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    note("${phase.done / (1024 * 1024)} dari ${phase.info.size / (1024 * 1024)} MB")
                }
                is UpdatePhase.NeedsPermission -> {
                    note("Android perlu izin agar AJT POS boleh memasang pembaruannya sendiri. Nyalakan \"Izinkan dari sumber ini\", lalu kembali ke sini. Cukup sekali.")
                    Button(onClick = { AppUpdater.openPermission(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) { Text("Buka izin") }
                }
                is UpdatePhase.Installing -> note("Ketuk \"Perbarui\" di dialog Android. Aplikasi akan tertutup lalu bisa dibuka lagi.")
                is UpdatePhase.Failed -> {
                    note(phase.message)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        phase.info?.let { info ->
                            Button(onClick = { scope.launch { AppUpdater.update(context, info) } }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Coba lagi") }
                        }
                        OutlinedButton(onClick = check, modifier = Modifier.heightIn(min = Space.tap)) { Text("Periksa lagi") }
                    }
                }
            }
        }
    }
}

private fun timeOf(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(storeZone)
    return "%02d.%02d".format(t.hour, t.minute)
}
