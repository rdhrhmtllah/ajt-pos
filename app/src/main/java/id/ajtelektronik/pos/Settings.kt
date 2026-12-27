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
        SectionHeader("Cadangan data")
        BackupStatusCard(model)
        model.serverSync?.let { sync ->
            SectionHeader("Server pusat")
            ServerSyncCard(sync, model.ownerMode)
            SectionHeader("Pembaruan aplikasi")
            AppUpdateCard()
        }
        SectionHeader("Mode pemilik")
        OutlinedPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                StatusChip(if (model.ownerMode) Tone.Success else Tone.Neutral, if (model.ownerMode) "Aktif" else "Terkunci")
                Text("Mode pemilik membuka modal, laba, log aktivitas, dan perubahan harga katalog. Kasir dan teknisi tidak perlu PIN untuk pekerjaan rutin.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OwnerSettings(model)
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
                Text("Data tersimpan hanya di perangkat ini. Buat cadangan berkala dan simpan sandinya di tempat aman.",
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
