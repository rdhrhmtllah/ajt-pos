package id.ajtelektronik.pos

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class Stage(val label: String) {
    RECEIVED("Diterima"), WORKING("Dikerjakan"), WAITING("Menunggu persetujuan"),
    READY("Siap diambil"), COLLECTED("Sudah diambil")
}

@Entity
data class Ticket(
    @PrimaryKey val id: String,
    val customer: String, val phone: String, val address: String, val device: String, val complaint: String,
    val createdAt: Long, val stage: String = Stage.RECEIVED.name, val technician: String = "",
    val estimate: Long? = null, val approved: Long? = null, val price: Long? = null,
    val cancelled: Boolean = false, val cash: Long? = null, val pickedAt: Long? = null,
    val revision: Long = 0,
    val paymentMethod: String? = null,
    val stageChangedAt: Long? = null,
    /** Nomor servis resmi dari server pusat (SV-NNNNN). Tiket dari aplikasi lama memakai kodenya (AJT-…). */
    val number: String? = null,
    /** Nomor sementara dari HP ini (S-<kode HP>-<urut>) sampai nomor resmi terbit. */
    val tempNumber: String? = null,
    /** 1 bila [tempNumber] sudah dipakai di struk atau diberikan ke pelanggan. Ikut sinkron. */
    val tempPrinted: Long? = null,
    /** Klaim garansi: id tiket servis asalnya. */
    val warrantyOf: String? = null,
) {
    /** Nomor yang ditampilkan dan dicetak: resmi bila ada, sementara bila belum sinkron. */
    val displayNumber: String get() = number ?: tempNumber ?: id
    val numberFinal: Boolean get() = number != null || tempNumber == null
}

@Entity(primaryKeys = ["ticketId", "productId"], foreignKeys = [
    ForeignKey(entity = Ticket::class, parentColumns = ["id"], childColumns = ["ticketId"]),
    ForeignKey(entity = Product::class, parentColumns = ["id"], childColumns = ["productId"])
], indices = [Index("productId")])
data class RepairPart(val ticketId: String, val productId: String, val quantity: Long, val consumed: Long?, val unitCost: Long? = null)

@Entity
data class PinAttempts(@PrimaryKey val id: Int = 1, val failures: Int = 0, val retryAfter: Long = 0)

data class StageCount(val stage: String, val n: Int)

@Dao
interface RepairDao {
    @Query("SELECT stage, COUNT(*) AS n FROM Ticket GROUP BY stage")
    fun stageCounts(): Flow<List<StageCount>>
    @Query("SELECT * FROM Ticket WHERE stage=:stage ORDER BY COALESCE(stageChangedAt, createdAt), id LIMIT :limit")
    fun oldest(stage: String, limit: Int): Flow<List<Ticket>>
    @Query("""SELECT * FROM Ticket WHERE (:stage = '' OR stage = :stage)
        AND (instr(lower(id), lower(:query)) > 0 OR instr(lower(COALESCE(number, '')), lower(:query)) > 0
            OR instr(lower(COALESCE(tempNumber, '')), lower(:query)) > 0 OR instr(lower(customer), lower(:query)) > 0 OR instr(phone, :query) > 0)
        ORDER BY createdAt DESC, id LIMIT :limit""")
    fun tickets(query: String, stage: String, limit: Int): Flow<List<Ticket>>
    @Query("""SELECT t.*, MAX(a.createdAt) AS told FROM Ticket t
        LEFT JOIN AuditEvent a ON a.referenceId = t.id AND a.description LIKE '%$NEWS_MARK%'
        WHERE t.stage = 'READY' GROUP BY t.id ORDER BY COALESCE(t.stageChangedAt, t.createdAt), t.id""")
    fun ready(): Flow<List<ReadyTicket>>
    @Query("SELECT * FROM Ticket WHERE id=:id")
    fun observeTicket(id: String): Flow<Ticket?>
    @Query("SELECT * FROM Ticket WHERE id=:id")
    suspend fun ticket(id: String): Ticket?
    @Query("SELECT * FROM RepairPart WHERE ticketId=:id ORDER BY productId")
    fun parts(id: String): Flow<List<RepairPart>>
    @Query("SELECT * FROM RepairPart WHERE ticketId=:id ORDER BY productId")
    suspend fun partList(id: String): List<RepairPart>
    @Insert suspend fun insert(ticket: Ticket)
    @Update suspend fun update(ticket: Ticket)
    @Upsert suspend fun put(part: RepairPart)
    @Query("DELETE FROM RepairPart WHERE ticketId=:ticket AND productId=:product")
    suspend fun remove(ticket: String, product: String)
}

val migration1To2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE PinAttempts (id INTEGER NOT NULL PRIMARY KEY, failures INTEGER NOT NULL, retryAfter INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE Ticket (id TEXT NOT NULL PRIMARY KEY, customer TEXT NOT NULL, phone TEXT NOT NULL, address TEXT NOT NULL, device TEXT NOT NULL, complaint TEXT NOT NULL, createdAt INTEGER NOT NULL, stage TEXT NOT NULL, technician TEXT NOT NULL, estimate INTEGER, approved INTEGER, price INTEGER, cancelled INTEGER NOT NULL, cash INTEGER, pickedAt INTEGER, revision INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE RepairPart (ticketId TEXT NOT NULL, productId TEXT NOT NULL, quantity INTEGER NOT NULL, consumed INTEGER, PRIMARY KEY(ticketId, productId), FOREIGN KEY(ticketId) REFERENCES Ticket(id) ON UPDATE NO ACTION ON DELETE NO ACTION, FOREIGN KEY(productId) REFERENCES Product(id) ON UPDATE NO ACTION ON DELETE NO ACTION)")
        db.execSQL("CREATE INDEX index_RepairPart_productId ON RepairPart(productId)")
    }
}

val migration2To3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Ticket ADD COLUMN paymentMethod TEXT")
        db.execSQL("UPDATE Ticket SET paymentMethod='Tunai' WHERE stage='COLLECTED'")
    }
}

val migration3To4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE RepairPart ADD COLUMN unitCost INTEGER")
        db.execSQL("ALTER TABLE StockReceipt ADD COLUMN priorCost INTEGER")
        db.execSQL("ALTER TABLE StockReceipt ADD COLUMN reversalReason TEXT")
    }
}

val migration4To5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Ticket ADD COLUMN stageChangedAt INTEGER")
        db.execSQL("UPDATE Ticket SET stageChangedAt = COALESCE(pickedAt, createdAt)")
        db.execSQL("ALTER TABLE Sale ADD COLUMN voidedAt INTEGER")
        db.execSQL("ALTER TABLE Sale ADD COLUMN voidReason TEXT")
        db.execSQL("ALTER TABLE Sale ADD COLUMN voidedBy TEXT")
        db.execSQL("ALTER TABLE Operator ADD COLUMN recoverySalt TEXT")
        db.execSQL("ALTER TABLE Operator ADD COLUMN recoveryHash TEXT")
    }
}

val migration5To6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `Category` (`name` TEXT NOT NULL COLLATE NOCASE, PRIMARY KEY(`name`))")
        db.execSQL("CREATE TABLE IF NOT EXISTS `UnitDef` (`code` TEXT NOT NULL COLLATE NOCASE, `allowsDecimal` INTEGER NOT NULL, PRIMARY KEY(`code`))")
        backfillMasters(db)
    }
}

val migration6To7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS ReceiptSettings (
            id INTEGER NOT NULL PRIMARY KEY, printerAddress TEXT, printerName TEXT, paperColumns INTEGER NOT NULL,
            autoPrint INTEGER NOT NULL, cutPaper INTEGER NOT NULL, storeName TEXT NOT NULL, address TEXT NOT NULL,
            phone TEXT NOT NULL, footer TEXT NOT NULL)""")
    }
}

/** Setelan struk: jam buka dan masa garansi servis (kosong = tidak dicetak). Tidak ikut sinkron ke server pusat. */
val migration7To8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE ReceiptSettings ADD COLUMN openHours TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE ReceiptSettings ADD COLUMN serviceWarranty TEXT NOT NULL DEFAULT ''")
    }
}

/** Data terpusat: nomor nota dan servis resmi dari server, nomor sementara dari HP, dan kas toko (DP, retur, hitungan laci). */
val migration8To9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Sale ADD COLUMN number TEXT")
        db.execSQL("ALTER TABLE Sale ADD COLUMN tempNumber TEXT")
        db.execSQL("ALTER TABLE Sale ADD COLUMN tempPrinted INTEGER")
        db.execSQL("ALTER TABLE Ticket ADD COLUMN number TEXT")
        db.execSQL("ALTER TABLE Ticket ADD COLUMN tempNumber TEXT")
        db.execSQL("ALTER TABLE Ticket ADD COLUMN tempPrinted INTEGER")
        db.execSQL("ALTER TABLE Ticket ADD COLUMN warrantyOf TEXT")
        db.execSQL("ALTER TABLE ReceiptSettings ADD COLUMN returnDays INTEGER NOT NULL DEFAULT 7")
        db.execSQL("CREATE TABLE IF NOT EXISTS `CashEntry` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `amount` INTEGER NOT NULL, `method` TEXT NOT NULL, `referenceId` TEXT, `note` TEXT, `operatorId` TEXT NOT NULL, `operatorName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_CashEntry_referenceId` ON `CashEntry` (`referenceId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_CashEntry_createdAt` ON `CashEntry` (`createdAt`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `CashCount` (`id` TEXT NOT NULL, `counted` INTEGER NOT NULL, `expected` INTEGER NOT NULL, `note` TEXT, `operatorId` TEXT NOT NULL, `operatorName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_CashCount_createdAt` ON `CashCount` (`createdAt`)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `SaleReturn` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `saleId` TEXT NOT NULL, `saleLineId` TEXT NOT NULL, `productId` TEXT NOT NULL, `productName` TEXT NOT NULL, `quantity` INTEGER NOT NULL, `amount` INTEGER NOT NULL, `resellable` INTEGER NOT NULL, `reason` TEXT NOT NULL, `operatorId` TEXT NOT NULL, `operatorName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_SaleReturn_saleId` ON `SaleReturn` (`saleId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_SaleReturn_createdAt` ON `SaleReturn` (`createdAt`)")
    }
}

/** Gaya struk (GARIS/RINGKAS) dan alamat situs di setelan struk. */
val migration9To10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE ReceiptSettings ADD COLUMN receiptStyle TEXT NOT NULL DEFAULT 'GARIS'")
        db.execSQL("ALTER TABLE ReceiptSettings ADD COLUMN website TEXT NOT NULL DEFAULT ''")
    }
}

/** Kategori dan satuan yang sudah dipakai barang selalu tercatat di master (migrasi, pulihkan cadangan lama). */
fun backfillMasters(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT OR IGNORE INTO Category(name) SELECT DISTINCT TRIM(category) FROM Product WHERE TRIM(category) != ''")
    db.execSQL("INSERT OR IGNORE INTO UnitDef(code, allowsDecimal) SELECT DISTINCT unit, 0 FROM Product WHERE unit NOT IN ('PCS', 'METER')")
}
