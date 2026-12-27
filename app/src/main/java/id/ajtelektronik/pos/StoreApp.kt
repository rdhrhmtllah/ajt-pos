package id.ajtelektronik.pos

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val storeZone: ZoneId = ZoneId.of("Asia/Jakarta")
internal val dateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm").withZone(storeZone)

/** Tempat snackbar bersama untuk seluruh layar. */
internal val LocalSnack = staticCompositionLocalOf<SnackbarHostState?> { null }

private enum class Page(val label: String, val icon: ImageVector, val navLabel: String = label) {
    CASHIER("Kasir", Icons.Default.ShoppingCart),
    REPAIRS("Servis", Icons.Default.Build),
    STOCK("Stok", AjtIcons.Stock),
    REPORTS("Laporan", AjtIcons.Report),
    SETTINGS("Pengaturan", Icons.Default.Settings, "Setelan"),
}

/** Menahan lebar isi pada tablet agar teks tidak membentang. */
@Composable
internal fun CenteredContent(max: Dp, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = max).fillMaxSize()) { content() }
    }
}

@Composable
fun StoreApp(model: StoreViewModel) {
    val count by model.operatorCount.collectAsStateWithLifecycle()
    val operator = model.operatorName
    var page by rememberSaveable { mutableStateOf(Page.CASHIER) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var printerSettings by rememberSaveable { mutableStateOf(false) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    fun navigate(destination: Page) {
        model.clearError()
        page = destination
    }

    val snack = remember { SnackbarHostState() }
    val overlay = remember { OverlayHost() }
    LaunchedEffect(model.notice) {
        model.notice?.let { text ->
            model.clearNotice()
            snack.show(text)
        }
    }
    // Perubahan yang ditolak server (mis. barang terakhir sudah dijual HP lain): beri tahu petugas.
    val rejected = model.serverSync?.latestNotice
    LaunchedEffect(rejected) {
        rejected?.let { text ->
            model.serverSync?.markNoticesSeen()
            snack.show(text)
        }
    }
    val stageCounts by model.repairs.stageCounts.collectAsStateWithLifecycle(emptyList())
    val products by model.products.collectAsStateWithLifecycle()
    val repairBadge = stageCounts.filter { it.stage == Stage.WAITING.name || it.stage == Stage.READY.name }.sumOf { it.n }
    val lowBadge = products.count { it.isLow }
    fun badge(destination: Page) = when (destination) {
        Page.REPAIRS -> repairBadge
        Page.STOCK -> lowBadge
        else -> 0
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val rail = maxWidth >= Space.railWidth || maxHeight < 480.dp
        CompositionLocalProvider(LocalSnack provides snack, LocalOverlayHost provides overlay) {
            Row(Modifier.fillMaxSize()) {
                if (rail && operator != null) {
                    CappedFontScale { NavigationRail(containerColor = MaterialTheme.colorScheme.surface,
                        header = { Image(painterResource(R.drawable.ic_ajt_pos), null, Modifier.size(36.dp)) }) {
                        Page.entries.forEach { destination ->
                            NavigationRailItem(
                                selected = page == destination, onClick = { navigate(destination) },
                                icon = { NavIcon(destination.icon, badge(destination)) },
                                label = { Text(destination.navLabel, maxLines = 1) }, alwaysShowLabel = true,
                            )
                        }
                    } }
                }
                Scaffold(
                    modifier = Modifier.weight(1f),
                    snackbarHost = { AjtSnackbarHost(snack) },
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        // Sebelum petugas masuk, layar masuk sudah memuat logo AJT; bilah atas tidak ditampilkan
                        // supaya logo dan nama tidak tampil dua kali.
                        if (operator != null) Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                            Row(
                                Modifier.fillMaxWidth().windowInsetsPadding(safeInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).height(56.dp).padding(horizontal = Space.lg),
                                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)) {
                                    if (!rail) Image(painterResource(R.drawable.ic_ajt_pos), null, Modifier.size(28.dp))
                                    Text(page.label, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                                }
                                TextButton(onClick = model::lock, enabled = !model.busy, modifier = Modifier.heightIn(min = Space.tap)) {
                                    Text("Ganti petugas · $operator", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 220.dp))
                                }
                            }
                        }
                    },
                    bottomBar = {
                        if (operator != null && !rail && !keyboardOpen) {
                            CappedFontScale { NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                Page.entries.forEach { destination ->
                                    NavigationBarItem(
                                        selected = page == destination, onClick = { navigate(destination) },
                                        icon = { NavIcon(destination.icon, badge(destination)) },
                                        label = { Text(destination.navLabel, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                                        alwaysShowLabel = true,
                                    )
                                }
                            } }
                        }
                    },
                ) { inset ->
                    Box(Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset).imePadding()) {
                        when {
                            count == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            operator == null && model.accounts != null -> AccountSignIn(model)
                            operator == null -> SignIn(model, count == 0)
                            else -> Column(Modifier.fillMaxSize()) {
                                FirstSyncBanner(model)
                                if (page == Page.CASHIER) UncountedBanner(model)
                                Box(Modifier.weight(1f)) { when (page) {
                                Page.CASHIER -> CashierScreen(model, openInventory = { navigate(Page.STOCK) })
                                Page.REPAIRS -> RepairScreen(model)
                                Page.STOCK -> CenteredContent(840.dp) { Inventory(model, openImport = { importing = true }) }
                                Page.REPORTS -> CenteredContent(840.dp) { ReportsScreen(model, { navigate(Page.REPAIRS) }, { navigate(Page.STOCK) }) }
                                Page.SETTINGS -> CenteredContent(640.dp) { SettingsScreen(model) {
                                    model.clearError()
                                    printerSettings = true
                                } }
                            } }
                            }
                        }
                    }
                }
            }
        }
        CompositionLocalProvider(LocalOverlayHost provides overlay) {
            if (importing && operator != null) ImportFlow(model) { importing = false }
            overlay.content?.invoke()
            if (printerSettings && operator != null) PrinterSettingsScreen(model) {
                printerSettings = false
                model.clearError()
            }
            model.receipt?.takeIf { it.justPaid }?.let { PaymentReceiptScreen(model, it) }
            model.completedService?.let { ServiceReceiptScreen(model, it, model::closeServiceReceipt, success = true) }
            model.serviceReceipt?.let { ServiceReceiptScreen(model, it, model::closeServiceReceipt) }
        }
    }
    model.receipt?.takeUnless { it.justPaid }?.let { receipt ->
        ReceiptHistorySheet(model, receipt, close = model::closeReceipt)
    }
    model.recoveryCode?.let { code -> RecoveryCodeDialog(code, close = model::dismissRecovery) }
    if (model.needsPin && model.account != null) CreatePinDialog(model)
}

/** Label navigasi hanya diperbesar sampai 115% supaya lima item tetap muat; isi layar mengikuti ukuran font penuh. */
@Composable
private fun CappedFontScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(density.density, minOf(density.fontScale, 1.15f))) { content() }
}

@Composable
private fun NavIcon(icon: ImageVector, badge: Int) {
    if (badge > 0) BadgedBox(badge = { Badge { Text(if (badge > 99) "99+" else badge.toString()) } }) { Icon(icon, null) }
    else Icon(icon, null)
}

@Composable
private fun SignIn(model: StoreViewModel, setup: Boolean) {
    var name by rememberSaveable { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            // Logo lengkap: versi utama di latar terang, versi gelap di latar gelap; ruang kosong >= 1/4 tinggi logo.
            val darkBackground = MaterialTheme.colorScheme.background.luminance() < 0.5f
            // Satu-satunya logo di layar ini, tepat di tengah. File logo tidak punya ruang kosong samping (diperiksa).
            Image(painterResource(if (darkBackground) R.drawable.ajt_logo_gelap else R.drawable.ajt_logo_utama),
                "AJT Servis Elektronik",
                Modifier.align(Alignment.CenterHorizontally).padding(top = Space.lg, bottom = Space.md).width(200.dp))
            Text(if (setup) "Siapkan toko" else "Siapa yang bertugas?", style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Text(if (setup) "Daftarkan pemilik dan PIN. PIN hanya diminta untuk aksi penting, seperti potongan harga dan koreksi stok."
                else "Pilih nama petugas atau ketik nama baru. Tidak perlu PIN untuk pekerjaan rutin.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (setup) {
                Field("Nama pemilik", name) { name = it }
                PinField(pin, "PIN pemilik (6–12 angka)") { pin = it }
                PinField(confirm, "Ulangi PIN") { confirm = it }
                BackupControl(model, restore = true)
            } else {
                val names by model.staffNames.collectAsStateWithLifecycle()
                Field("Cari atau isi nama petugas", name) { name = it }
                names.filter { it.contains(name.trim(), ignoreCase = true) }.take(8).forEach { candidate ->
                    OutlinedButton(onClick = { model.unlock(candidate, "", false, "") }, enabled = !model.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap)) { Text(candidate) }
                }
            }
            ErrorText(model.error)
            Button(
                onClick = { model.unlock(name, pin, setup, confirm) },
                enabled = !model.busy && name.isNotBlank() && (!setup || (pin.length in 6..12 && confirm == pin)),
                modifier = Modifier.fillMaxWidth().heightIn(min = Space.primaryTap),
            ) { Text(if (setup) "Simpan dan buka kasir" else "Buka kasir") }
        }
    }
}

internal val StockItem.isLow: Boolean get() = available <= 0 || (minimum > 0 && available <= minimum)

/** Bentuk formulir: dialog kecil untuk konfirmasi singkat, bottom sheet untuk form sedang, layar penuh untuk form panjang. */
internal enum class FormKind { Dialog, Sheet, Screen }

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FormDialog(
    model: StoreViewModel, title: String, action: String, close: () -> Unit, submit: () -> Unit,
    enabled: Boolean = true,
    kind: FormKind = FormKind.Dialog,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dismiss = { model.clearError(); close() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        model.formOpened()
        onDispose { model.formClosed() }
    }
    val onDismiss = { if (!model.busy) dismiss() }
    val body: @Composable ColumnScope.() -> Unit = {
        FormBody(scrollable, content)
        ErrorText(model.error)
    }
    val actions: @Composable () -> Unit = { FormActions(model, action, dismiss, submit, enabled, stacked = kind == FormKind.Dialog) }
    when (kind) {
        FormKind.Dialog -> androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(Space.lg).widthIn(max = 440.dp).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface, tonalElevation = 6.dp) {
                Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Space.sm), content = body)
                    actions()
                }
            }
        }
        FormKind.Sheet -> androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).padding(horizontal = Space.lg).padding(bottom = Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Space.sm), content = body)
                actions()
            }
        }
        FormKind.Screen -> {
            val screen: @Composable () -> Unit = {
                FullScreenFrame(title, onDismiss, enabled = !model.busy, bottomBar = {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Box(Modifier.widthIn(max = 640.dp)) { actions() } }
                }) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = Space.lg).padding(top = Space.md),
                            verticalArrangement = Arrangement.spacedBy(Space.sm), content = body)
                    }
                }
            }
            val host = LocalOverlayHost.current
            if (host == null) androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss,
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) { screen() }
            else {
                val token = remember { Any() }
                androidx.compose.runtime.SideEffect { host.show(token, screen) }
                androidx.compose.runtime.DisposableEffect(token) { onDispose { host.hide(token) } }
            }
        }
    }
}

/**
 * Tempat layar penuh digambar di jendela Activity (bukan jendela Dialog), supaya inset edge-to-edge Android 15
 * (bilah status, navigasi gestur atau 3 tombol, keyboard, cutout) dihitung dari satu sumber yang benar.
 */
internal class OverlayHost {
    private var token: Any? = null
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set
    fun show(owner: Any, screen: @Composable () -> Unit) { token = owner; content = screen }
    fun hide(owner: Any) { if (token === owner) { token = null; content = null } }
}

internal val LocalOverlayHost = staticCompositionLocalOf<OverlayHost?> { null }

/** Inset aman untuk semua permukaan layar penuh: bilah sistem, cutout, dan keyboard. */
internal val safeInsets: WindowInsets @Composable get() = WindowInsets.safeDrawing

/**
 * Kerangka layar penuh bersama: bilah atas dengan tombol tutup/kembali, isi, dan bilah aksi lengket yang selalu berada
 * di atas area navigasi sistem dan keyboard.
 */
@Composable
internal fun FullScreenFrame(
    title: String, onBack: () -> Unit, enabled: Boolean = true, backIcon: ImageVector = androidx.compose.material.icons.Icons.Default.Close,
    backLabel: String = "Tutup", bottomBar: (@Composable () -> Unit)? = null, content: @Composable () -> Unit,
) {
    androidx.activity.compose.BackHandler(enabled = enabled) { onBack() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 1.dp) {
                Row(Modifier.fillMaxWidth().windowInsetsPadding(safeInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .heightIn(min = 56.dp).padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.size(Space.tap)) {
                        Icon(backIcon, contentDescription = backLabel)
                    }
                    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = Space.xs))
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(safeInsets.only(WindowInsetsSides.Top))
                .windowInsetsPadding(safeInsets.only(WindowInsetsSides.Horizontal + if (bottomBar == null) WindowInsetsSides.Bottom else WindowInsetsSides.Horizontal))) {
                content()
            }
            if (bottomBar != null) Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Box(Modifier.fillMaxWidth().windowInsetsPadding(safeInsets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = Space.lg, vertical = Space.md)) { bottomBar() }
            }
        }
    }
}

/** Isi formulir: bergulir sendiri, atau memberi ruang penuh ke isi yang punya daftar bergulir (mis. opname). */
@Composable
private fun ColumnScope.FormBody(scrollable: Boolean, content: @Composable ColumnScope.() -> Unit) {
    if (scrollable) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm), content = content)
    else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm), content = content)
}

/** Tombol aksi utama selalu satu baris: ditumpuk (utama di atas) pada dialog dan font besar, berdampingan pada layar lebar. */
@Composable
private fun FormActions(model: StoreViewModel, action: String, dismiss: () -> Unit, submit: () -> Unit, enabled: Boolean, stacked: Boolean) {
    val stack = stacked || LocalDensity.current.fontScale > 1.15f
    val primary: @Composable (Modifier) -> Unit = { m ->
        Button(onClick = submit, enabled = enabled && !model.busy, modifier = m.heightIn(min = Space.primaryTap)) {
            if (model.busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Text("Menyimpan…", Modifier.padding(start = Space.sm), maxLines = 1)
            } else Text(action, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    val cancel: @Composable (Modifier) -> Unit = { m ->
        TextButton(onClick = dismiss, enabled = !model.busy, modifier = m.heightIn(min = Space.tap)) { Text("Batal", maxLines = 1) }
    }
    if (stack) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        primary(Modifier.fillMaxWidth()); cancel(Modifier.fillMaxWidth())
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
        cancel(Modifier); primary(Modifier.weight(1f))
    }
}

@Composable
internal fun PinField(
    value: String, label: String = "PIN pemilik", enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(), change: (String) -> Unit,
) {
    SecureScreen()
    Field(label, value, KeyboardType.NumberPassword, PasswordVisualTransformation(), enabled, modifier) {
        change(it.filter { digit -> digit in '0'..'9' }.take(12))
    }
}

@Composable
internal fun Field(
    label: String, value: String, keyboard: KeyboardType = KeyboardType.Text,
    transformation: VisualTransformation = VisualTransformation.None, enabled: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(), change: (String) -> Unit,
) {
    OutlinedTextField(value = value, onValueChange = { if (it.length <= 2048) change(it) }, label = { Text(label) }, enabled = enabled,
        singleLine = true, modifier = modifier, shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard), visualTransformation = transformation)
}

internal fun quantityKeyboard(unit: UnitOfSale) =
    if (!unit.decimal) KeyboardType.Number else KeyboardType.Decimal

internal fun findProducts(products: List<StockItem>, search: String): List<StockItem> {
    val query = search.trim()
    if (query.isEmpty()) return products
    return products.filter {
        it.name.contains(query, ignoreCase = true) || it.category.contains(query, ignoreCase = true)
            || it.barcode?.contains(query, ignoreCase = true) == true
    }
}
