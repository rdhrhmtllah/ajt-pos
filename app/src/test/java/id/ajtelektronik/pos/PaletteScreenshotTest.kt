package id.ajtelektronik.pos

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pratinjau warna aplikasi tanpa HP: digambar oleh Robolectric (grafik asli) dengan tema dan komponen aplikasi.
 * Hasil: berkas PNG di folder app/build/palette-preview. Data di sini contoh, bukan data toko.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class PaletteScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun showcaseLight() = shoot("komponen-terang", dark = false)
    @Test fun showcaseDark() = shoot("komponen-gelap", dark = true)

    private fun shoot(name: String, dark: Boolean) {
        compose.setContent { AjtTheme(dark = dark) { Showcase() } }
        compose.waitForIdle()
        snapshot(compose.activity, name)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xhdpi")
class FirstScreenScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun firstRunScreen() {
        compose.waitForIdle()
        Thread.sleep(500)
        compose.waitForIdle()
        snapshot(compose.activity, "layar-pertama-asli")
    }
}

/** Gambar seluruh jendela Activity ke PNG (tanpa menunggu frame layar, yang tidak ada di Robolectric). */
private fun snapshot(activity: Activity, name: String) {
    val view = activity.window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    val dir = File("build/palette-preview").apply { mkdirs() }
    dir.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@Composable
private fun Showcase() {
    val now = 1_798_000_000_000L
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Kasir", style = MaterialTheme.typography.headlineSmall)
            SearchRow("", {}, "Cari barang atau barcode", actionLabel = "Barang", onAction = {})
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(selected = true, onClick = {}, label = { Text("Semua") })
                FilterChip(selected = false, onClick = {}, label = { Text("Lampu") })
                FilterChip(selected = false, onClick = {}, label = { Text("Kabel") })
            }
            for ((name, price, stock, min) in listOf(
                Item("Lampu LED 12W", "Rp38.000", 42, 24), Item("Kabel NYM 2x1,5", "Rp9.500 / m", 5, 100), Item("Fitting lampu E27", "Rp8.000", 0, 20),
            )) {
                OutlinedPanel(Modifier.fillMaxWidth(), onClick = {}) {
                    Row(Modifier.padding(Space.md), horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(AjtIcons.Stock)
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(price, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        StockBadge(stock.toLong(), min.toLong())
                    }
                }
            }
            SummaryCard("Penjualan hari ini", "Rp848.500", delta = Tone.Success to "naik 12%")
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                for (stage in listOf(Stage.RECEIVED, Stage.WORKING, Stage.READY)) {
                    StageChip(Ticket("t", "Contoh", "", "", "TV", "", now, stage = stage.name))
                }
            }
            InlineBanner("Contoh pemberitahuan: kertas printer habis.", tone = Tone.Warning)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = {}, modifier = Modifier.weight(1f).heightIn(min = Space.primaryTap)) { Text("Bayar Rp140.000") }
                OutlinedButton(onClick = {}, modifier = Modifier.heightIn(min = Space.primaryTap)) { Text("Simpan") }
                TextButton(onClick = {}) { Text("Batal") }
            }
        }
        NavigationBar {
            NavigationBarItem(true, {}, { Icon(Icons.Default.ShoppingCart, null) }, label = { Text("Kasir") })
            NavigationBarItem(false, {}, { Icon(Icons.Default.Build, null) }, label = { Text("Servis") })
            NavigationBarItem(false, {}, { Icon(AjtIcons.Stock, null) }, label = { Text("Stok") })
            NavigationBarItem(false, {}, { Icon(AjtIcons.Report, null) }, label = { Text("Laporan") })
            NavigationBarItem(false, {}, { Icon(Icons.Default.Settings, null) }, label = { Text("Setelan") })
        }
    }}
}

private data class Item(val name: String, val price: String, val stock: Int, val min: Int)
