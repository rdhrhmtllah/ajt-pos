package id.ajtelektronik.pos

import android.util.Base64
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class ProductDraft(
    val name: String = "",
    val category: String = "",
    val unit: UnitOfSale = UnitOfSale.PCS,
    val price: String = "",
    val cost: String = "",
    val minimum: String = "0",
    val barcode: String = "",
    val purchaseUnit: String = "",
    val purchaseFactor: String = "",
)

class Staff(rawName: String, account: String? = null) {
    val name = rawName.trim().replace(Regex("\\s+"), " ")
    init { require(name.isNotBlank() && name.length <= 80) { "Nama petugas wajib diisi, maksimal 80 karakter." } }
    /** Nama akun (data terpusat) atau, untuk data lama, "petugas:<nama>". */
    val id: String = account ?: ("petugas:" + name.lowercase(java.util.Locale.ROOT))
}

data class CartLine(val item: StockItem, val quantity: Long) {
    val total: Long get() = lineTotal(quantity, item.price)
}

data class CountedStock(val text: String, val baseline: Long)

enum class StockAdjustment(val label: String) {
    DAMAGED("Rusak"), LOST("Hilang"), INPUT("Salah input"), SCRAP("Sisa potongan kabel"),
    OTHER("Lainnya"), STOCKTAKE("Opname"),
}

class StoreRepository(
    private val database: StoreDatabase,
    private val boot: Int = 0,
    internal val authority: Authority = Authority.Open,
    /** Nomor sementara untuk nota baru (S-<kode HP>-<urut>); null bila HP tidak memakai server pusat. */
    internal val tempNumber: () -> String? = { null },
) {
    private val dao = database.dao()
    val inventory = dao.inventory()
    val categories = dao.categories()
    val units = dao.unitDefs()

    /** Menambah kategori ke master. Bila sudah ada (tanpa membedakan huruf besar kecil), nama yang tersimpan dikembalikan. */
    suspend fun addCategory(raw: String, operator: Staff): String {
        val approver = authority.authorize(Perm.PRODUCTS, "")
        val name = normalizeCategory(raw)
        return database.event("barang", operator.id, approver) {
            dao.category(name) ?: run {
                dao.addCategory(name)
                audit(operator, "kategori:" + name.lowercase(), "Menambah kategori $name", System.currentTimeMillis())
                name
            }
        }
    }

    /** Menambah satuan ke master dengan aturan jumlah bulat atau boleh desimal. */
    suspend fun addUnit(raw: String, decimal: Boolean, operator: Staff): UnitOfSale {
        val approver = authority.authorize(Perm.PRODUCTS, "")
        val label = normalizeUnitLabel(raw)
        return database.event("barang", operator.id, approver) {
            dao.unitDef(label)?.let { return@event UnitOfSale.custom(it.code, it.allowsDecimal) }
            dao.insertUnit(UnitDef(label, decimal))
            audit(operator, "satuan:" + label.lowercase(), "Menambah satuan $label (${if (decimal) "boleh desimal" else "harus bulat"})", System.currentTimeMillis())
            UnitOfSale.custom(label, decimal)
        }
    }
    val sales = dao.sales()
    val audit = dao.audit()
    val operatorCount = dao.operatorCount()
    val staffNames = dao.staffNames()
    fun salesPage(limit: Int) = dao.salesPage(limit)
    fun salesByNumber(query: String, limit: Int) = dao.salesByNumber(query.trim(), limit)
    fun auditPage(limit: Int) = dao.auditPage(limit)
    suspend fun countSales(from: Long, to: Long) = dao.countSales(from, to)
    fun dayTotals(from: Long, to: Long) = dao.dayTotals(from, to)
    fun dayLines(from: Long, to: Long) = dao.dayLines(from, to)
    fun serviceIncome(from: Long, to: Long) = dao.serviceIncome(from, to)

    /** Mengembalikan kode pemulihan yang hanya ditampilkan sekali. */
    suspend fun createOperator(name: String, pin: String): String {
        require(name.isNotBlank()) { "Isi nama pemilik." }
        requireNewPin(pin)
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val code = newRecoveryCode()
        val (recoverySalt, recoveryHash) = recoveryPair(code)
        val operator = Operator(newId(), name.trim(), encode(salt), encode(hash(pin, salt)), recoverySalt, recoveryHash)
        database.withTransaction {
            require(dao.operator() == null) { "Pemilik sudah terdaftar." }
            dao.insertOperator(operator)
            dao.insertAudit(AuditEvent(newId(), operator.id, operator.name, operator.id, "Mendaftarkan PIN pemilik", System.currentTimeMillis()))
        }
        return code
    }

    private suspend fun recoveryPair(code: String): Pair<String, String> {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return encode(salt) to encode(hash(normalizeRecoveryCode(code), salt))
    }

    private suspend fun storeRecovery(note: String): String {
        val code = newRecoveryCode()
        val (salt, digest) = recoveryPair(code)
        database.withTransaction {
            val owner = requireNotNull(dao.operator()) { "Daftarkan pemilik dahulu." }
            dao.updateOperator(owner.copy(recoverySalt = salt, recoveryHash = digest))
            dao.insertAudit(AuditEvent(newId(), owner.id, owner.name, owner.id, note, System.currentTimeMillis()))
        }
        return code
    }

    /** Untuk instalasi lama: dipanggil setelah pemilik masuk dengan PIN. Null bila kode sudah ada. */
    suspend fun issueRecoveryIfMissing(): String? =
        if (dao.operator()?.recoveryHash == null && dao.operator() != null) storeRecovery("Membuat kode pemulihan PIN") else null

    suspend fun regenerateRecovery(pin: String): String {
        authenticate(pin)
        return storeRecovery("Membuat ulang kode pemulihan PIN")
    }

    /** Mengatur ulang PIN dengan kode pemulihan; mengembalikan kode pemulihan baru (kode lama hangus). */
    suspend fun resetPinWithRecovery(code: String, replacement: String): String {
        require(validRecoveryCode(code)) { "Kode pemulihan terdiri dari 12 huruf dan angka." }
        requireNewPin(replacement)
        checkPinDelay()
        val owner = requireNotNull(dao.operator()) { "Daftarkan pemilik dahulu." }
        val recoverySalt = owner.recoverySalt
        val recoveryHash = owner.recoveryHash
        require(recoverySalt != null && recoveryHash != null) { "Belum ada kode pemulihan. Masuk dengan PIN untuk membuatnya." }
        val actual = hash(normalizeRecoveryCode(code), Base64.decode(recoverySalt, Base64.NO_WRAP))
        if (!MessageDigest.isEqual(Base64.decode(recoveryHash, Base64.NO_WRAP), actual)) {
            recordFailedPin()
            throw IllegalArgumentException("Kode pemulihan salah.")
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val newHash = encode(hash(replacement, salt))
        val next = newRecoveryCode()
        val (nextSalt, nextDigest) = recoveryPair(next)
        database.withTransaction {
            require(dao.operator() == owner) { "Data pemilik berubah. Coba lagi." }
            dao.updateOperator(owner.copy(pinSalt = encode(salt), pinHash = newHash, recoverySalt = nextSalt, recoveryHash = nextDigest))
            dao.attempts(PinAttempts())
            dao.insertAudit(AuditEvent(newId(), owner.id, owner.name, owner.id, "Mengatur ulang PIN dengan kode pemulihan", System.currentTimeMillis()))
        }
        return next
    }

    /** Membatalkan nota hari yang sama: stok kembali, nota tetap tersimpan dengan tanda batal. */
    suspend fun voidSale(
        id: String, reason: String, pin: String, operator: Staff,
        now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.of("Asia/Jakarta"),
        forceApproval: Boolean = false,
    ) {
        require(reason.isNotBlank()) { "Isi alasan pembatalan nota." }
        val approver = if (forceApproval) authority.approve(Perm.VOID, pin) else authority.authorize(Perm.VOID, pin)
        database.event("batal", operator.id, approver) {
            val sale = requireNotNull(dao.sale(id)) { "Nota tidak ditemukan." }
            if (sale.voidedAt != null) {
                require(sale.voidReason == reason.trim()) { "Nota sudah dibatalkan." }
                return@event
            }
            fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
            require(day(sale.createdAt) == day(now)) { "Pembatalan hanya untuk nota hari yang sama. Pakai Retur barang untuk nota lama." }
            require(database.cash().returnsNow(id).isEmpty()) { "Nota yang sudah ada returnya tidak bisa dibatalkan." }
            for (line in dao.saleLines(id)) {
                dao.insertMovement(StockMovement(newId(), line.productId, line.quantity, "BATAL JUAL", id, operator.id, now))
            }
            require(dao.markVoid(id, now, reason.trim(), operator.name) == 1) { "Nota sudah dibatalkan." }
            audit(operator, id, "Membatalkan nota ${moneyLabel(sale.total)}: ${reason.trim()}", now)
        }
    }

    suspend fun checkPinDelay() {
        val attempts = dao.attempts() ?: return
        val remaining = pinWaitMillis(attempts.failures, attempts.retryAfter, boot,
            android.os.SystemClock.elapsedRealtime(), System.currentTimeMillis())
        require(remaining == 0L) { "Tunggu ${(remaining + 999) / 1000} detik sebelum mencoba PIN lagi." }
    }

    suspend fun matches(owner: Operator, pin: String): Boolean {
        if (!validExistingPin(pin)) return false
        val actual = hash(pin, Base64.decode(owner.pinSalt, Base64.NO_WRAP))
        return MessageDigest.isEqual(Base64.decode(owner.pinHash, Base64.NO_WRAP), actual)
    }

    /** Kode pemulihan sebagai pengganti PIN (dipakai saat memulihkan cadangan). Kode tidak dihanguskan. */
    suspend fun matchesRecovery(owner: Operator, code: String): Boolean {
        val salt = owner.recoverySalt
        val digest = owner.recoveryHash
        if (salt == null || digest == null || !validRecoveryCode(code)) return false
        val actual = hash(normalizeRecoveryCode(code), Base64.decode(salt, Base64.NO_WRAP))
        return MessageDigest.isEqual(Base64.decode(digest, Base64.NO_WRAP), actual)
    }

    suspend fun recordFailedPin() = database.withTransaction {
        checkPinDelay()
        val failures = ((dao.attempts()?.failures ?: 0) + 1).coerceAtMost(10)
        val deadline = pinDeadline(failures, boot, android.os.SystemClock.elapsedRealtime())
        dao.attempts(PinAttempts(failures = failures, retryAfter = deadline))
    }

    suspend fun authenticate(pin: String): Operator {
        require(validExistingPin(pin)) { "Masukkan PIN pemilik." }
        checkPinDelay()
        val owner = requireNotNull(dao.operator()) { "Daftarkan pemilik dahulu." }
        if (!matches(owner, pin)) {
            recordFailedPin()
            throw IllegalArgumentException("PIN salah.")
        }
        database.withTransaction {
            checkPinDelay()
            require(dao.operator() == owner) { "PIN telah berubah. Coba lagi." }
            if ((dao.attempts()?.failures ?: 0) > 0) dao.attempts(PinAttempts())
        }
        return owner
    }

    suspend fun changePin(previous: String, replacement: String) {
        val owner = authenticate(previous)
        requireNewPin(replacement)
        require(previous != replacement) { "Pilih PIN yang berbeda." }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val updated = owner.copy(pinSalt = encode(salt), pinHash = encode(hash(replacement, salt)))
        database.withTransaction {
            require(dao.operator() == owner) { "PIN telah berubah. Coba lagi." }
            dao.updateOperator(updated)
            dao.insertAudit(AuditEvent(newId(), owner.id, owner.name, owner.id, "Mengganti PIN pemilik", System.currentTimeMillis()))
        }
    }

    suspend fun saveProduct(productId: String?, draft: ProductDraft, pin: String, operator: Staff) {
        require(draft.name.isNotBlank() && draft.category.isNotBlank()) { "Isi nama dan kategori barang." }
        val approver = authority.authorize(Perm.PRODUCTS, pin)
        // Aturan bulat/desimal selalu diambil dari master, bukan dari nilai yang dikirim layar.
        val unit = UnitOfSale.builtIns.firstOrNull { it.name == draft.unit.name }
            ?: dao.unitDef(draft.unit.name)?.let { UnitOfSale.custom(it.code, it.allowsDecimal) }
            ?: throw IllegalArgumentException("Satuan ${draft.unit.label} belum terdaftar. Tambahkan satuan dahulu.")
        val factor = draft.purchaseFactor.takeIf { it.isNotBlank() }?.let { quantity(it, unit) }
        val purchaseUnit = draft.purchaseUnit.trim().ifEmpty { null }
        require((purchaseUnit == null) == (factor == null)) { "Isi satuan beli dan konversinya bersamaan." }
        val minimum = quantity(draft.minimum, unit, allowZero = true)
        val product = Product(
            productId ?: newId(), draft.name.trim(), normalizeCategory(draft.category), unit.name,
            rupiah(draft.price), rupiah(draft.cost), minimum,
            draft.barcode.trim().ifEmpty { null }, purchaseUnit, factor,
        )
        database.event("barang", operator.id, approver) {
            require(product.barcode == null || dao.matchingBarcode(product.barcode, product.id) == 0) {
                "Barcode sudah dipakai barang lain."
            }
            require(dao.matchingName(product.name, product.id) == 0) { "Nama barang sudah dipakai barang lain." }
            dao.addCategory(product.category)
            val time = System.currentTimeMillis()
            if (productId == null) {
                dao.insertProduct(product)
                audit(operator, product.id, "Menambah barang ${product.name}", time)
            } else {
                val previous = requireNotNull(dao.item(productId)) { "Barang tidak ditemukan." }.asProduct()
                require(previous.unit == product.unit) { "Satuan jual barang yang sudah dibuat tidak bisa diubah." }
                if (previous != product) {
                    dao.updateProduct(product)
                    val changes = buildList {
                        if (previous.name != product.name) add("nama ${previous.name} → ${product.name}")
                        if (previous.category != product.category) add("kategori ${previous.category} → ${product.category}")
                        if (previous.price != product.price) add("harga jual ${moneyLabel(previous.price)} → ${moneyLabel(product.price)}")
                        if (previous.averageCost != product.averageCost) add("modal ${moneyLabel(previous.averageCost)} → ${moneyLabel(product.averageCost)}")
                        if (previous.minimum != product.minimum) add("stok minimum ${quantityLabel(previous.minimum)} → ${quantityLabel(product.minimum)}")
                        if (previous.barcode != product.barcode) add("barcode")
                        if (previous.purchaseUnit != product.purchaseUnit || previous.purchaseFactor != product.purchaseFactor) add("konversi satuan beli")
                    }
                    audit(operator, product.id, "Mengubah ${product.name}: ${changes.joinToString()}", time)
                }
            }
        }
    }

    class ImportResult(val created: Int, val updated: Int, val skipped: Int, val alreadyDone: Boolean = false)

    /**
     * Impor barang dan stok awal dalam satu transaksi. Stok awal hanya untuk barang baru dan dicatat sebagai
     * pergerakan "STOK AWAL" dengan modal per satuan sebagai modal rata-rata awal. Idempoten per requestId.
     */
    suspend fun importProducts(
        rows: List<ImportRow>, mode: ExistingMode, fileName: String, errorRows: Int, requestId: String, pin: String,
        operator: Staff, onProgress: (Int) -> Unit = {},
    ): ImportResult {
        require(rows.isNotEmpty()) { "Tidak ada baris valid untuk diimpor." }
        require(rows.size <= IMPORT_MAX_ROWS) { "Lebih dari $IMPORT_MAX_ROWS baris." }
        val approver = authority.authorize(Perm.PRODUCTS, pin)
        return database.event("barang", operator.id, approver) {
            if (dao.hasAudit(requestId)) return@event ImportResult(0, 0, 0, alreadyDone = true)
            val plan = planImport(rows, dao.allProducts())
            require(plan.errors.isEmpty()) {
                "Data barang berubah sejak pratinjau (baris ${plan.errors.first().line}: ${plan.errors.first().reason}). Buka berkas lagi."
            }
            val time = System.currentTimeMillis()
            val products = plan.create.map { row ->
                Product(newId(), row.name, row.category, row.unit.name, row.price, row.cost, row.minimum, row.barcode, null, null) to row
            }
            (plan.create.map { it.category } + if (mode == ExistingMode.UPDATE) plan.update.map { it.second.category } else emptyList())
                .distinctBy { it.lowercase() }.forEach { dao.addCategory(it) }
            var done = 0
            for (chunk in products.chunked(500)) {
                dao.insertProducts(chunk.map { it.first })
                dao.insertMovements(chunk.filter { it.second.stock > 0 }.map { (product, row) ->
                    StockMovement(newId(), product.id, row.stock, "STOK AWAL", requestId, operator.id, time)
                })
                done += chunk.size
                onProgress(done)
            }
            var updated = 0
            val audits = ArrayList<AuditEvent>()
            if (mode == ExistingMode.UPDATE) for ((row, old) in plan.update) {
                if (old.price == row.price && old.minimum == row.minimum) continue
                dao.updateProduct(old.copy(price = row.price, minimum = row.minimum))
                updated++
                audits.add(AuditEvent(newId(), operator.id, operator.name, old.id,
                    "Impor memperbarui ${old.name}: harga jual ${moneyLabel(old.price)} → ${moneyLabel(row.price)}, stok minimum ${quantityLabel(old.minimum)} → ${quantityLabel(row.minimum)}", time))
            }
            val skipped = plan.update.size - updated
            audits.add(AuditEvent(newId(), operator.id, operator.name, requestId,
                "Impor barang dari $fileName: ${products.size} baru, $updated diperbarui, $skipped dilewati, $errorRows baris error dilewati", time))
            dao.insertAudits(audits)
            ImportResult(products.size, updated, skipped)
        }
    }

    suspend fun adjustStock(counts: Map<String, CountedStock>, reason: StockAdjustment, note: String, pin: String, requestId: String, operator: Staff) {
        require(counts.isNotEmpty()) { "Isi jumlah fisik minimal satu barang." }
        require(reason != StockAdjustment.OTHER || note.isNotBlank()) { "Isi keterangan koreksi." }
        val approver = authority.authorize(Perm.STOCK_FIX, pin)
        database.event("stok_koreksi", operator.id, approver) {
            val reference = requestId
            val payload = org.json.JSONArray().put(reason.name).put(note.trim()).put(operator.id)
            for ((id, entry) in counts.toSortedMap()) {
                payload.put(id).put(entry.baseline).put(entry.text.trim())
            }
            val signature = UUID.nameUUIDFromBytes((requestId + payload.toString()).toByteArray()).toString()
            if (dao.hasAudit(reference)) {
                require(dao.hasAuditId(signature)) { "Nomor koreksi sudah dipakai dengan hitungan berbeda." }
                return@event
            }
            var first = true
            val time = System.currentTimeMillis()
            for ((id, count) in counts) {
                val product = requireNotNull(dao.item(id)) { "Barang tidak ditemukan." }
                val actual = quantity(count.text, product.unitOfSale, allowZero = true)
                val delta = Math.subtractExact(actual, count.baseline)
                val resulting = Math.addExact(product.stock, delta)
                require(resulting >= product.reserved) { "Hitung ulang ${product.name}. Sisa setelah koreksi kurang dari stok yang ditahan untuk servis." }
                if (delta != 0L) {
                    val kind = if (reason == StockAdjustment.STOCKTAKE) "OPNAME" else "KOREKSI"
                    dao.insertMovement(StockMovement(newId(), id, delta, kind, reference, operator.id, time))
                }
                val result = "${quantityLabel(product.stock)} → ${quantityLabel(resulting)} ${product.unitOfSale.label} (hitungan ${quantityLabel(actual)}, acuan ${quantityLabel(count.baseline)})"
                val description = "${reason.label} ${product.name}: $result"
                dao.insertAudit(AuditEvent(if (first) signature else newId(), operator.id, operator.name, reference,
                    if (note.isBlank()) description else "$description · ${note.trim()}", time))
                first = false
            }
        }
    }

    suspend fun receiveStock(
        productId: String, amount: String, inPurchaseUnit: Boolean, paid: String, supplier: String, operator: Staff, requestId: String,
        confirmed: Boolean = false, pin: String = "",
    ) {
        val amountPaid = rupiah(paid)
        var approver = authority.authorize(Perm.STOCK_IN, pin)
        run {
            val product = requireNotNull(dao.item(productId)) { "Barang tidak ditemukan." }
            val units = if (inPurchaseUnit) convertedQuantity(amount, requireNotNull(product.purchaseFactor) { "Konversi belum diatur." })
                else quantity(amount, product.unitOfSale)
            when (receiptCostCheck(product.averageCost, units, amountPaid)) {
                CostCheck.OK -> {}
                CostCheck.CONFIRM -> require(confirmed) { "Harga beli menyimpang dari modal. Periksa lalu centang konfirmasi." }
                CostCheck.OWNER -> {
                    require(confirmed) { "Harga beli Rp0 atau jauh dari modal. Periksa lalu centang konfirmasi." }
                    approver = authority.authorize(Perm.PRODUCTS, pin) ?: approver
                }
            }
        }
        database.event("stok_masuk", operator.id, approver) {
            val product = requireNotNull(dao.item(productId)) { "Barang tidak ditemukan." }
            val received = if (inPurchaseUnit) {
                val factor = requireNotNull(product.purchaseFactor) { "Konversi belum diatur." }
                convertedQuantity(amount, factor)
            } else {
                quantity(amount, product.unitOfSale)
            }
            val id = requestId
            dao.receipt(id)?.let { previous ->
                require(previous.productId == productId && previous.quantity == received &&
                    previous.amountPaid == amountPaid && previous.supplier.orEmpty() == supplier.trim()) {
                    "Nomor penerimaan sudah digunakan untuk data berbeda."
                }
                return@event
            }
            val time = System.currentTimeMillis()
            dao.insertReceipt(StockReceipt(id, productId, received, amountPaid,
                supplier.trim().ifEmpty { null }, operator.id, time, priorCost = product.averageCost))
            dao.insertMovement(StockMovement(newId(), productId, received, "MASUK", id, operator.id, time))
            dao.updateCost(productId, averageCost(product.stock, product.averageCost, received, amountPaid))
            audit(operator, id, "Barang masuk: ${product.name} +${quantityLabel(received)} ${product.unitOfSale.label}", time)
        }
    }

    suspend fun reverseReceipt(id: String, reason: String, pin: String, operator: Staff) {
        require(reason.isNotBlank()) { "Isi alasan pembatalan penerimaan." }
        val approver = authority.authorize(Perm.STOCK_IN, pin)
        database.event("stok_masuk", operator.id, approver) {
            val receipt = requireNotNull(dao.receipt(id)) { "Penerimaan tidak ditemukan." }
            if (receipt.reversalReason == reason.trim()) return@event
            require(receipt.reversalReason == null) { "Penerimaan sudah dibatalkan." }
            val item = requireNotNull(dao.item(receipt.productId))
            val previous = requireNotNull(receipt.priorCost) { "Penerimaan lama belum menyimpan modal sebelumnya. Gunakan koreksi stok dan modal." }
            require(dao.lastMovement(item.id)?.referenceId == id && item.available >= receipt.quantity &&
                averageCost(item.stock - receipt.quantity, previous, receipt.quantity, receipt.amountPaid) == item.averageCost) {
                "Stok atau modal sudah berubah. Periksa riwayat, lalu gunakan koreksi stok dan modal."
            }
            val now = System.currentTimeMillis()
            dao.insertMovement(StockMovement(newId(), item.id, -receipt.quantity, "BATAL MASUK", id, operator.id, now))
            dao.updateCost(item.id, previous)
            dao.updateReceipt(receipt.copy(reversalReason = reason.trim()))
            audit(operator, id, "Membatalkan penerimaan ${item.name}: ${reason.trim()}", now)
        }
    }

    /** [cash] hanya dipakai untuk tunai; QRIS dan transfer selalu dicatat pas sebesar total. */
    suspend fun checkout(
        cart: List<CartLine>, discount: Long, reason: String, cash: Long, pin: String, requestId: String, operator: Staff,
        method: String = CASH_METHOD,
    ): Pair<Sale, List<SaleLine>> {
        require(cart.isNotEmpty()) { "Keranjang masih kosong." }
        requireMethod(method)
        require(cart.map { it.item.id }.distinct().size == cart.size) { "Ada barang ganda dalam keranjang." }
        var approver = authority.authorize(Perm.SELL, "")
        return database.event("jual", operator.id, null) {
            val id = requestId
            dao.sale(id)?.let { prior ->
                val lines = dao.saleLines(id)
                val ordered = cart.associate { it.item.id to (it.quantity to it.item.price) }
                require(lines.associate { it.productId to (it.quantity to it.price) } == ordered &&
                    prior.discount == discount && prior.paymentMethod == method && (method != CASH_METHOD || prior.cashReceived == cash) &&
                    prior.discountReason.orEmpty() == (if (discount > 0) reason.trim() else "")) {
                    "Nomor penjualan sudah digunakan untuk data berbeda."
                }
                return@event prior to lines
            }
            val time = System.currentTimeMillis()
            val lines = cart.map { (item, amount) ->
                val current = requireNotNull(dao.item(item.id)) { "Barang tidak ditemukan." }
                require(amount in 1..current.available) { "Stok ${current.name} tidak cukup." }
                require(current.unitOfSale.decimal || amount % 100 == 0L) { "Jumlah ${current.unitOfSale.label} harus bulat." }
                require(current.price == item.price) { "Harga ${current.name} sudah berubah. Tambahkan ulang barang." }
                SaleLine(newId(), id, current.id, current.name, amount, current.unit, current.price,
                    current.averageCost, lineTotal(amount, current.price))
            }
            val subtotal = lines.fold(0L) { sum, line -> Math.addExact(sum, line.total) }
            approver = authority.discount(discount, subtotal, pin) ?: approver
            approver?.let { setEventApprover(it) }
            val total = totalAfterDiscount(subtotal, discount, reason)
            val received = if (method == CASH_METHOD) cash else total
            require(received >= total) { "Uang diterima masih kurang." }
            val sale = Sale(id, operator.id, operator.name, time, subtotal, discount,
                reason.trim().takeIf { discount > 0 }, total, received, method, tempNumber = tempNumber())
            dao.insertSale(sale)
            dao.insertLines(lines)
            for (line in lines) {
                dao.insertMovement(StockMovement(newId(), line.productId, -line.quantity,
                    "PENJUALAN", id, operator.id, time))
            }
            audit(operator, id, "Penjualan ${method.lowercase()} ${moneyLabel(total)}", time)
            if (discount > 0) audit(operator, id, "Potongan ${moneyLabel(discount)}: ${reason.trim()}", time)
            sale to lines
        }
    }

    suspend fun saleLines(saleId: String) = dao.saleLines(saleId)

    /** Penyetuju diketahui di tengah peristiwa (diskon dihitung dari harga terkini): catat di peristiwa yang sedang terbuka. */
    private fun setEventApprover(user: String) {
        if (!SyncSchema.installed) return
        database.openHelper.writableDatabase.execSQL("UPDATE SyncEvent SET approver = ? WHERE open = 1", arrayOf<Any?>(user))
    }

    private suspend fun audit(operator: Staff, referenceId: String, what: String, time: Long) {
        dao.insertAudit(AuditEvent(newId(), operator.id, operator.name, referenceId, what, time))
    }

    private fun newId(): String = UUID.randomUUID().toString()
    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private suspend fun hash(pin: String, salt: ByteArray): ByteArray = withContext(Dispatchers.Default) {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)
        try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
