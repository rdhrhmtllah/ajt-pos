package id.ajtelektronik.pos

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import java.math.BigInteger
import java.time.Instant
import java.util.UUID

const val QRIS_METHOD = "QRIS"
const val TRANSFER_METHOD = "Transfer"
val PAYMENT_METHODS = listOf(CASH_METHOD, QRIS_METHOD, TRANSFER_METHOD)

/** Batas retur bila toko belum mengaturnya di web admin. */
const val DEFAULT_RETURN_DAYS = 7L

/** Jenis uang masuk/keluar di luar penjualan dan pengambilan servis (sama dengan server, lihat admin-server/src/kas.rs). */
enum class CashKind(val key: String, val label: String, val incoming: Boolean = false) {
    IN("MASUK", "Uang masuk", true),
    OUT("KELUAR", "Uang keluar"),
    DEPOSIT("SETOR", "Setoran ke pemilik"),
    DOWN_PAYMENT("DP", "DP servis", true),
    DOWN_PAYMENT_BACK("DP_KEMBALI", "DP dikembalikan"),
    RETURN("RETUR", "Retur barang"),
    SERVICE_BACK("RETUR_SERVIS", "Uang servis dikembalikan");

    companion object {
        fun label(key: String) = entries.firstOrNull { it.key == key }?.label ?: key
    }
}

/** Catatan uang: [amount] positif = masuk, negatif = keluar. Hanya ditambah, tidak pernah diubah. */
@Entity(indices = [Index("referenceId"), Index("createdAt")])
data class CashEntry(
    @PrimaryKey val id: String,
    val kind: String,
    val amount: Long,
    val method: String,
    val referenceId: String?,
    val note: String?,
    val operatorId: String,
    val operatorName: String,
    val createdAt: Long,
)

/** Hitungan uang fisik di laci toko (satu laci untuk semua HP). [expected] = saldo sistem di HP ini saat dihitung. */
@Entity(indices = [Index("createdAt")])
data class CashCount(
    @PrimaryKey val id: String,
    val counted: Long,
    val expected: Long,
    val note: String?,
    val operatorId: String,
    val operatorName: String,
    val createdAt: Long,
)

/** Retur satu baris nota. [groupId] sama untuk barang yang diretur bersamaan. [resellable] = kembali ke stok. */
@Entity(indices = [Index("saleId"), Index("createdAt")])
data class SaleReturn(
    @PrimaryKey val id: String,
    val groupId: String,
    val saleId: String,
    val saleLineId: String,
    val productId: String,
    val productName: String,
    val quantity: Long,
    val amount: Long,
    val resellable: Boolean,
    val reason: String,
    val operatorId: String,
    val operatorName: String,
    val createdAt: Long,
)

data class ReturnItem(val lineId: String, val quantity: Long, val resellable: Boolean)

/** Gerak uang tunai di laci. Nota batal = uang keluar saat dibatalkan; servis hanya sisa setelah DP. */
private const val CASH_MOVES = """(
    SELECT createdAt AS at, total AS amount FROM Sale WHERE paymentMethod = 'Tunai' COLLATE NOCASE
    UNION ALL SELECT voidedAt, -total FROM Sale WHERE paymentMethod = 'Tunai' COLLATE NOCASE AND voidedAt IS NOT NULL
    UNION ALL SELECT t.pickedAt, COALESCE(t.price, 0) - COALESCE((SELECT SUM(e.amount) FROM CashEntry e
        WHERE e.referenceId = t.id AND e.kind IN ('DP', 'DP_KEMBALI')), 0)
        FROM Ticket t WHERE t.stage = 'COLLECTED' AND t.cancelled = 0 AND t.pickedAt IS NOT NULL
        AND COALESCE(t.paymentMethod, 'Tunai') = 'Tunai' COLLATE NOCASE
    UNION ALL SELECT createdAt, amount FROM CashEntry WHERE method = 'Tunai' COLLATE NOCASE)"""
private const val LAST_COUNT = "COALESCE((SELECT MAX(createdAt) FROM CashCount), -1)"
private const val EXPECTED = "SELECT COALESCE((SELECT counted FROM CashCount ORDER BY createdAt DESC, id DESC LIMIT 1), 0) + " +
    "COALESCE((SELECT SUM(amount) FROM $CASH_MOVES WHERE at > $LAST_COUNT), 0)"
private const val HELD = "SELECT COALESCE(SUM(amount), 0) FROM CashEntry WHERE referenceId = :ticket AND kind IN ('DP', 'DP_KEMBALI')"
private const val REFUNDED = "SELECT COALESCE(-SUM(amount), 0) FROM CashEntry WHERE referenceId = :ticket AND kind = 'RETUR_SERVIS'"

@Dao
interface CashDao {
    @Query(EXPECTED) fun expected(): Flow<Long>
    @Query(EXPECTED) suspend fun expectedNow(): Long
    @Query("SELECT EXISTS(SELECT 1 FROM $CASH_MOVES WHERE at > $LAST_COUNT AND at < :before AND amount != 0)")
    fun uncounted(before: Long): Flow<Boolean>
    @Query("SELECT * FROM CashCount ORDER BY createdAt DESC, id DESC LIMIT 1") fun lastCount(): Flow<CashCount?>
    @Query("SELECT * FROM CashCount ORDER BY createdAt DESC, id DESC LIMIT 1") suspend fun lastCountNow(): CashCount?
    @Query("SELECT * FROM CashCount WHERE id = :id") suspend fun count(id: String): CashCount?
    @Query("SELECT * FROM CashEntry WHERE id = :id") suspend fun entry(id: String): CashEntry?
    @Query("SELECT * FROM CashEntry WHERE createdAt >= :from ORDER BY createdAt DESC, id") fun entries(from: Long): Flow<List<CashEntry>>
    @Query(HELD) fun held(ticket: String): Flow<Long>
    @Query(HELD) suspend fun heldNow(ticket: String): Long
    /** DP yang dipegang tepat sebelum [before]: yang dipotong dari tagihan di struk pengambilan. */
    @Query("$HELD AND createdAt < :before") suspend fun heldBefore(ticket: String, before: Long): Long
    @Query(REFUNDED) fun refunded(ticket: String): Flow<Long>
    @Query(REFUNDED) suspend fun refundedNow(ticket: String): Long
    @Query("SELECT * FROM SaleReturn WHERE saleId = :sale ORDER BY createdAt, id") fun returns(sale: String): Flow<List<SaleReturn>>
    @Query("SELECT * FROM SaleReturn WHERE saleId = :sale ORDER BY createdAt, id") suspend fun returnsNow(sale: String): List<SaleReturn>
    @Query("SELECT * FROM SaleReturn WHERE groupId = :group") suspend fun returnsOf(group: String): List<SaleReturn>
    @Query("SELECT DISTINCT saleId FROM SaleReturn") fun returnedSales(): Flow<List<String>>
    @Insert suspend fun insert(entry: CashEntry)
    @Insert suspend fun insert(count: CashCount)
    @Insert suspend fun insert(returned: SaleReturn)
}

/** Bagian uang nota untuk [quantity] dari satu baris setelah potongan nota, dibulatkan ke bawah (sama dengan server). */
internal fun paidShare(line: SaleLine, quantity: Long, sale: Sale): Long {
    if (line.quantity <= 0 || sale.subtotal <= 0) return 0
    fun b(v: Long) = BigInteger.valueOf(v)
    return (b(line.total) * b(quantity) * b(sale.total) / (b(line.quantity) * b(sale.subtotal))).toLong()
}

/** Uang yang dikembalikan bila [quantity] dari [line] diretur, setelah retur sebelumnya [prior]. */
internal fun returnAmount(sale: Sale, line: SaleLine, prior: List<SaleReturn>, quantity: Long): Long {
    val before = prior.filter { it.saleLineId == line.id }
    return paidShare(line, before.sumOf { it.quantity } + quantity, sale) - before.sumOf { it.amount }
}

internal fun requireMethod(method: String) = require(method in PAYMENT_METHODS) { "Cara bayar tidak dikenal." }

internal fun returnAllowed(sale: Sale, days: Long, now: Long): Boolean {
    fun day(t: Long) = Instant.ofEpochMilli(t).atZone(storeZone).toLocalDate().toEpochDay()
    return day(now) - day(sale.createdAt) <= days
}

class CashRepository(private val db: StoreDatabase, private val store: StoreRepository) {
    private val dao = db.cash()
    fun expected() = dao.expected()
    fun lastCount() = dao.lastCount()
    /** Ada uang tunai yang bergerak sebelum [before] dan belum dihitung (dipakai untuk hari yang sudah lewat). */
    fun uncounted(before: Long) = dao.uncounted(before)
    fun entries(from: Long) = dao.entries(from)
    fun held(ticket: String) = dao.held(ticket)
    fun refunded(ticket: String) = dao.refunded(ticket)
    fun returns(sale: String) = dao.returns(sale)
    fun returnedSales() = dao.returnedSales()

    /** Catat uang fisik di laci. Hasil: selisih dari saldo sistem, atau null bila ini hitungan pertama (modal awal). */
    suspend fun count(counted: Long, note: String, requestId: String, operator: Staff): Long? {
        require(counted >= 0) { "Isi jumlah uang di laci." }
        store.authority.authorize(Perm.CASH, "")
        return db.event("kas", operator.id) {
            dao.count(requestId)?.let { return@event it.counted - it.expected }
            val first = dao.lastCountNow() == null
            val expected = if (first) counted else dao.expectedNow()
            dao.insert(CashCount(requestId, counted, expected, note.trim().ifEmpty { null }, operator.id, operator.name, System.currentTimeMillis()))
            audit(operator, requestId, if (first) "Modal awal laci ${moneyLabel(counted)}" else
                "Hitung laci ${moneyLabel(counted)} · " + differenceLabel(counted - expected))
            if (first) null else counted - expected
        }
    }

    /** Uang masuk, uang keluar, atau setoran. [amount] selalu positif; arahnya mengikuti [kind]. */
    suspend fun entry(kind: CashKind, amount: Long, note: String, requestId: String, operator: Staff) {
        require(kind == CashKind.IN || kind == CashKind.OUT || kind == CashKind.DEPOSIT) { "Jenis catatan kas tidak sesuai." }
        require(kind == CashKind.DEPOSIT || note.isNotBlank()) { "Isi keterangan ${kind.label.lowercase()}." }
        store.authority.authorize(Perm.CASH, "")
        db.event("kas", operator.id) { add(kind, amount, CASH_METHOD, null, note, requestId, operator) }
    }

    suspend fun deposit(ticket: String, amount: Long, method: String, requestId: String, operator: Staff) {
        store.authority.authorize(Perm.SERVICE_IN, "")
        db.event("servis", operator.id) {
            val t = requireNotNull(db.repairs().ticket(ticket)) { "Tiket tidak ditemukan." }
            require(t.stage != Stage.COLLECTED.name && !t.cancelled) { "Servis ini sudah selesai atau batal, DP tidak bisa ditambah." }
            require(t.price == null || dao.heldNow(ticket) + amount <= t.price) { "DP melebihi harga servis." }
            add(CashKind.DOWN_PAYMENT, amount, method, ticket, "", requestId, operator)
        }
    }

    /** Kembalikan seluruh DP yang masih dipegang (servis batal atau ditutup tanpa pengambilan). */
    suspend fun returnDeposit(ticket: String, method: String, requestId: String, operator: Staff) {
        store.authority.authorize(Perm.SERVICE_OUT, "")
        db.event("servis", operator.id) {
            if (dao.entry(requestId) != null) return@event
            val t = requireNotNull(db.repairs().ticket(ticket)) { "Tiket tidak ditemukan." }
            require(t.stage != Stage.COLLECTED.name || t.cancelled) { "DP sudah dipakai membayar servis ini." }
            val held = dao.heldNow(ticket)
            require(held > 0) { "Tidak ada DP yang perlu dikembalikan." }
            add(CashKind.DOWN_PAYMENT_BACK, held, method, ticket, "", requestId, operator)
        }
    }

    suspend fun refundService(ticket: String, amount: Long, reason: String, method: String, requestId: String, operator: Staff) {
        require(reason.isNotBlank()) { "Isi alasan pengembalian uang." }
        store.authority.authorize(Perm.RETURN, "")
        db.event("retur", operator.id) {
            if (dao.entry(requestId) != null) return@event
            val t = requireNotNull(db.repairs().ticket(ticket)) { "Tiket tidak ditemukan." }
            require(t.stage == Stage.COLLECTED.name && !t.cancelled) { "Servis ini belum diambil atau batal." }
            require(dao.refundedNow(ticket) + amount <= (t.price ?: 0)) { "Uang yang dikembalikan melebihi yang dibayar." }
            add(CashKind.SERVICE_BACK, amount, method, ticket, reason, requestId, operator)
        }
    }

    /** Retur barang dari nota. Hasil: uang yang dikembalikan ke pelanggan. */
    suspend fun returnSale(saleId: String, items: List<ReturnItem>, reason: String, method: String, requestId: String, operator: Staff,
                           now: Long = System.currentTimeMillis()): Long {
        require(reason.isNotBlank()) { "Isi alasan retur." }
        val chosen = items.filter { it.quantity > 0 }
        require(chosen.isNotEmpty()) { "Pilih barang yang diretur." }
        requireMethod(method)
        store.authority.authorize(Perm.RETURN, "")
        return db.event("retur", operator.id) {
            dao.returnsOf(requestId).takeIf { it.isNotEmpty() }?.let { done -> return@event done.sumOf { it.amount } }
            val sale = requireNotNull(db.dao().sale(saleId)) { "Nota tidak ditemukan." }
            require(sale.voidedAt == null) { "Nota ini sudah dibatalkan, tidak bisa diretur." }
            val days = db.dao().receiptSettings()?.returnDays ?: DEFAULT_RETURN_DAYS
            require(returnAllowed(sale, days, now)) { "Batas retur $days hari sudah lewat untuk nota ini." }
            val lines = db.dao().saleLines(saleId).associateBy { it.id }
            val prior = dao.returnsNow(saleId).toMutableList()
            var refund = 0L
            for (item in chosen) {
                val line = requireNotNull(lines[item.lineId]) { "Barang tidak ada di nota ini." }
                require(prior.filter { it.saleLineId == line.id }.sumOf { it.quantity } + item.quantity <= line.quantity) {
                    "Jumlah retur ${line.productName} melebihi yang dibeli."
                }
                val amount = returnAmount(sale, line, prior, item.quantity)
                val row = SaleReturn(newId(), requestId, saleId, line.id, line.productId, line.productName, item.quantity, amount, item.resellable,
                    reason.trim(), operator.id, operator.name, now)
                dao.insert(row)
                prior += row
                if (item.resellable) db.dao().insertMovement(StockMovement(newId(), line.productId, item.quantity, "RETUR", saleId, operator.id, now))
                refund += amount
                audit(operator, saleId, "Retur ${line.productName} ${quantityLabel(item.quantity)} ${UnitOfSale.of(line.unit).label}" +
                    (if (item.resellable) " (kembali ke stok)" else " (rusak)") + ": ${reason.trim()}")
            }
            if (refund > 0) add(CashKind.RETURN, refund, method, saleId, reason, newId(), operator, now)
            refund
        }
    }

    /** Dipanggil di dalam peristiwa yang sedang berjalan. */
    internal suspend fun add(kind: CashKind, amount: Long, method: String, reference: String?, note: String, id: String, operator: Staff,
                             now: Long = System.currentTimeMillis()) = db.addCash(kind, amount, method, reference, note, id, operator, now)

    private suspend fun audit(operator: Staff, reference: String, text: String) =
        db.dao().insertAudit(AuditEvent(newId(), operator.id, operator.name, reference, text, System.currentTimeMillis()))

    private fun newId() = UUID.randomUUID().toString()
}

internal fun differenceLabel(difference: Long) = when {
    difference < 0 -> "kurang ${moneyLabel(-difference)}"
    difference > 0 -> "lebih ${moneyLabel(difference)}"
    else -> "pas"
}

/** Tambah satu catatan uang beserta lognya, di dalam peristiwa yang sedang berjalan. [amount] selalu positif. Aman diulang dengan [id] sama. */
internal suspend fun StoreDatabase.addCash(kind: CashKind, amount: Long, method: String, reference: String?, note: String, id: String,
                                           operator: Staff, now: Long = System.currentTimeMillis()) {
    require(amount > 0) { "Isi jumlah uang." }
    requireMethod(method)
    if (cash().entry(id) != null) return
    cash().insert(CashEntry(id, kind.key, if (kind.incoming) amount else -amount, method, reference, note.trim().ifEmpty { null },
        operator.id, operator.name, now))
    dao().insertAudit(AuditEvent(UUID.randomUUID().toString(), operator.id, operator.name, reference ?: id,
        "${reference?.takeIf { kind == CashKind.DOWN_PAYMENT || kind == CashKind.DOWN_PAYMENT_BACK || kind == CashKind.SERVICE_BACK }?.let { "$it · " }.orEmpty()}" +
            "${kind.label} ${moneyLabel(amount)} (${method.lowercase()})" + if (note.isBlank()) "" else ": ${note.trim()}", now))
}
