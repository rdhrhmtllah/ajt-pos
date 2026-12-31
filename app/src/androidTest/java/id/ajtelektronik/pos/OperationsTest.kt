package id.ajtelektronik.pos

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OperationsTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: StoreDatabase
    private lateinit var store: StoreRepository
    private lateinit var repairs: RepairRepository
    private lateinit var product: StockItem
    private val staff = Staff("Petugas uji")
    private val pin = "275368"

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, StoreDatabase::class.java).build()
        store = StoreRepository(db)
        repairs = RepairRepository(db, store)
        store.createOperator("Pemilik uji", pin)
        store.saveProduct(null, ProductDraft("Part uji", "Uji", UnitOfSale.PCS, "100", "10"), pin, staff)
        val id = store.inventory.first().single().id
        repeat(2) { store.receiveStock(id, "10", false, "100", "Pemasok uji", staff, "receipt") }
        product = db.dao().item(id)!!
        assertEquals(1000L, product.stock)
    }

    @After fun cleanup() = db.close()

    private suspend fun ticket() = db.repairs().ticket("uji")!!
    private suspend fun act(action: RepairAction) = repairs.apply(ticket(), action, pin, staff)
    private suspend fun reserve() {
        repairs.create("uji", "Nama uji", "0800", "Alamat uji", "Barang uji", "Keluhan uji", staff)
        act(RepairAction.Start)
        act(RepairAction.Assign("Teknisi uji"))
        act(RepairAction.Reserve(product.id, "6"))
    }

    private suspend fun rejected(action: suspend () -> Unit) {
        try { action(); fail("Operasi seharusnya ditolak") } catch (_: IllegalArgumentException) {}
    }

    @Test fun cancellationAndPickupAreAtomicAndIdempotent() = runBlocking {
        reserve()
        act(RepairAction.Quote("300"))
        rejected { act(RepairAction.Ready("200")) }
        rejected { store.checkout(listOf(CartLine(product, 500)), 0, "", 500, "", "sale", staff) }
        rejected { store.adjustStock(mapOf(product.id to CountedStock("5", product.stock)), StockAdjustment.STOCKTAKE, "", pin, "opname", staff) }
        rejected { act(RepairAction.Cancel(emptyMap())) }
        act(RepairAction.Cancel(mapOf(product.id to "2")))
        assertEquals(800L, db.dao().item(product.id)!!.available)
        assertTrue(store.audit.first().any { "terpakai 2, kembali layak jual 4" in it.description })
        val ready = ticket()
        rejected { act(RepairAction.Collect("100")) }
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_close BEFORE UPDATE ON Ticket WHEN NEW.stage='COLLECTED' BEGIN SELECT RAISE(ABORT,'uji rollback'); END")
        try { act(RepairAction.Collect("0")); fail() } catch (_: android.database.sqlite.SQLiteException) {}
        assertEquals(1000L, db.dao().item(product.id)!!.stock)
        assertEquals(Stage.READY.name, ticket().stage)
        sql.execSQL("DROP TRIGGER fail_close")
        repeat(2) { repairs.apply(ready, RepairAction.Collect("0"), "", staff) }
        rejected { repairs.apply(ready, RepairAction.Collect("100"), "", staff) }
        val item = db.dao().item(product.id)!!
        assertEquals(800L, item.stock)
        assertEquals(0L, item.reserved)
        assertEquals(0L, ticket().cash!!)
        assertEquals(Stage.COLLECTED.name, ticket().stage)
    }

    @Test fun approvalSaleRetryAndEncryptedRecovery() = runBlocking {
        reserve()
        act(RepairAction.Quote("210"))
        act(RepairAction.Approve("200"))
        act(RepairAction.Ready("200"))
        val cart = listOf(CartLine(product, 400))
        repeat(2) { store.checkout(cart, 0, "", 400, "", "sale", staff) }
        assertEquals(1, store.sales.first().size)
        rejected { act(RepairAction.Collect("199")) }
        val bytes = ByteArrayOutputStream()
        OperationalBackup(db).export(bytes, "Sandi contoh panjang")
        val copy = Room.inMemoryDatabaseBuilder(context, StoreDatabase::class.java).build()
        try {
            val archive = OperationalBackup(copy)
            val damaged = bytes.toByteArray().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            rejected { archive.restore(ByteArrayInputStream(damaged), "Sandi contoh panjang", pin) }
            rejected { archive.restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", "0000") }
            assertNull(copy.dao().operator())
            assertEquals(1, copy.dao().attempts()!!.failures)
            archive.restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", pin)
            rejected { archive.restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", pin) }
            val restored = StoreRepository(copy)
            assertEquals("Pemilik uji", restored.authenticate(pin).name)
            assertEquals(store.saleLines("sale"), restored.saleLines("sale"))
            assertEquals(0L, copy.dao().item(product.id)!!.available)
            RepairRepository(copy, restored).apply(ticket(), RepairAction.Collect("250"), "", staff)
            assertEquals(0L, copy.dao().item(product.id)!!.stock)
            assertEquals(250L, copy.repairs().ticket("uji")!!.cash!!)
            assertEquals(CASH_METHOD, copy.repairs().ticket("uji")!!.paymentMethod)
        } finally { copy.close() }
    }

    @Test fun concurrentCashiersCannotBothSellLastAvailableUnits() = runBlocking {
        reserve()
        val outcomes = listOf("s1", "s2").map { request ->
            async(Dispatchers.Default) {
                try {
                    store.checkout(listOf(CartLine(product, 400)), 0, "", 400, "", request, staff)
                    true
                } catch (_: IllegalArgumentException) { false }
            }
        }.awaitAll()
        assertEquals(1, outcomes.count { it })
        assertEquals(0L, db.dao().item(product.id)!!.available)
        assertEquals(600L, db.dao().item(product.id)!!.stock)
    }

    @Test fun routineWorkUsesSelectedStaffAndSensitiveChangesRequireOwner() = runBlocking {
        reserve()
        val cart = listOf(CartLine(product, 100))
        rejected { store.checkout(cart, 5, "Uji", 100, "", "s", staff) }
        val sale = store.checkout(cart, 0, "", 100, "", "s", staff).first
        assertEquals(staff.name, sale.operatorName)
        repairs.apply(ticket(), RepairAction.Ready("100"), "", staff)
        rejected { repairs.apply(ticket(), RepairAction.Reprice("80", "Koreksi"), "", staff) }
        rejected { repairs.apply(ticket(), RepairAction.Cancel(mapOf(product.id to "0")), "", staff) }
        repairs.apply(ticket(), RepairAction.Reprice("80", "Koreksi"), pin, staff)
        assertEquals(80L, ticket().price!!)
        assertTrue(store.audit.first().any { it.operatorName == staff.name && "Harga final diubah" in it.description })
    }

    @Test fun receiptReversalRestoresStockAndCostOnlyWhenNothingChanged() = runBlocking {
        val costBefore = db.dao().item(product.id)!!.averageCost
        store.receiveStock(product.id, "5", false, "5000", "Pemasok salah", staff, "salah", confirmed = true, pin = pin)
        assertTrue(db.dao().item(product.id)!!.averageCost != costBefore)
        rejected { store.reverseReceipt("salah", "", pin, staff) }
        rejected { store.reverseReceipt("salah", "Salah ketik", "", staff) }
        store.reverseReceipt("salah", "Salah ketik", pin, staff)
        store.reverseReceipt("salah", "Salah ketik", pin, staff)
        rejected { store.reverseReceipt("salah", "Alasan lain", pin, staff) }
        val after = db.dao().item(product.id)!!
        assertEquals(1000L, after.stock)
        assertEquals(costBefore, after.averageCost)
        assertTrue(store.audit.first().any { "Membatalkan penerimaan" in it.description })
        store.receiveStock(product.id, "5", false, "100", "", staff, "lain", confirmed = true, pin = pin)
        store.checkout(listOf(CartLine(db.dao().item(product.id)!!, 100)), 0, "", 100, "", "jual-setelah", staff)
        rejected { store.reverseReceipt("lain", "Terlambat", pin, staff) }
    }

    @Test fun repairPartCostIsSnapshottedAtPickupAndAbandonedTicketReleasesStock() = runBlocking {
        reserve()
        act(RepairAction.Quote("300"))
        rejected { repairs.apply(ticket(), RepairAction.Abandon(" ", mapOf(product.id to "1")), pin, staff) }
        repairs.apply(ticket(), RepairAction.Abandon("Tidak diambil 60 hari", mapOf(product.id to "1")), pin, staff)
        val closed = ticket()
        assertEquals(Stage.COLLECTED.name, closed.stage)
        assertEquals(0L, closed.cash!!)
        val part = db.repairs().partList("uji").single()
        assertEquals(100L, part.consumed)
        assertEquals(10L, part.unitCost)
        val item = db.dao().item(product.id)!!
        assertEquals(900L, item.stock)
        assertEquals(0L, item.reserved)
        assertTrue(store.audit.first().any { "ditutup tanpa pengambilan" in it.description })
    }

    @Test fun duplicateProductNamesAndHugePricesAreRejected() = runBlocking {
        rejected { store.saveProduct(null, ProductDraft("part UJI", "Lain", UnitOfSale.PCS, "100", "10"), pin, staff) }
        rejected { store.saveProduct(null, ProductDraft("Baru", "Lain", UnitOfSale.PCS, "9000000000000000", "10"), pin, staff) }
    }

    @Test fun voidSaleReturnsStockSameDayOnlyAndKeepsOriginalReceipt() = runBlocking {
        store.checkout(listOf(CartLine(product, 200)), 0, "", 200, "", "v", staff)
        assertEquals(800L, db.dao().item(product.id)!!.stock)
        rejected { store.voidSale("v", " ", pin, staff) }
        rejected { store.voidSale("v", "Salah input", "", staff) }
        repeat(2) { store.voidSale("v", "Salah input", pin, staff) }
        rejected { store.voidSale("v", "Alasan lain", pin, staff) }
        assertEquals(1000L, db.dao().item(product.id)!!.stock)
        val sale = db.dao().sale("v")!!
        assertEquals("Salah input", sale.voidReason)
        assertEquals(staff.name, sale.voidedBy)
        assertEquals(1, store.sales.first().size)
        assertEquals(0, store.dayTotals(0, Long.MAX_VALUE).first().n)
        assertTrue(store.audit.first().any { "Membatalkan nota" in it.description })
        store.checkout(listOf(CartLine(product, 100)), 0, "", 100, "", "lama", staff)
        val later = System.currentTimeMillis() + 2 * 86_400_000L
        rejected { store.voidSale("lama", "Terlambat", pin, staff, now = later) }
        assertEquals(900L, db.dao().item(product.id)!!.stock)
    }

    @Test fun recoveryCodeResetsPinOnceAndLegacyInstallsGetOne() = runBlocking {
        assertNull(store.issueRecoveryIfMissing())
        val code = store.regenerateRecovery(pin)
        rejected { store.resetPinWithRecovery("AAAA-BBBB-CCCC", "864209") }
        rejected { store.resetPinWithRecovery(code, "123456") }
        val next = store.resetPinWithRecovery(code.lowercase().replace("-", " "), "864209")
        assertTrue(next != code)
        assertEquals("Pemilik uji", store.authenticate("864209").name)
        rejected { store.authenticate(pin) }
        rejected { store.resetPinWithRecovery(code, "975310") }
        assertEquals(2, db.dao().attempts()!!.failures)
        assertTrue(store.audit.first().any { "dengan kode pemulihan" in it.description })
        db.dao().updateOperator(db.dao().operator()!!.copy(recoverySalt = null, recoveryHash = null))
        assertNotNull(store.issueRecoveryIfMissing())
        assertNull(store.issueRecoveryIfMissing())
    }

    @Test fun ticketRecordsStageChangeTimeOnlyWhenStageChanges() = runBlocking {
        reserve()
        val working = ticket()
        assertNotNull(working.stageChangedAt)
        Thread.sleep(5)
        act(RepairAction.Assign("Teknisi lain"))
        assertEquals(working.stageChangedAt, ticket().stageChangedAt)
        Thread.sleep(5)
        act(RepairAction.Quote("100"))
        assertTrue(ticket().stageChangedAt!! > working.stageChangedAt!!)
    }

    @Test fun finalPriceNeedsOwnerOnlyWhenItDiffersFromApprovedAmount() = runBlocking {
        reserve()
        act(RepairAction.Quote("210"))
        act(RepairAction.Approve("200"))
        rejected { repairs.apply(ticket(), RepairAction.Ready("250", "Tambah part"), "", staff) }
        rejected { repairs.apply(ticket(), RepairAction.Ready("250", " "), pin, staff) }
        repairs.apply(ticket(), RepairAction.Ready("250", "Tambah part"), pin, staff)
        assertEquals(250L, ticket().price!!)
        assertTrue(store.audit.first().any { "Otorisasi harga final" in it.description })
    }

    @Test fun suspiciousReceiptCostNeedsConfirmationAndOwnerPin() = runBlocking {
        rejected { store.receiveStock(product.id, "5", false, "0", "", staff, "nol") }
        rejected { store.receiveStock(product.id, "5", false, "0", "", staff, "nol", confirmed = true) }
        rejected { store.receiveStock(product.id, "5", false, "5000", "", staff, "mahal", confirmed = true, pin = "") }
        store.receiveStock(product.id, "5", false, "0", "Bonus", staff, "nol", confirmed = true, pin = pin)
        // 5 pcs seharga Rp70 = Rp14/pcs, 40% di atas modal: butuh konfirmasi tetapi tanpa PIN.
        val cost = db.dao().item(product.id)!!.averageCost
        val paid = (cost * 5 * 14 / 10).toString()
        rejected { store.receiveStock(product.id, "5", false, paid, "", staff, "agak") }
        store.receiveStock(product.id, "5", false, paid, "", staff, "agak", confirmed = true)
        assertEquals(1000L + 500 + 500, db.dao().item(product.id)!!.stock)
    }

    @Test fun backupRestoreAcceptsRecoveryCodeInsteadOfPinWithSameFailureCounting() = runBlocking {
        val code = store.regenerateRecovery(pin)
        val settings = ReceiptSettings(printerAddress = "00:11:22:33:44:55", printerName = "Printer uji", paperColumns = 48,
            autoPrint = true, cutPaper = true, storeName = "Toko uji", address = "Alamat uji", phone = "123", footer = "Catatan uji")
        db.dao().saveReceiptSettings(settings)
        val bytes = ByteArrayOutputStream()
        OperationalBackup(db, store).export(bytes, "Sandi contoh panjang")
        val copy = Room.inMemoryDatabaseBuilder(context, StoreDatabase::class.java).build()
        try {
            val archive = OperationalBackup(copy)
            rejected { archive.restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", "AAAA-BBBB-CCCC") }
            assertNull(copy.dao().operator())
            assertNull(copy.dao().receiptSettings())
            assertEquals(1, copy.dao().attempts()!!.failures)
            archive.restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", code.lowercase())
            val restored = StoreRepository(copy)
            assertEquals("Pemilik uji", restored.authenticate(pin).name)
            assertNotNull(copy.dao().operator()!!.recoveryHash)
            assertEquals(product.id, copy.dao().item(product.id)!!.id)
            assertEquals(settings, copy.dao().receiptSettings())
        } finally { copy.close() }
    }

    @Test fun originalPrintClaimSurvivesAnotherPrinterSession() = runBlocking {
        val saved = store.checkout(listOf(CartLine(product, 100)), 0, "", 100, "", "uji-cetak", staff)
        val request = PrintRequest.sale(SaleReceipt(saved.first, saved.second, "2026-12-07 #001"))
        var calls = 0
        val printer = object : ReceiptPrinter {
            override fun availability() = PrinterAvailability()
            override suspend fun send(address: String?, data: ByteArray, pause: Long, onConnected: () -> Unit) { calls++ }
        }
        assertEquals(PrintPhase.SENT, ReceiptPrinting(db.dao(), printer).print(request, staff, null) {}.phase)
        assertEquals(PrintPhase.SENT, ReceiptPrinting(db.dao(), printer).print(request, staff, null) {}.phase)
        val copy = request.asCopy()
        assertEquals(PrintPhase.SENT, ReceiptPrinting(db.dao(), printer).print(copy, staff, null) {}.phase)
        assertEquals(2, calls)
    }

    private val csvHeader = "nama;kategori;satuan;harga jual;modal;stok awal;stok minimum;barcode\n"
    private fun importRows(vararg lines: String) = parseProductCsv((csvHeader + lines.joinToString("\n")).toByteArray()).rows

    @Test fun csvImportCreatesProductsWithOpeningStockAndAuditAndIsIdempotent() = runBlocking {
        val rows = importRows("Kabel impor;Kabel;m;8.000;5.500;100,5;20;", "Lampu impor;Lampu;pcs;32000;24000;24;5;8999")
        rejected { store.importProducts(rows, ExistingMode.SKIP, "a.csv", 0, "imp-1", "", staff) }
        rejected { store.importProducts(rows, ExistingMode.SKIP, "a.csv", 0, "imp-1", "111111", staff) }
        val first = store.importProducts(rows, ExistingMode.SKIP, "a.csv", 2, "imp-1", pin, staff)
        assertEquals(2, first.created)
        val again = store.importProducts(rows, ExistingMode.SKIP, "a.csv", 2, "imp-1", pin, staff)
        assertTrue(again.alreadyDone)
        val kabel = db.dao().allProducts().single { it.name == "Kabel impor" }
        val item = db.dao().item(kabel.id)!!
        assertEquals(10_050L, item.stock)
        assertEquals(5_500L, item.averageCost)
        assertEquals(2, db.dao().allProducts().count { it.name.endsWith("impor") })
        assertEquals("STOK AWAL", db.dao().lastMovement(kabel.id)!!.kind)
        assertTrue(store.audit.first().any { "Impor barang dari a.csv: 2 baru" in it.description && "2 baris error" in it.description })
        assertEquals("8999", db.dao().allProducts().single { it.name == "Lampu impor" }.barcode)
    }

    @Test fun csvImportRollsBackEveryRowWhenOneInsertFails() = runBlocking {
        val before = db.dao().allProducts().size
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_import BEFORE INSERT ON StockMovement WHEN NEW.quantityDelta=777 BEGIN SELECT RAISE(ABORT,'uji rollback'); END")
        val rows = importRows("Satu;K;pcs;1;1;5;0;", "Dua;K;m;1;1;7,77;0;", "Tiga;K;pcs;1;1;5;0;")
        try { store.importProducts(rows, ExistingMode.SKIP, "b.csv", 0, "imp-2", pin, staff); fail() } catch (_: android.database.sqlite.SQLiteException) {}
        sql.execSQL("DROP TRIGGER fail_import")
        assertEquals(before, db.dao().allProducts().size)
        assertTrue(store.audit.first().none { "Impor barang" in it.description })
        assertFalse(db.dao().hasAudit("imp-2"))
        assertEquals(3, store.importProducts(rows, ExistingMode.SKIP, "b.csv", 0, "imp-2", pin, staff).created)
    }

    @Test fun csvImportExistingProductsAreSkippedOrUpdatedWithoutTouchingStock() = runBlocking {
        val rows = importRows("part UJI;Lain;pcs;250;1;999;7;", "Baru saja;K;pcs;5;5;3;0;")
        val skipped = store.importProducts(rows, ExistingMode.SKIP, "c.csv", 0, "imp-3", pin, staff)
        assertEquals(1, skipped.created); assertEquals(0, skipped.updated); assertEquals(1, skipped.skipped)
        assertEquals(100L, db.dao().item(product.id)!!.price)
        val rows2 = importRows("part UJI;Lain;pcs;250;1;999;7;", "Baru dua;K;pcs;5;5;3;0;")
        val updated = store.importProducts(rows2, ExistingMode.UPDATE, "d.csv", 0, "imp-4", pin, staff)
        assertEquals(1, updated.updated)
        val item = db.dao().item(product.id)!!
        assertEquals(250L, item.price)
        assertEquals(700L, item.minimum)
        assertEquals(10L, item.averageCost)
        assertEquals(1000L, item.stock)
        assertTrue(store.audit.first().any { "Impor memperbarui Part uji" in it.description })
    }

    @Test fun csvImportRejectsRowsThatConflictWithDataChangedSincePreview() = runBlocking {
        val rows = importRows("Barcode baru;K;pcs;1;1;1;0;ZZZ")
        store.saveProduct(null, ProductDraft("Penghalang", "K", UnitOfSale.PCS, "1", "1", barcode = "zzz"), pin, staff)
        rejected { store.importProducts(rows, ExistingMode.SKIP, "e.csv", 0, "imp-5", pin, staff) }
        assertEquals(null, db.dao().allProducts().firstOrNull { it.name == "Barcode baru" })
    }

    @Test fun stocktakePreservesSalesAfterCounting() = runBlocking {
        val counted = mapOf(product.id to CountedStock("9", product.stock))
        store.checkout(listOf(CartLine(product, 200)), 0, "", 200, "", "t", staff)
        repeat(2) { store.adjustStock(counted, StockAdjustment.STOCKTAKE, "", pin, "count", staff) }
        assertEquals(700L, db.dao().item(product.id)!!.stock)
        rejected { store.adjustStock(mapOf(product.id to CountedStock("8", product.stock)), StockAdjustment.STOCKTAKE, "", pin, "count", staff) }
    }

    @Test fun pinFailuresPersistAndDoNotAuthorizeWrites() = runBlocking {
        repeat(5) { rejected { store.authenticate("1111") } }
        rejected { StoreRepository(db).authenticate(pin) }
        assertEquals(5, db.dao().attempts()!!.failures)
    }

    @Test fun versionOneOpensThroughRoomWithOriginalStock() = runBlocking {
        val file = "uji-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(file)
        path.parentFile!!.mkdirs()
        try {
            val schema = InstrumentationRegistry.getInstrumentation().context.assets.open(
                "id.ajtelektronik.pos.StoreDatabase/1.json").bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    fun ddl(s: String) = old.execSQL(s.replace("\${TABLE_NAME}", entity.getString("tableName")))
                    ddl(entity.getString("createSql"))
                    val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                    for (j in 0 until indices.length()) ddl(indices.getJSONObject(j).getString("createSql"))
                }
                old.execSQL("INSERT INTO Product VALUES ('p','Kabel','uji','METER',100,50,0,NULL,NULL,NULL)")
                old.execSQL("INSERT INTO StockMovement VALUES ('m','p',250,'MASUK','r','o',10)")
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                old.version = 1
            }
            val migrated = Room.databaseBuilder(context, StoreDatabase::class.java, file)
                .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7, migration7To8, migration8To9, migration9To10).build()
            try {
                assertEquals(250L, migrated.dao().item("p")!!.available)
                assertEquals(listOf("uji"), migrated.dao().categories().first())
                assertEquals(UnitOfSale.METER, migrated.dao().item("p")!!.unitOfSale)
            } finally { migrated.close() }
        } finally { context.deleteDatabase(file) }
    }

    @Test fun categoryAndUnitMastersPersistAndTravelWithBackup() = runBlocking {
        assertEquals(listOf("Uji"), store.categories.first())
        assertEquals("Uji", store.addCategory("  uji ", staff))
        assertEquals("Kabel LAN", store.addCategory("Kabel  LAN", staff))
        assertEquals(listOf("Kabel LAN", "Uji"), store.categories.first())
        val roll = store.addUnit("roll", decimal = false, staff)
        val kg = store.addUnit("kg", decimal = true, staff)
        assertEquals(roll, store.addUnit("ROLL", decimal = true, staff))
        rejected { store.addUnit("pcs", decimal = false, staff) }
        rejected { store.saveProduct(null, ProductDraft("Tanpa satuan", "Uji", UnitOfSale.custom("liter", true), "1", "1"), pin, staff) }
        store.saveProduct(null, ProductDraft("Paku", "Perkakas", kg, "25000", "20000", "1,5"), pin, staff)
        store.saveProduct(null, ProductDraft("Kabel gulung", "Kabel LAN", roll, "150000", "120000"), pin, staff)
        val paku = store.inventory.first().single { it.name == "Paku" }
        assertEquals(kg, paku.unitOfSale)
        assertEquals(150L, paku.minimum)
        assertTrue("Perkakas" in store.categories.first())
        store.receiveStock(paku.id, "2,25", false, "50000", "", staff, "kg")
        assertEquals(225L, db.dao().item(paku.id)!!.stock)
        rejected { store.receiveStock(store.inventory.first().single { it.name == "Kabel gulung" }.id, "1,5", false, "1000", "", staff, "roll") }
        val bytes = ByteArrayOutputStream()
        OperationalBackup(db).export(bytes, "Sandi contoh panjang")
        val copy = Room.inMemoryDatabaseBuilder(context, StoreDatabase::class.java).build()
        try {
            OperationalBackup(copy).restore(bytes.toByteArray().inputStream(), "Sandi contoh panjang", pin)
            assertEquals(listOf("Kabel LAN", "Perkakas", "Uji"), copy.dao().categories().first())
            assertEquals(setOf("roll" to false, "kg" to true), copy.dao().allUnits().map { it.code to it.allowsDecimal }.toSet())
            assertEquals(kg, copy.dao().item(paku.id)!!.unitOfSale)
        } finally { copy.close() }
    }
}
