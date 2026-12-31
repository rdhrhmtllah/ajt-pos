package id.ajtelektronik.pos

import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SaleReceipt(val sale: Sale, val lines: List<SaleLine>, val number: String, val justPaid: Boolean = false, val replaces: String? = null,
                       val returns: List<SaleReturn> = emptyList(), val returnDays: Long = DEFAULT_RETURN_DAYS)

class MainActivity : ComponentActivity() {
    private val model by viewModels<StoreViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = model.themeMode.isDark()
            // Ikon status bar dan navigasi mengikuti tema aplikasi, bukan tema sistem.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(lightNavScrim, darkNavScrim) { dark },
                )
                onDispose {}
            }
            AjtTheme(dark = dark) {
                StartupUpdateGate(model.serverSync) { StoreApp(model) }
            }
        }
    }

    private companion object {
        val lightNavScrim = android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val darkNavScrim = android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }

    override fun onResume() {
        super.onResume()
        model.checkIdle()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        model.recordInteraction()
    }
}

class StoreViewModel(application: Application) : AndroidViewModel(application) {
    private val testEnvironment = environmentForTest
    private val database = Room.databaseBuilder(application, StoreDatabase::class.java, testEnvironment?.name ?: "ajt-pos.db")
        .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7, migration7To8, migration8To9, migration9To10)
        .apply {
            // Trigger antrean sinkron dipasang ulang setiap database dibuka selama HP terhubung ke server pusat.
            if (testEnvironment == null) addCallback(object : androidx.room.RoomDatabase.Callback() {
                override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) = ServerSync.onDatabaseOpen(application, db)
            })
        }
        .build()
    internal val serverSync: ServerSync? = if (testEnvironment == null) ServerSync(application, database, viewModelScope).also { it.start() } else null
    /** Akun (data terpusat). Tanpa server (lingkungan uji) aplikasi memakai petugas lokal seperti versi lama. */
    internal val accounts: AccountStore? = if (serverSync != null) AccountStore(application) else null
    private val store = StoreRepository(
        database, android.provider.Settings.Global.getInt(application.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0),
        authority = accounts?.let(::AccountAuthority) ?: Authority.Open,
        tempNumber = { serverSync?.nextTempNumber() },
    )
    val staffNames = store.staffNames.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private fun staff() = account?.let { Staff(it.name, it.username) } ?: Staff(requireNotNull(operatorName) { "Pilih petugas dahulu." })

    /** Akun yang sedang bertugas (null = layar masuk). */
    internal var account by mutableStateOf<Account?>(null)
        private set
    /** Akun baru login dengan sandi dan belum punya PIN di HP ini: minta buat PIN. */
    internal var needsPin by mutableStateOf(false)
        private set
    /** Izin akun saat ini; tanpa server semua diizinkan. */
    internal fun can(permission: String) = accounts == null || account?.can(permission) == true

    internal fun knownAccounts() = accounts?.knownAccounts().orEmpty()

    /** Diskon dalam izin dan batas persen akun yang bertugas (tanpa PIN atasan). */
    internal fun discountAllowed(discount: Long, subtotal: Long): Boolean {
        if (accounts == null || discount <= 0) return true
        val a = account ?: return false
        return a.can(Perm.DISCOUNT) && (a.maxDiscountPct == null || discount * 100 <= a.maxDiscountPct * subtotal)
    }

    internal fun discountHint(discount: Long, subtotal: Long): String {
        val a = account
        return if (a?.can(Perm.DISCOUNT) == true) "Potongan melebihi batas ${a.maxDiscountPct}% untuk ${a.name}. Minta atasan memasukkan PIN-nya."
            else "${a?.name ?: "Akun ini"} tidak boleh memberi potongan. Minta atasan memasukkan PIN-nya."
    }

    /** Boleh membatalkan nota ini tanpa persetujuan: izin batal, dan kebijakan (hari yang sama, nota sendiri) terpenuhi. */
    internal fun voidAllowed(sale: Sale): Boolean {
        if (accounts == null) return true
        val a = account ?: return false
        if (!a.can(Perm.VOID)) return false
        if (a.voidOwnOnly && !sale.operatorId.equals(a.username, true)) return false
        if (a.voidSameDay) {
            val day = { t: Long -> java.time.Instant.ofEpochMilli(t).atZone(storeZone).toLocalDate() }
            if (day(sale.createdAt) != day(System.currentTimeMillis())) return false
        }
        return true
    }

    fun signIn(username: String, password: String) = runAction {
        val accounts = requireNotNull(accounts)
        val sync = requireNotNull(serverSync)
        val name = username.trim()
        require(name.isNotBlank() && password.isNotEmpty()) { "Isi nama pengguna dan sandi." }
        val signed = try {
            val r = sync.login(name, password)
            Account.fromJson(r.account).also { accounts.saveOnline(it, r.session, password) }
        } catch (e: ServerSync.ServerError) {
            // 4xx: sandi salah, akun nonaktif, dsb. Selain itu (server tidak terjangkau/galat): coba login offline.
            if (e.status in 400..499) throw IllegalArgumentException(e.message)
            accounts.loginOffline(name, password)
        } catch (e: java.io.IOException) {
            accounts.loginOffline(name, password)
        }
        needsPin = accounts.known(signed.username)?.hasPin != true
        begin(signed)
    }

    fun signInPin(username: String, pin: String) = runAction {
        begin(requireNotNull(accounts).loginPin(username, pin))
    }

    fun savePin(pin: String, confirmation: String) = runAction {
        require(pin == confirmation) { "Konfirmasi PIN belum sama." }
        requireNotNull(accounts).setPin(requireNotNull(account).username, pin)
        needsPin = false
        notice = "PIN tersimpan. Berikutnya cukup pilih nama lalu ketik PIN."
    }

    fun skipPin() { needsPin = false }

    /** Keluar penuh dari akun di HP ini (perlu sandi untuk masuk lagi). */
    fun signOut() {
        val current = account ?: return
        val session = accounts?.session
        accounts?.logout(current.username)
        if (session != null) viewModelScope.launch { serverSync?.logout(session) }
        lock()
    }

    private suspend fun begin(signed: Account) {
        account = signed
        serverSync?.currentUser = signed.username
        serverSync?.kick()
        operatorName = signed.name
        restoreCart()
        loadCounts()
        startIdleWatch()
        // Hak akses terbaru dari server (peran bisa diubah di web admin); offline tetap memakai hak terakhir.
        val session = accounts?.session ?: return
        viewModelScope.launch {
            try {
                serverSync?.refreshAccount(session)?.let { fresh ->
                    val updated = Account.fromJson(fresh)
                    accounts?.updateAccount(updated)
                    if (account?.username == updated.username) account = updated
                }
            } catch (_: ServerSync.Unauthorized) {
                notice = "Sesi akun ${signed.name} berakhir atau akun dinonaktifkan. Masuk lagi dengan sandi."
                signOut()
            }
        }
    }
    val repairs = RepairRepository(database, store)
    internal val cash = CashRepository(database, store)
    private val printer = testEnvironment?.printer ?: BluetoothReceiptPrinter(application)
    private val printerPrefs = application.getSharedPreferences(testEnvironment?.let { "${it.name}-printer" } ?: "printer-lokal", android.content.Context.MODE_PRIVATE)
    /** Cetak logo AJT di kepala struk. Setelan HP ini saja, karena bergantung pada printer yang dipasangkan. */
    internal var receiptLogo by mutableStateOf(printerPrefs.getBoolean("cetakLogo", true))
        private set
    private val printing = ReceiptPrinting(database.dao(), printer) { receiptLogo }
    private val printQueue = Mutex()
    internal val printStates = androidx.compose.runtime.mutableStateMapOf<String, PrintState>()
    internal val receiptSettings = database.dao().observeReceiptSettings().map { it ?: ReceiptSettings() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReceiptSettings())
    internal var completedService by mutableStateOf<PrintRequest?>(null)
        private set
    internal var serviceReceipt by mutableStateOf<PrintRequest?>(null)
        private set

    internal fun closeServiceReceipt() {
        completedService = null
        serviceReceipt = null
    }
    internal fun showServiceReceipt(ticket: Ticket, pickup: Boolean) = runAction {
        serviceReceipt = servicePrintRequest(ticket, pickup)
    }
    internal fun printerAvailability() = printer.availability()

    internal fun saveReceiptSettings(settings: ReceiptSettings, done: () -> Unit) = runAction {
        // Batas retur hanya diatur dari web admin; formulir di HP tidak memuatnya.
        val days = database.dao().receiptSettings()?.returnDays ?: DEFAULT_RETURN_DAYS
        database.dao().saveReceiptSettings(settings.copy(returnDays = days, storeName = settings.storeName.trim().ifBlank { DEFAULT_RECEIPT_NAME },
            address = settings.address.trim(), phone = settings.phone.trim(), footer = settings.footer.trim(),
            openHours = settings.openHours.trim(), serviceWarranty = settings.serviceWarranty.trim(), website = settings.website.trim()))
        done()
    }

    internal suspend fun previousPrint(key: String) {
        if (key in printStates) return
        val previous = try {
            printing.previous(key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.e("AJT POS", "Catatan cetak tidak dapat dibaca", failure)
            PrintState(problem = PrinterProblem.AUDIT)
        }
        if (previous != null && key !in printStates) printStates[key] = previous
    }

    internal fun updateReceiptLogo(enabled: Boolean) {
        receiptLogo = enabled
        printerPrefs.edit().putBoolean("cetakLogo", enabled).apply()
    }

    internal fun printReceipt(request: PrintRequest, testSettings: ReceiptSettings? = null, testLogo: Boolean? = null) {
        val operator = operatorName?.let(::Staff) ?: return
        printReceipt(request, operator, testSettings, testLogo)
    }

    private fun printReceipt(request: PrintRequest, operator: Staff, testSettings: ReceiptSettings? = null, testLogo: Boolean? = null) {
        if (printStates[request.key]?.inProgress == true) return
        printStates[request.key] = PrintState(phase = PrintPhase.CONNECTING)
        viewModelScope.launch {
            try {
                val result = printQueue.withLock {
                    printing.print(request, operator, testSettings, testLogo) {
                        viewModelScope.launch { printStates[request.key] = PrintState(phase = PrintPhase.SENDING) }
                    }
                }
                printStates[request.key] = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("AJT POS", "Pencetakan gagal", failure)
                printStates[request.key] = runCatching { printing.previous(request.key) }.getOrNull()
                    ?: PrintState(problem = PrinterProblem.AUDIT)
            } finally {
                if (printStates.size > 48) {
                    printStates.keys.filter { it != request.key && printStates[it]?.inProgress == false }
                        .take(printStates.size - 48).forEach(printStates::remove)
                }
            }
        }
    }

    private fun autoPrint(request: PrintRequest) {
        val operator = operatorName?.let(::Staff) ?: return
        viewModelScope.launch {
            try {
                if (database.dao().receiptSettings()?.autoPrint == true) printReceipt(request, operator)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("AJT POS", "Setelan cetak tidak dapat dibaca", failure)
            }
        }
    }

    private suspend fun servicePrintRequest(ticket: Ticket, pickup: Boolean): PrintRequest {
        val pattern = if (pickup) "${ticket.id} · Sudah diambil · %" else "${ticket.id} · Menerima %"
        val staff = database.dao().serviceReceiptStaff(ticket.id, pattern) ?: ticket.technician.ifBlank { "-" }
        val deposit = database.cash().heldBefore(ticket.id, if (pickup) ticket.pickedAt ?: Long.MAX_VALUE else Long.MAX_VALUE)
        return PrintRequest.service(ticket, pickup, staff, deposit)
    }

    fun repairAction(ticket: Ticket, action: RepairAction, pin: String, done: () -> Unit) = runAction {
        require(operatorName != null) { "Masuk terlebih dahulu." }
        repairs.apply(ticket, action, pin, staff())
        notice = if (action is RepairAction.Collect) "Pengambilan tercatat" else "Tiket diperbarui"
        if (action is RepairAction.Collect) {
            database.repairs().ticket(ticket.id)?.let { saved ->
                val request = servicePrintRequest(saved, pickup = true)
                completedService = request
                autoPrint(request)
            }
        }
        done()
    }

    internal fun noteOpened(content: ReceiptContent.Service) = runAction { repairs.noteOpened(content.ticket.id, content.pickup, staff()) }

    fun newsSent(ticket: Ticket, done: () -> Unit) = runAction {
        repairs.newsSent(ticket.id, staff())
        notice = "Kabar ke ${ticket.customer} tercatat"
        done()
    }

    fun createTicket(id: String, name: String, phone: String, address: String, device: String,
                     complaint: String, deposit: String = "", depositMethod: String = CASH_METHOD, warrantyOf: String? = null,
                     done: () -> Unit) = runAction {
        require(operatorName != null) { "Masuk terlebih dahulu." }
        repairs.create(id, name, phone, address, device, complaint, staff(), rupiah(deposit.ifBlank { "0" }), depositMethod, warrantyOf)
        val sync = serverSync
        val shown = if (sync == null) id else when (val r = sync.awaitNumber("Ticket", id, NUMBER_WAIT_MS)) {
            is NumberResult.Final -> r.number
            NumberResult.Pending -> {
                sync.markOffline("Ticket", id)
                repairs.ticket(id)?.displayNumber ?: id
            }
            is NumberResult.Rejected -> throw IllegalArgumentException(r.reason)
        }
        notice = "Tiket $shown tersimpan"
        done()
    }
    fun backup(uri: android.net.Uri, password: String, pin: String, restore: Boolean, done: () -> Unit) = runAction {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            val archive = OperationalBackup(database, store)
            if (restore) {
                requireNotNull(resolver.openInputStream(uri)).use { archive.restore(it, password, pin) }
            } else {
                store.authenticate(pin)
                val snapshot = java.io.File.createTempFile("cadangan-", ".ajt", getApplication<Application>().cacheDir)
                try {
                    snapshot.outputStream().use { archive.export(it, password) }
                    requireNotNull(resolver.openOutputStream(uri, "wt")).use { out ->
                        snapshot.inputStream().use { it.copyTo(out) }
                    }
                    // Baca ulang berkas yang sudah ditulis dan cocokkan dengan hasil ekspor.
                    fun digest(stream: java.io.InputStream) = stream.use {
                        val sha = java.security.MessageDigest.getInstance("SHA-256")
                        val buffer = ByteArray(64 * 1024)
                        while (true) { val n = it.read(buffer); if (n < 0) break; sha.update(buffer, 0, n) }
                        sha.digest()
                    }
                    val written = digest(requireNotNull(resolver.openInputStream(uri)) { "Berkas cadangan tidak bisa dibaca ulang." })
                    require(written.contentEquals(digest(snapshot.inputStream()))) {
                        "Berkas cadangan gagal diverifikasi setelah ditulis. Simpan ke lokasi lain lalu ulangi."
                    }
                } finally { snapshot.delete() }
            }
        }
        if (restore) notice = "Data dipulihkan. Pilih nama petugas." else {
            lastBackupAt = System.currentTimeMillis()
            drafts.edit().putLong("cadangan-terakhir", lastBackupAt).apply()
            notice = "Cadangan tersimpan"
        }
        done()
    }

    private val appearance = application.getSharedPreferences(testEnvironment?.let { "${it.name}-tampilan" } ?: "tampilan", android.content.Context.MODE_PRIVATE)
    internal var themeMode by mutableStateOf(ThemeMode.fromKey(appearance.getString("mode", null)))
        private set

    internal fun updateThemeMode(mode: ThemeMode) {
        themeMode = mode
        appearance.edit().putString("mode", mode.key).apply()
    }

    private var ownerUnlocked by mutableStateOf(false)
    /** Modal, laba, log, dan katalog terbuka: akun berizin lihat laporan, atau dibuka atasan (berlaku sampai ganti petugas). */
    val ownerMode: Boolean get() = ownerUnlocked || (accounts != null && account?.can(Perm.REPORTS) == true)
    var upgradePin by mutableStateOf(false)
        private set
    var recoveryCode by mutableStateOf<String?>(null)
        private set
    fun dismissRecovery() { recoveryCode = null }
    fun resetPin(code: String, replacement: String, confirmation: String, done: () -> Unit) = runAction {
        require(replacement == confirmation) { "Konfirmasi PIN belum sama." }
        recoveryCode = store.resetPinWithRecovery(code, replacement)
        upgradePin = false
        ownerUnlocked = true
        notice = "PIN diatur ulang"
        done()
    }
    fun regenerateRecovery(pin: String, done: () -> Unit) = runAction {
        recoveryCode = store.regenerateRecovery(pin)
        done()
    }
    fun voidSale(id: String, reason: String, pin: String, done: () -> Unit) = runAction {
        require(operatorName != null) { "Masuk terlebih dahulu." }
        val sale = requireNotNull(database.dao().sale(id)) { "Nota tidak ditemukan." }
        // Di luar kebijakan akun (nota orang lain / hari lain): wajib PIN atasan meski akun punya izin batal.
        val allowed = voidAllowed(sale)
        if (!allowed) require(pin.length == 6) { "Nota ini perlu persetujuan atasan. Masukkan PIN atasan." }
        store.voidSale(id, reason, if (allowed) "" else pin, staff(), forceApproval = !allowed)
        notice = "Nota dibatalkan"
        database.dao().sale(id)?.let { openReceipt(it) }
        done()
    }
    fun confirmOwner(pin: String, done: () -> Unit) = runAction {
        accounts?.let {
            it.approve(Perm.REPORTS, pin)
            ownerUnlocked = true
            done()
            return@runAction
        }
        store.authenticate(pin)
        store.issueRecoveryIfMissing()?.let { recoveryCode = it }
        upgradePin = pin.length == 4
        ownerUnlocked = !upgradePin
        done()
    }
    fun changePin(previous: String, replacement: String, confirmation: String, done: () -> Unit) = runAction {
        require(replacement == confirmation) { "Konfirmasi PIN belum sama." }
        store.changePin(previous, replacement)
        store.issueRecoveryIfMissing()?.let { recoveryCode = it }
        ownerUnlocked = true
        upgradePin = false
        notice = "PIN pemilik diperbarui"
        done()
    }
    fun closeOwnerMode() { ownerUnlocked = false; upgradePin = false }

    private var lastInteraction = 0L
    private var idleWatch: Job? = null
    val products = store.inventory.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val categories = store.categories.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** pcs dan m selalu ada, diikuti satuan dari master. */
    val units = store.units.map { defs -> UnitOfSale.builtIns + defs.map { UnitOfSale.custom(it.code, it.allowsDecimal) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UnitOfSale.builtIns)
    fun addCategory(name: String, done: (String) -> Unit) = runAction {
        require(operatorName != null) { "Masuk terlebih dahulu." }
        val saved = store.addCategory(name, staff())
        notice = "Kategori $saved tersimpan"
        done(saved)
    }
    fun addUnit(name: String, decimal: Boolean, done: (UnitOfSale) -> Unit) = runAction {
        require(operatorName != null) { "Masuk terlebih dahulu." }
        val saved = store.addUnit(name, decimal, staff())
        notice = "Satuan ${saved.label} tersimpan"
        done(saved)
    }
    fun salesPage(limit: Int) = store.salesPage(limit)
    fun salesByNumber(query: String, limit: Int) = store.salesByNumber(query, limit)
    fun auditPage(limit: Int) = store.auditPage(limit)
    suspend fun saleSequence(sale: Sale): Int {
        val day = java.time.Instant.ofEpochMilli(sale.createdAt).atZone(storeZone).toLocalDate()
        return database.dao().countSalesBefore(day.atStartOfDay(storeZone).toInstant().toEpochMilli(), sale.createdAt, sale.id) + 1
    }
    val inventoryReady = store.inventory.map { true }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val salesReady = store.salesPage(1).map { true }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val operatorCount = store.operatorCount.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var operatorName by mutableStateOf<String?>(null)
        private set
    var cart by mutableStateOf<List<CartLine>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var receipt by mutableStateOf<SaleReceipt?>(null)
        private set

    private fun cartKey() = "keranjang:" + staff().id
    private fun cartState(): String {
        val rows = org.json.JSONArray()
        cart.forEach { rows.put(org.json.JSONArray().put(it.item.id).put(it.quantity).put(it.item.price)) }
        return org.json.JSONObject().put("id", saleRequest).put("rows", rows).toString()
    }
    private fun saveCart() { drafts.edit().putString(cartKey(), cartState()).apply() }

    private suspend fun restoreCart() {
        val saved = org.json.JSONObject(drafts.getString(cartKey(), "{}") ?: "{}")
        saleRequest = saved.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }
        val paid = database.dao().sale(saleRequest)
        if (paid != null) {
            cart = emptyList()
            openReceipt(paid, justPaid = true)
            return
        }
        val rows = saved.optJSONArray("rows") ?: org.json.JSONArray()
        cart = buildList {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONArray(i)
                val product = database.dao().item(row.getString(0)) ?: continue
                add(CartLine(product.copy(price = row.getLong(2)), row.getLong(1)))
            }
        }
    }

    var notice by mutableStateOf<String?>(null)
        private set
    fun clearNotice() { notice = null }

    init {
        // Saat dibuka, versi diperiksa layar pembuka (StartupUpdateGate). Selama aplikasi terbuka, cek lagi tiap 6 jam
        // dan beri tahu sekali per versi baru.
        if (testEnvironment == null) viewModelScope.launch {
            val seen = application.getSharedPreferences("pembaruan", android.content.Context.MODE_PRIVATE)
            while (true) {
                delay(6 * 60 * 60 * 1000L)
                AppUpdater.check(application, quiet = true)?.let { info ->
                    if (seen.getLong("diberitahu", 0) < info.versionCode) {
                        notice = "AJT POS ${info.versionName} tersedia. Perbarui di Setelan."
                        seen.edit().putLong("diberitahu", info.versionCode).apply()
                    }
                }
            }
        }
    }

    fun clearError() { error = null }
    fun closeReceipt() {
        if (receipt?.justPaid == true) {
            saleRequest = java.util.UUID.randomUUID().toString()
            saveCart()
        }
        receipt = null
    }
    fun lock() {
        if (!busy) {
            closeOwnerMode()
            cart = emptyList()
            operatorName = null
            account = null
            needsPin = false
            accounts?.lock()
            receipt = null
            closeServiceReceipt()
            idleWatch?.cancel()
            clearError()
        }
    }

    fun recordInteraction() {
        checkIdle()
        lastInteraction = SystemClock.elapsedRealtime()
    }

    private var openForms = 0
    fun formOpened() { openForms++ }
    fun formClosed() { openForms = (openForms - 1).coerceAtLeast(0); lastInteraction = SystemClock.elapsedRealtime() }

    fun checkIdle() {
        if (operatorName != null && openForms == 0 && SystemClock.elapsedRealtime() - lastInteraction >= idleLimitMs) lock()
    }

    fun unlock(name: String, pin: String, setup: Boolean, confirmation: String) = runAction {
        if (setup) {
            require(pin == confirmation) { "Konfirmasi PIN belum sama." }
            Staff(name.trim())
            recoveryCode = store.createOperator(name, pin)
        }
        val selected = Staff(name.trim())
        operatorName = selected.name
        restoreCart()
        loadCounts()
        startIdleWatch()
    }

    private fun startIdleWatch() {
        lastInteraction = SystemClock.elapsedRealtime()
        idleWatch?.cancel()
        idleWatch = viewModelScope.launch {
            while (operatorName != null) {
                val untilIdle = idleLimitMs - (SystemClock.elapsedRealtime() - lastInteraction)
                delay(untilIdle.coerceAtLeast(1_000L))
                checkIdle()
            }
        }
    }

    fun saveProduct(productId: String?, draft: ProductDraft, pin: String, done: () -> Unit) = runAction {
        store.saveProduct(productId, draft, pin, staff())
        notice = "Barang tersimpan"
        done()
    }

    private val drafts = application.getSharedPreferences(testEnvironment?.name ?: "draf-operasional", android.content.Context.MODE_PRIVATE)
    var lastBackupAt by mutableStateOf(drafts.getLong("cadangan-terakhir", 0L))
        private set
    val counts = androidx.compose.runtime.mutableStateMapOf<String, CountedStock>()
    private var opnameId = ""
    private fun opnameKey() = "opname:" + staff().id
    private fun loadCounts() {
        counts.clear()
        val saved = org.json.JSONObject(drafts.getString(opnameKey(), "{}") ?: "{}")
        opnameId = saved.optString("id").ifBlank { java.util.UUID.randomUUID().toString() }
        val rows = saved.optJSONObject("rows") ?: return
        for (id in rows.keys()) {
            val row = rows.getJSONArray(id)
            counts[id] = CountedStock(row.getString(0), row.getLong(1))
        }
    }
    fun countStock(item: StockItem, text: String) {
        if (text.isBlank()) counts.remove(item.id) else counts[item.id] = CountedStock(text, counts[item.id]?.baseline ?: item.stock)
        val rows = org.json.JSONObject()
        counts.forEach { (id, entry) -> rows.put(id, org.json.JSONArray().put(entry.text).put(entry.baseline)) }
        drafts.edit().putString(opnameKey(), org.json.JSONObject().put("id", opnameId).put("rows", rows).toString()).apply()
    }
    fun submitOpname(pin: String, done: () -> Unit) = adjustStock(counts.toMap(), StockAdjustment.STOCKTAKE, "", pin, opnameId) {
        drafts.edit().remove(opnameKey()).apply()
        loadCounts()
        done()
    }

    fun adjustStock(counts: Map<String, CountedStock>, reason: StockAdjustment, note: String, pin: String, requestId: String,
        done: () -> Unit) = runAction {
        store.adjustStock(counts, reason, note, pin, requestId, staff())
        notice = "Penyesuaian stok tersimpan"
        done()
    }

    fun dayTotals(from: Long, to: Long) = store.dayTotals(from, to)
    fun dayLines(from: Long, to: Long) = store.dayLines(from, to)
    fun serviceIncome(from: Long, to: Long) = store.serviceIncome(from, to)
    class ImportPreview(val fileName: String, val parsed: ParsedImport, val plan: ImportPlan)
    var importPreview by mutableStateOf<ImportPreview?>(null)
        private set
    var importProgress by mutableStateOf(0)
        private set
    class ImportOutcome(val fileName: String, val created: Int, val updated: Int, val skipped: Int, val errorRows: Int, val alreadyDone: Boolean)
    var importOutcome by mutableStateOf<ImportOutcome?>(null)
        private set
    fun clearImport() { importPreview = null; importProgress = 0; importOutcome = null }

    private fun displayName(uri: android.net.Uri): String {
        val resolver = getApplication<Application>().contentResolver
        return runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull() ?: "berkas.csv"
    }

    fun loadImport(uri: android.net.Uri) = runAction {
        val resolver = getApplication<Application>().contentResolver
        val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val bytes = requireNotNull(resolver.openInputStream(uri)) { "Berkas tidak bisa dibuka." }.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    require(out.size() <= IMPORT_MAX_BYTES) { "Berkas lebih dari 2 MB. Pecah menjadi beberapa berkas." }
                }
                out.toByteArray()
            }
            val units = database.dao().allUnits().map { UnitOfSale.custom(it.code, it.allowsDecimal) }
            val parsed = parseProductCsv(bytes, units)
            ImportPreview(displayName(uri), parsed, planImport(parsed.rows, database.dao().allProducts()))
        }
        importProgress = 0
        importPreview = loaded
    }

    fun writeTemplate(uri: android.net.Uri) = runAction {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            requireNotNull(getApplication<Application>().contentResolver.openOutputStream(uri, "wt")).use {
                it.write(TEMPLATE_CSV.toByteArray(Charsets.UTF_8))
            }
        }
        notice = "Templat CSV tersimpan"
    }

    fun runImport(mode: ExistingMode, requestId: String, pin: String) = runAction {
        val preview = requireNotNull(importPreview) { "Pilih berkas dahulu." }
        require(operatorName != null) { "Masuk terlebih dahulu." }
        val all = preview.plan.create + preview.plan.update.map { it.first }
        val errorRows = preview.parsed.errors.size + preview.plan.errors.size
        val result = store.importProducts(all, mode, preview.fileName, errorRows, requestId, pin, staff()) { importProgress = it }
        notice = if (result.alreadyDone) "Impor ini sudah pernah dijalankan"
            else "Impor selesai: ${result.created} barang baru, ${result.updated} diperbarui"
        importOutcome = ImportOutcome(preview.fileName, result.created, result.updated, result.skipped, errorRows, result.alreadyDone)
        importPreview = null
    }

    fun lastReceipt(id: String) = database.dao().lastReceipt(id)
    fun movements(id: String) = database.dao().movements(id)
    fun reverseReceipt(id: String, reason: String, pin: String, done: () -> Unit) = runAction {
        store.reverseReceipt(id, reason, pin, staff())
        notice = "Penerimaan dibatalkan"
        done()
    }

    fun receiveStock(item: StockItem, count: String, packs: Boolean, paid: String, supplier: String,
        requestId: String, confirmed: Boolean, pin: String, done: () -> Unit) = runAction {
        store.receiveStock(item.id, count, packs, paid, supplier, staff(), requestId, confirmed, pin)
        notice = "Penerimaan barang tersimpan"
        done()
    }

    private var saleRequest = java.util.UUID.randomUUID().toString()

    fun setLine(item: StockItem, amount: Long) {
        if (busy) return
        saleRequest = java.util.UUID.randomUUID().toString()
        if (amount == 0L) {
            cart = cart.filterNot { it.item.id == item.id }
            saveCart()
            return
        }
        if (amount !in 1..item.available || (!item.unitOfSale.decimal && amount % 100 != 0L)) return
        if (runCatching { lineTotal(amount, item.price) }.isFailure) {
            error = "Total baris terlalu besar. Periksa jumlah dan harga."
            return
        }
        val line = CartLine(item, amount)
        cart = if (cart.any { it.item.id == item.id }) {
            cart.map { if (it.item.id == item.id) line else it }
        } else {
            cart + line
        }
        saveCart()
    }

    fun checkout(discount: String, reason: String, cash: String, pin: String, method: String = CASH_METHOD) = runAction {
        val editor = drafts.edit().putString(cartKey(), cartState())
        require(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { editor.commit() }) { "Keranjang belum tersimpan. Coba lagi." }
        val saved = store.checkout(cart, rupiah(discount.ifBlank { "0" }), reason, rupiah(cash.ifBlank { "0" }), pin, saleRequest, staff(), method)
        var sale = saved.first
        val sync = serverSync
        if (sync != null && sale.number == null) {
            // Nomor nota resmi dari server. Tidak sempat (offline/lambat): cetak NOTA SEMENTARA, nomor resmi menyusul saat sinkron.
            when (val r = sync.awaitNumber("Sale", sale.id, NUMBER_WAIT_MS)) {
                is NumberResult.Final -> sale = sale.copy(number = r.number)
                NumberResult.Pending -> sync.markOffline("Sale", sale.id)
                is NumberResult.Rejected -> {
                    // Server menolak (mis. stok habis dijual HP lain): data sudah dikembalikan, keranjang tetap ada.
                    saleRequest = java.util.UUID.randomUUID().toString()
                    saveCart()
                    sync.markNoticesSeen()
                    throw IllegalArgumentException(r.reason)
                }
            }
        }
        cart = emptyList()
        openReceipt(sale, saved.second, justPaid = true)
    }

    // ---------- kas, DP, retur ----------

    fun countDrawer(amount: String, note: String, requestId: String, done: () -> Unit) = runAction {
        val difference = cash.count(rupiah(amount), note, requestId, staff())
        notice = if (difference == null) "Modal awal laci tercatat" else "Hitungan laci tersimpan: ${differenceLabel(difference)}"
        done()
    }

    internal fun cashEntry(kind: CashKind, amount: String, note: String, requestId: String, done: () -> Unit) = runAction {
        cash.entry(kind, rupiah(amount), note, requestId, staff())
        notice = "${kind.label} ${moneyLabel(rupiah(amount))} tercatat"
        done()
    }

    internal fun serviceMoney(ticket: Ticket, kind: CashKind, amount: String, reason: String, method: String, requestId: String,
                              done: () -> Unit) = runAction {
        when (kind) {
            CashKind.DOWN_PAYMENT -> cash.deposit(ticket.id, rupiah(amount), method, requestId, staff())
            CashKind.DOWN_PAYMENT_BACK -> cash.returnDeposit(ticket.id, method, requestId, staff())
            else -> cash.refundService(ticket.id, rupiah(amount), reason, method, requestId, staff())
        }
        notice = "${kind.label} tercatat" + confirmed("CashEntry", requestId)
        done()
    }

    internal fun returnSale(saleId: String, items: List<ReturnItem>, reason: String, method: String, requestId: String, done: () -> Unit) = runAction {
        val refund = cash.returnSale(saleId, items, reason, method, requestId, staff())
        val pending = confirmed("SaleReturn", database.cash().returnsOf(requestId).first().id)
        notice = "Retur tersimpan. Kembalikan ${moneyLabel(refund)} ke pelanggan$pending"
        database.dao().sale(saleId)?.let { openReceipt(it) }
        done()
    }

    /** Uang baru boleh diserahkan setelah server setuju (barang yang sama bisa saja sudah diretur di HP lain). Offline: diteruskan. */
    private suspend fun confirmed(table: String, id: String): String {
        val sync = serverSync ?: return ""
        return when (val r = sync.awaitSent(table, id, NUMBER_WAIT_MS)) {
            is NumberResult.Final -> ""
            NumberResult.Pending -> " · belum terkirim ke server"
            is NumberResult.Rejected -> {
                sync.markNoticesSeen()
                throw IllegalArgumentException(r.reason)
            }
        }
    }

    fun showReceipt(sale: Sale) = runAction { openReceipt(database.dao().sale(sale.id) ?: sale) }

    private suspend fun openReceipt(sale: Sale, lines: List<SaleLine>? = null, justPaid: Boolean = false) {
        val number = sale.number ?: sale.tempNumber ?: run {
            // Nota lama sebelum data terpusat dan belum bernomor resmi.
            val day = java.time.Instant.ofEpochMilli(sale.createdAt).atZone(storeZone).toLocalDate()
            "$day #${saleSequence(sale).toString().padStart(3, '0')}"
        }
        val replaces = sale.tempNumber?.takeIf { sale.number != null && sale.tempPrinted == 1L }
        val opened = SaleReceipt(sale, lines ?: store.saleLines(sale.id), number, justPaid, replaces,
            database.cash().returnsNow(sale.id), database.dao().receiptSettings()?.returnDays ?: DEFAULT_RETURN_DAYS)
        receipt = opened
        if (justPaid && sale.voidedAt == null) autoPrint(PrintRequest.sale(opened))
    }

    private fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        clearError()
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: IllegalArgumentException) {
                error = invalid.message ?: "Periksa kembali data yang dimasukkan."
            } catch (_: ArithmeticException) {
                error = "Nilai yang dimasukkan terlalu besar."
            } catch (unexpected: Exception) {
                android.util.Log.e("AJT POS", "Operasi gagal", unexpected)
                error = "Operasi gagal. Coba lagi."
            } finally {
                busy = false
            }
        }
    }

    override fun onCleared() {
        database.close()
    }

    internal companion object {
        private const val idleLimitMs = 180_000L
        private const val NUMBER_WAIT_MS = 3_000L
        @Volatile internal var environmentForTest: ReceiptTestEnvironment? = null
    }
}

internal data class ReceiptTestEnvironment(val name: String, val printer: ReceiptPrinter)
