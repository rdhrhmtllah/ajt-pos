package id.ajtelektronik.pos

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Lama paling lama menunggu server saat aplikasi dibuka; lewat dari itu langsung masuk agar kasir tidak tertahan. */
private const val CHECK_LIMIT_MS = 8_000L
/** HP yang baru dipasang mendaftar ke server pusat dulu; tunggu sebentar sebelum memeriksa versi. */
private const val ENROLL_WAIT_MS = 6_000L
/** Lama layar "Berhasil diperbarui" tampil setelah pembaruan. */
private const val UPDATED_SHOWN_MS = 2_000L

/**
 * Pemeriksaan versi saat aplikasi dibuka: cek server pusat dulu, baru masuk. Bila ada versi baru, langsung unduh dan
 * buka pemasang Android (satu ketuk "Perbarui"). Tidak ada versi baru, server tidak terjangkau, atau HP belum
 * terhubung: langsung masuk seperti biasa. Hanya sekali per pembukaan aplikasi (bukan saat layar diputar).
 */
@Composable
internal fun StartupUpdateGate(sync: ServerSync?, content: @Composable () -> Unit) {
    var done by rememberSaveable { mutableStateOf(sync == null) }
    if (done) {
        content()
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var updatedTo by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val app = context.applicationContext
        // Baru saja diperbarui (versi terpasang lebih tinggi dari pembukaan terakhir): tampilkan sebentar.
        val prefs = app.getSharedPreferences("pembaruan", android.content.Context.MODE_PRIVATE)
        val installed = AppUpdater.installedVersionCode(app)
        val last = prefs.getLong("versi-dibuka", 0)
        prefs.edit().putLong("versi-dibuka", installed).apply()
        // Belum ada catatan (pembaruan dari versi sebelum 0.8.12): pakai waktu pembaruan dari Android, 10 menit terakhir.
        val recentlyReplaced = last == 0L && runCatching {
            val p = app.packageManager.getPackageInfo(app.packageName, 0)
            p.lastUpdateTime > p.firstInstallTime && System.currentTimeMillis() - p.lastUpdateTime < 10 * 60_000L
        }.getOrDefault(false)
        if (last in 1 until installed || recentlyReplaced) {
            updatedTo = BuildConfig.VERSION_NAME
            delay(UPDATED_SHOWN_MS)
        }
        var waited = 0L
        while (ServerSync.credentials(app) == null && sync?.status?.let { it.enrolling || it.canEnroll } == true && waited < ENROLL_WAIT_MS) {
            delay(300); waited += 300
        }
        val info = if (ServerSync.credentials(app) == null) null
            else withTimeoutOrNull(CHECK_LIMIT_MS) { AppUpdater.check(app) }.also { if (it == null) AppUpdater.stopChecking() }
        if (info == null) done = true else AppUpdater.update(context, info)
    }
    LifecycleResumeEffect(Unit) {
        // Kembali dari layar izin "Izinkan dari sumber ini": lanjutkan pemasangan.
        scope.launch { AppUpdater.resume(context) }
        onPauseOrDispose {}
    }
    val phase = AppUpdater.phase
    val enter = { done = true }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.lg), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Image(painterResource(if (MaterialTheme.colorScheme.background.luminance() < 0.5f) R.drawable.ajt_logo_gelap else R.drawable.ajt_logo_utama), "AJT",
                    Modifier.widthIn(max = 220.dp).fillMaxWidth())
                val note: @Composable (String) -> Unit = {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                val wide = Modifier.fillMaxWidth().heightIn(min = Space.tap)
                when (phase) {
                    is UpdatePhase.Available -> {
                        Text("Versi ${phase.info.versionName} tersedia", style = MaterialTheme.typography.titleMedium)
                        phase.message?.let { note(it) }
                        Button(onClick = { scope.launch { AppUpdater.update(context, phase.info) } }, modifier = wide) { Text("Perbarui sekarang") }
                        OutlinedButton(onClick = enter, modifier = wide) { Text("Nanti saja, masuk dulu") }
                    }
                    is UpdatePhase.Downloading -> {
                        Text("Mengunduh versi ${phase.info.versionName}", style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(progress = { (phase.done.toFloat() / phase.info.size).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        note("${phase.done / (1024 * 1024)} dari ${phase.info.size / (1024 * 1024)} MB. Data toko di HP tetap aman.")
                    }
                    is UpdatePhase.NeedsPermission -> {
                        Text("Izinkan sekali", style = MaterialTheme.typography.titleMedium)
                        note("Nyalakan \"Izinkan dari sumber ini\" untuk AJT POS, lalu tekan kembali. Pemasangan berlanjut sendiri. Cukup sekali ini.")
                        Button(onClick = { AppUpdater.openPermission(context) }, modifier = wide) { Text("Buka izin") }
                        OutlinedButton(onClick = enter, modifier = wide) { Text("Nanti saja, masuk dulu") }
                    }
                    is UpdatePhase.Installing -> {
                        Text("Memasang versi ${phase.info.versionName}", style = MaterialTheme.typography.titleMedium)
                        CircularProgressIndicator()
                        note("Ketuk \"Perbarui\" di layar Android. AJT POS tertutup sebentar; setelah selesai, buka lagi.")
                    }
                    is UpdatePhase.Failed -> {
                        Text("Pembaruan belum berhasil", style = MaterialTheme.typography.titleMedium)
                        note(phase.message)
                        phase.info?.let { info -> Button(onClick = { scope.launch { AppUpdater.update(context, info) } }, modifier = wide) { Text("Coba lagi") } }
                        OutlinedButton(onClick = enter, modifier = wide) { Text("Masuk tanpa memperbarui") }
                    }
                    else -> if (updatedTo != null) {
                        Icon(Icons.Filled.CheckCircle, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Berhasil diperbarui ke versi $updatedTo", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        note("Data toko di HP tetap aman.")
                    } else {
                        CircularProgressIndicator()
                        note("Memeriksa pembaruan…")
                    }
                }
            }
        }
    }
}
