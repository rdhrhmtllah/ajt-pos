package id.ajtelektronik.pos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(model: StoreViewModel, openPrinter: () -> Unit) {
    val context = LocalContext.current
    val version = remember_version(context)
    val build = remember_build(context)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        OutlinedButton(onClick = openPrinter, modifier = Modifier.fillMaxWidth().heightIn(min = Space.tap)) {
            Text("Printer struk")
        }
        model.account?.let { AccountCard(model, it) }
        // Data terpusat: cadangan harian dilakukan server; cadangan/pulihkan di HP tidak dipakai.
        if (model.accounts == null) {
            SectionHeader("Cadangan data")
            BackupStatusCard(model)
        }
        model.serverSync?.let { sync ->
            SectionHeader("Server pusat")
            ServerSyncCard(sync, model.can(Perm.ADMIN))
            SyncNotices(sync)
            SectionHeader("Pembaruan aplikasi")
            AppUpdateCard()
        }
        if (model.accounts == null) {
            SectionHeader("Mode pemilik")
            OutlinedPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    StatusChip(if (model.ownerMode) Tone.Success else Tone.Neutral, if (model.ownerMode) "Aktif" else "Terkunci")
                    Text("Mode pemilik membuka modal, laba, log aktivitas, dan perubahan harga katalog. Kasir dan teknisi tidak perlu PIN untuk pekerjaan rutin.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OwnerSettings(model)
                }
            }
        }
        SectionHeader("Tampilan")
        OutlinedPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Tema", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(selected = model.themeMode == mode, onClick = { model.updateThemeMode(mode) },
                            label = { Text(mode.label, maxLines = 1) })
                    }
                }
                Text(if (model.themeMode == ThemeMode.SYSTEM) "Terang atau gelap mengikuti pengaturan sistem perangkat."
                    else "Tema ${model.themeMode.label.lowercase()} dipakai walaupun sistem perangkat memakai tema lain.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionHeader("Tentang")
        OutlinedPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                AmountRow("Aplikasi", "AJT POS $version")
                AmountRow("Build", build)
                AmountRow("Pembayaran", "Tunai")
                Text(if (model.accounts != null) "Data toko tersimpan di server pusat dan sama di semua HP. HP menyimpan salinan untuk bekerja tanpa internet."
                    else "Data tersimpan hanya di perangkat ini. Buat cadangan berkala dan simpan sandinya di tempat aman.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun remember_version(context: android.content.Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

private fun remember_build(context: android.content.Context): String {
    val code = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrNull()
    val debug = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    val kind = if (debug) "Debug" else "Rilis"
    return if (code == null) kind else "$code · $kind"
}

@Composable
private fun BackupStatusCard(model: StoreViewModel) {
    val last = model.lastBackupAt
    val days = if (last == 0L) null else ((System.currentTimeMillis() - last) / 86_400_000L).toInt()
    val tone = when {
        days == null -> Tone.Warning
        days > 7 -> Tone.Warning
        else -> Tone.Success
    }
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            StatusChip(tone, when {
                days == null -> "Belum pernah dicadangkan"
                days == 0 -> "Dicadangkan hari ini"
                else -> "Dicadangkan $days hari lalu"
            }, if (tone == Tone.Success) Icons.Default.CheckCircle else Icons.Default.Warning)
            if (last != 0L) Text(dateFormat.format(Instant.ofEpochMilli(last)) + " WIB", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Satu perangkat berarti satu titik gagal. Cadangkan setidaknya seminggu sekali.", style = MaterialTheme.typography.bodyMedium)
            BackupControl(model, restore = false)
        }
    }
}

@Composable
private fun AccountCard(model: StoreViewModel, account: Account) {
    var changingPin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var confirmOut by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    SectionHeader("Akun")
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(account.name, style = MaterialTheme.typography.titleMedium)
            Text("${account.roleName.ifBlank { "Peran" }} · ${account.username}", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Peran dan izin diatur pemilik di web admin.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton(onClick = { model.clearError(); changingPin = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Ganti PIN saya") }
                androidx.compose.material3.TextButton(onClick = { confirmOut = true }, modifier = Modifier.heightIn(min = Space.tap)) { Text("Keluar dari akun") }
            }
        }
    }
    if (changingPin) {
        var pin by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        var confirm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
        FormDialog(model, "Ganti PIN di HP ini", "Simpan PIN", { changingPin = false }, { model.savePin(pin, confirm); changingPin = false },
            enabled = pin.length == 6 && confirm.length == 6) {
            PinField(pin, "PIN baru") { pin = it.take(6) }
            PinField(confirm, "Ulangi PIN") { confirm = it.take(6) }
        }
    }
    if (confirmOut) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmOut = false },
        title = { Text("Keluar dari akun?") },
        text = { Text("Untuk masuk lagi di HP ini perlu sandi akun. Ganti petugas biasa cukup lewat tombol di atas.") },
        confirmButton = { androidx.compose.material3.Button(onClick = { confirmOut = false; model.signOut() }) { Text("Keluar") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmOut = false }) { Text("Batal") } },
    )
}

/** Perubahan yang ditolak server (mis. stok sudah habis dijual HP lain, harga sudah diubah orang lain). */
@Composable
private fun SyncNotices(sync: ServerSync) {
    val items = androidx.compose.runtime.remember(sync.status.lastSuccessAt, sync.unseenNotices) { sync.notices(10) }
    if (items.isEmpty()) return
    OutlinedPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Ditolak server", style = MaterialTheme.typography.titleSmall)
            items.forEach { (at, text) ->
                Text("${dateFormat.format(Instant.ofEpochMilli(at))} · $text", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
