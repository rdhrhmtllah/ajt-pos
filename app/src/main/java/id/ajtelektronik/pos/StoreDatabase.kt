package id.ajtelektronik.pos

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity
data class Operator(
    @PrimaryKey val id: String,
    val name: String,
    val pinSalt: String,
    val pinHash: String,
    val recoverySalt: String? = null,
    val recoveryHash: String? = null,
)

@Entity(indices = [Index(value = ["barcode"], unique = true)])
data class Product(
    @PrimaryKey val id: String,
    val name: String,
    val category: String,
    val unit: String,
    val price: Long,
    val averageCost: Long,
    val minimum: Long,
    val barcode: String?,
    val purchaseUnit: String?,
    val purchaseFactor: Long?,
)

data class StockItem(
    val id: String,
    val name: String,
    val category: String,
    val unit: String,
    val price: Long,
    val averageCost: Long,
    val minimum: Long,
    val barcode: String?,
    val purchaseUnit: String?,
    val purchaseFactor: Long?,
    val stock: Long,
    val reserved: Long = 0,
    val unitDecimal: Boolean = false,
) {
    val available: Long get() = stock - reserved
    val unitOfSale: UnitOfSale get() = UnitOfSale.of(unit, unitDecimal)
    fun asProduct() = Product(id, name, category, unit, price, averageCost, minimum, barcode, purchaseUnit, purchaseFactor)
}

/** Master kategori barang. Dipilih atau ditambah langsung dari form barang; tetap ada walau tidak dipakai barang. */
@Entity
data class Category(@PrimaryKey @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String)

/** Master satuan tambahan selain pcs dan m. [allowsDecimal] menentukan apakah jumlah boleh pecahan (2 desimal). */
@Entity
data class UnitDef(@PrimaryKey @ColumnInfo(collate = ColumnInfo.NOCASE) val code: String, val allowsDecimal: Boolean)

@Entity(
    foreignKeys = [ForeignKey(entity = Product::class, parentColumns = ["id"], childColumns = ["productId"])],
    indices = [Index("productId")],
)
data class StockMovement(
    @PrimaryKey val id: String,
    val productId: String,
    val quantityDelta: Long,
    val kind: String,
    val referenceId: String,
    val operatorId: String,
    val createdAt: Long,
)

@Entity
data class Sale(
    @PrimaryKey val id: String,
    val operatorId: String,
    val operatorName: String,
    val createdAt: Long,
    val subtotal: Long,
    val discount: Long,
    val discountReason: String?,
    val total: Long,
    val cashReceived: Long,
    val paymentMethod: String = CASH_METHOD,
    val voidedAt: Long? = null,
    val voidReason: String? = null,
    val voidedBy: String? = null,
    /** Nomor nota resmi dari server pusat (PJ-YYMM-NNNN); kosong sampai sinkron. */
    val number: String? = null,
    /** Nomor sementara dari HP ini (S-<kode HP>-<urut>), dipakai di struk bila nomor resmi belum ada. */
    val tempNumber: String? = null,
    /** 1 bila struk pernah dicetak dengan [tempNumber]. Ikut sinkron, jadi semua HP dan web tahu nomor yang dipegang pelanggan. */
    val tempPrinted: Long? = null,
)

@Entity(
    foreignKeys = [
        ForeignKey(entity = Sale::class, parentColumns = ["id"], childColumns = ["saleId"]),
        ForeignKey(entity = Product::class, parentColumns = ["id"], childColumns = ["productId"]),
    ],
    indices = [Index("saleId"), Index("productId")],
)
data class SaleLine(
    @PrimaryKey val id: String,
    val saleId: String,
    val productId: String,
    val productName: String,
    val quantity: Long,
    val unit: String,
    val price: Long,
    val averageCost: Long,
    val total: Long,
)

@Entity
data class StockReceipt(
    @PrimaryKey val id: String,
    val productId: String,
    val quantity: Long,
    val amountPaid: Long,
    val supplier: String?,
    val operatorId: String,
    val createdAt: Long,
    val priorCost: Long? = null,
    val reversalReason: String? = null,
)

@Entity
data class AuditEvent(
    @PrimaryKey val id: String,
    val operatorId: String,
    val operatorName: String,
    val referenceId: String,
    val description: String,
    val createdAt: Long,
)

/** [total] = penjualan bersih (sudah dikurangi [returned]); [returnedCost] = modal barang retur yang kembali ke stok. */
data class DayTotals(val total: Long, val n: Int, val discount: Long, val returned: Long = 0, val returnedCost: Long = 0)

@Dao
interface StoreDao {
    @Query("""SELECT s.total - r.returned AS total, s.n AS n, s.discount AS discount, r.returned AS returned, r.returnedCost AS returnedCost FROM
        (SELECT COALESCE(SUM(total),0) AS total, COUNT(*) AS n, COALESCE(SUM(discount),0) AS discount FROM Sale
            WHERE voidedAt IS NULL AND createdAt >= :from AND createdAt < :to) s,
        (SELECT COALESCE(SUM(x.amount),0) AS returned,
            COALESCE(SUM(CASE WHEN x.resellable = 1 THEN (x.quantity * l.averageCost + 50) / 100 ELSE 0 END),0) AS returnedCost
            FROM SaleReturn x LEFT JOIN SaleLine l ON l.id = x.saleLineId WHERE x.createdAt >= :from AND x.createdAt < :to) r""")
    fun dayTotals(from: Long, to: Long): Flow<DayTotals>
    @Query("SELECT l.* FROM SaleLine l JOIN Sale s ON s.id = l.saleId WHERE s.voidedAt IS NULL AND s.createdAt >= :from AND s.createdAt < :to")
    fun dayLines(from: Long, to: Long): Flow<List<SaleLine>>
    @Query("""SELECT (SELECT COALESCE(SUM(price),0) FROM Ticket WHERE stage='COLLECTED' AND cancelled=0 AND pickedAt >= :from AND pickedAt < :to)
        + (SELECT COALESCE(SUM(amount),0) FROM CashEntry WHERE kind='RETUR_SERVIS' AND createdAt >= :from AND createdAt < :to)""")
    fun serviceIncome(from: Long, to: Long): Flow<Long>

    @Query("SELECT * FROM PinAttempts WHERE id=1")
    suspend fun attempts(): PinAttempts?
    @androidx.room.Upsert suspend fun attempts(value: PinAttempts)

    @Query("SELECT * FROM Operator LIMIT 1")
    suspend fun operator(): Operator?

    @Query("SELECT name FROM Operator UNION SELECT operatorName AS name FROM AuditEvent ORDER BY name COLLATE NOCASE")
    fun staffNames(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM Operator")
    fun operatorCount(): Flow<Int>

    @Query("""
        SELECT p.*, COALESCE(SUM(m.quantityDelta), 0) AS stock,
            COALESCE((SELECT SUM(COALESCE(r.consumed, r.quantity)) FROM RepairPart r
                JOIN Ticket t ON t.id=r.ticketId WHERE r.productId=p.id AND t.stage != 'COLLECTED'), 0) AS reserved,
            CASE p.unit WHEN 'PCS' THEN 0 WHEN 'METER' THEN 1
                ELSE COALESCE((SELECT u.allowsDecimal FROM UnitDef u WHERE u.code = p.unit), 0) END AS unitDecimal
        FROM Product p LEFT JOIN StockMovement m ON m.productId = p.id
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE, p.id
    """)
    fun inventory(): Flow<List<StockItem>>

    @Query("""
        SELECT p.*, COALESCE(SUM(m.quantityDelta), 0) AS stock,
            COALESCE((SELECT SUM(COALESCE(r.consumed, r.quantity)) FROM RepairPart r
                JOIN Ticket t ON t.id=r.ticketId WHERE r.productId=p.id AND t.stage != 'COLLECTED'), 0) AS reserved,
            CASE p.unit WHEN 'PCS' THEN 0 WHEN 'METER' THEN 1
                ELSE COALESCE((SELECT u.allowsDecimal FROM UnitDef u WHERE u.code = p.unit), 0) END AS unitDecimal
        FROM Product p LEFT JOIN StockMovement m ON m.productId = p.id
        WHERE p.id = :id GROUP BY p.id
    """)
    suspend fun item(id: String): StockItem?

    @Query("SELECT name FROM Category ORDER BY name COLLATE NOCASE")
    fun categories(): Flow<List<String>>
    @Query("SELECT name FROM Category WHERE name = :name")
    suspend fun category(name: String): String?
    @Query("INSERT OR IGNORE INTO Category(name) VALUES (:name)")
    suspend fun addCategory(name: String)
    @Query("SELECT * FROM UnitDef ORDER BY code COLLATE NOCASE")
    fun unitDefs(): Flow<List<UnitDef>>
    @Query("SELECT * FROM UnitDef")
    suspend fun allUnits(): List<UnitDef>
    @Query("SELECT * FROM UnitDef WHERE code = :code")
    suspend fun unitDef(code: String): UnitDef?
    @Insert suspend fun insertUnit(unit: UnitDef)

    @Query("SELECT COUNT(*) FROM Product WHERE name = :name COLLATE NOCASE AND id != :productId")
    suspend fun matchingName(name: String, productId: String): Int

    @Query("SELECT COUNT(*) FROM Product WHERE barcode = :barcode COLLATE NOCASE AND id != :productId")
    suspend fun matchingBarcode(barcode: String, productId: String): Int

    @Query("SELECT * FROM Sale ORDER BY createdAt DESC, id DESC")
    fun sales(): Flow<List<Sale>>

    @Query("SELECT * FROM Sale ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun salesPage(limit: Int): Flow<List<Sale>>
    /** Nota menurut nomor di struk: resmi (PJ-…) atau sementara (S-…), dari semua tanggal. */
    @Query("""SELECT * FROM Sale WHERE instr(lower(COALESCE(number, '')), lower(:query)) > 0
        OR instr(lower(COALESCE(tempNumber, '')), lower(:query)) > 0 ORDER BY createdAt DESC, id DESC LIMIT :limit""")
    fun salesByNumber(query: String, limit: Int): Flow<List<Sale>>
    @Query("SELECT COUNT(*) FROM Sale WHERE createdAt >= :from AND createdAt < :to")
    suspend fun countSales(from: Long, to: Long): Int
    @Query("SELECT COUNT(*) FROM Sale WHERE createdAt >= :from AND (createdAt < :time OR (createdAt = :time AND id < :id))")
    suspend fun countSalesBefore(from: Long, time: Long, id: String): Int
    @Query("SELECT * FROM AuditEvent ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun auditPage(limit: Int): Flow<List<AuditEvent>>

    @Query("SELECT * FROM SaleLine WHERE saleId = :saleId ORDER BY productName COLLATE NOCASE")
    suspend fun saleLines(saleId: String): List<SaleLine>

    @Query("SELECT * FROM AuditEvent ORDER BY createdAt DESC, id DESC")
    fun audit(): Flow<List<AuditEvent>>

    @Query("SELECT * FROM Sale WHERE id=:id")
    suspend fun sale(id: String): Sale?
    @Query("UPDATE Sale SET voidedAt=:at, voidReason=:reason, voidedBy=:by WHERE id=:id AND voidedAt IS NULL")
    suspend fun markVoid(id: String, at: Long, reason: String, by: String): Int
    @Update suspend fun updateOperator(operator: Operator)
    @Insert suspend fun insertOperator(operator: Operator)
    @Query("SELECT * FROM Product")
    suspend fun allProducts(): List<Product>
    @Insert suspend fun insertProducts(products: List<Product>)
    @Insert suspend fun insertMovements(movements: List<StockMovement>)
    @Insert suspend fun insertAudits(events: List<AuditEvent>)
    @Insert suspend fun insertProduct(product: Product)
    @Update suspend fun updateProduct(product: Product)
    @Query("UPDATE Product SET averageCost = :averageCost WHERE id = :id")
    suspend fun updateCost(id: String, averageCost: Long)
    @Query("SELECT * FROM StockReceipt WHERE id=:id")
    suspend fun receipt(id: String): StockReceipt?
    @Query("SELECT EXISTS(SELECT 1 FROM AuditEvent WHERE id=:id)")
    suspend fun hasAuditId(id: String): Boolean
    @Query("SELECT EXISTS(SELECT 1 FROM AuditEvent WHERE referenceId=:id)")
    suspend fun hasAudit(id: String): Boolean
    @Query("SELECT * FROM StockReceipt WHERE productId=:id ORDER BY rowid DESC LIMIT 1")
    fun lastReceipt(id: String): Flow<StockReceipt?>
    @Query("SELECT * FROM StockMovement WHERE productId=:id ORDER BY rowid DESC LIMIT 1")
    suspend fun lastMovement(id: String): StockMovement?
    @Query("SELECT * FROM StockMovement WHERE productId=:id ORDER BY rowid DESC LIMIT 12")
    fun movements(id: String): Flow<List<StockMovement>>
    @Update suspend fun updateReceipt(receipt: StockReceipt)
    @Insert suspend fun insertReceipt(receipt: StockReceipt)
    @Insert suspend fun insertMovement(movement: StockMovement)
    @Insert suspend fun insertSale(sale: Sale)
    @Insert suspend fun insertLines(lines: List<SaleLine>)
    @Insert suspend fun insertAudit(event: AuditEvent)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun claimPrint(event: AuditEvent): Long
    @Query("SELECT * FROM AuditEvent WHERE id = :id")
    suspend fun printAudit(id: String): AuditEvent?
    @Update suspend fun updatePrintAudit(event: AuditEvent)
    @Query("DELETE FROM AuditEvent WHERE id = :id")
    suspend fun releasePrintClaim(id: String)
    @Query("SELECT operatorName FROM AuditEvent WHERE referenceId = :id AND description LIKE :pattern ORDER BY createdAt, id LIMIT 1")
    suspend fun serviceReceiptStaff(id: String, pattern: String): String?

    @Query("SELECT * FROM ReceiptSettings WHERE id = 1")
    fun observeReceiptSettings(): Flow<ReceiptSettings?>
    @Query("SELECT * FROM ReceiptSettings WHERE id = 1")
    suspend fun receiptSettings(): ReceiptSettings?
    @Upsert suspend fun saveReceiptSettings(settings: ReceiptSettings)
}

@Database(
    entities = [Operator::class, Product::class, StockMovement::class, StockReceipt::class,
        Sale::class, SaleLine::class, AuditEvent::class, Ticket::class, RepairPart::class, PinAttempts::class,
        Category::class, UnitDef::class, ReceiptSettings::class, CashEntry::class, CashCount::class, SaleReturn::class],
    version = 10,
)
abstract class StoreDatabase : RoomDatabase() {
    abstract fun repairs(): RepairDao
    abstract fun cash(): CashDao
    abstract fun dao(): StoreDao
}
