package id.ajtelektronik.pos

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Kas toko di HP: cara bayar, DP servis, retur, uang keluar, dan hitungan laci. Rumusnya harus sama dengan server (kas.rs). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KasTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDatabase::class.java).allowMainThreadQueries().build()
    private val store = StoreRepository(db)
    private val repairs = RepairRepository(db, store)
    private val kas = CashRepository(db, store)
    private val staff = Staff("Kasir", "kasir")
    private fun id() = java.util.UUID.randomUUID().toString()

    @After fun close() = db.close()

    private suspend fun drawer() = kas.expected().first()
    private suspend fun product(stock: Long = 1_000): StockItem {
        val name = "Barang ${id()}"
        db.dao().insertProduct(Product(name, name, "Uji", "PCS", 1_000, 600, 0, null, null, null))
        db.dao().insertMovement(StockMovement(id(), name, stock, "STOK AWAL", name, "kasir", 1))
        return db.dao().item(name)!!
    }
    private suspend fun rejected(part: String, action: suspend () -> Unit) {
        try { action() } catch (e: IllegalArgumentException) { assertTrue("${e.message}", part in e.message.orEmpty()); return }
        fail("harus ditolak: $part")
    }
    private suspend fun ticket(price: Long, deposit: Long = 0, method: String = CASH_METHOD): Ticket {
        val id = "AJT-${id()}"
        repairs.create(id, "Dewi", "0800", "Alamat", "Radio", "Mati", staff, deposit, method)
        repairs.apply(repairs.ticket(id)!!, RepairAction.Start, "", staff)
        repairs.apply(repairs.ticket(id)!!, RepairAction.Ready(price.toString()), "", staff)
        return repairs.ticket(id)!!
    }

    /** Setelan toko yang belum diisi dikirim server sebagai null; dulu tercetak "null" di kepala struk. */
    @Test fun emptyServerFieldsAreNotPrintedAsNull() {
        val row = org.json.JSONObject("""{"openHours":null,"phone":"0812"}""")
        assertEquals("", row.text("openHours"))
        assertEquals("", row.text("tidakAda"))
        assertEquals("0812", row.text("phone"))
    }

    @Test fun onlyCashSalesEnterTheDrawer() = runBlocking {
        val item = product()
        store.checkout(listOf(CartLine(item, 100)), 0, "", 5_000, "", id(), staff)
        val (qris, _) = store.checkout(listOf(CartLine(item, 200)), 0, "", 0, "", id(), staff, QRIS_METHOD)
        assertEquals(QRIS_METHOD, qris.paymentMethod)
        assertEquals("uang diterima = total, tidak ada kembalian", 2_000, qris.cashReceived)
        assertEquals(1_000, drawer())
        rejected("Cara bayar") { store.checkout(listOf(CartLine(item, 100)), 0, "", 1_000, "", id(), staff, "Utang") }
        // Nota tunai dibatalkan: uangnya keluar lagi dari laci.
        val (sale, _) = store.checkout(listOf(CartLine(item, 300)), 0, "", 3_000, "", id(), staff)
        assertEquals(4_000, drawer())
        store.voidSale(sale.id, "salah", "", staff)
        assertEquals(1_000, drawer())
    }

    @Test fun countingSetsTheDrawerAndRecordsTheDifference() = runBlocking {
        val item = product()
        assertNull("hitungan pertama = modal awal, bukan selisih", kas.count(100_000, "", id(), staff))
        Thread.sleep(3)
        store.checkout(listOf(CartLine(item, 500)), 0, "", 5_000, "", id(), staff)
        rejected("keterangan") { kas.entry(CashKind.OUT, 2_000, " ", id(), staff) }
        kas.entry(CashKind.OUT, 2_000, "beli galon", id(), staff)
        kas.entry(CashKind.DEPOSIT, 50_000, "", id(), staff)
        assertEquals(53_000, drawer())
        // Lewat tengah malam: hari kemarin tertutup sendiri dan menunggu dihitung.
        val tomorrow = System.currentTimeMillis() + 1
        assertTrue(kas.uncounted(tomorrow).first())
        val request = id()
        assertEquals(-3_000L, kas.count(50_000, "kurang", request, staff))
        assertEquals("ketuk dua kali tidak mencatat dua kali", -3_000L, kas.count(50_000, "kurang", request, staff))
        assertEquals(50_000, drawer())
        assertFalse(kas.uncounted(System.currentTimeMillis() + 1).first())
        assertEquals("Kasir", kas.lastCount().first()!!.operatorName)
    }

    @Test fun depositReducesTheBillAndIsReturnedWhenCancelled() = runBlocking {
        val paid = ticket(150_000, 50_000)
        assertEquals(50_000, drawer())
        rejected("pembayaran") { repairs.apply(paid, RepairAction.Collect("99999"), "", staff) }
        repairs.apply(paid, RepairAction.Collect("100000"), "", staff)
        assertEquals("harga penuh, DP tidak terhitung dua kali", 150_000, drawer())
        assertEquals(100_000L, repairs.ticket(paid.id)!!.cash)
        assertEquals(150_000, store.serviceIncome(0, Long.MAX_VALUE).first())

        // DP lebih besar dari harga: kelebihannya dikembalikan.
        val cheap = ticket(20_000, 30_000)
        repairs.apply(cheap, RepairAction.Collect("0"), "", staff)
        assertEquals(170_000, drawer())

        // Servis batal: DP kembali penuh saat barang diambil.
        val cancelled = ticket(80_000, 25_000)
        repairs.apply(cancelled, RepairAction.Cancel(emptyMap()), "", staff)
        repairs.apply(repairs.ticket(cancelled.id)!!, RepairAction.Collect("0"), "", staff)
        assertEquals(170_000, drawer())
        assertEquals(0, kas.held(cancelled.id).first())

        // Ditutup tanpa pengambilan: DP tetap dipegang toko sampai pelanggan datang.
        val gone = ticket(80_000)
        kas.deposit(gone.id, 10_000, CASH_METHOD, id(), staff)
        repairs.apply(repairs.ticket(gone.id)!!, RepairAction.Abandon("tidak diambil", emptyMap()), "", staff)
        assertEquals(10_000, kas.held(gone.id).first())
        kas.returnDeposit(gone.id, CASH_METHOD, id(), staff)
        assertEquals(0, kas.held(gone.id).first())
        assertEquals(170_000, drawer())
        rejected("selesai") { kas.deposit(gone.id, 1_000, CASH_METHOD, id(), staff) }

        // DP lewat QRIS, sisanya transfer: laci tidak berubah.
        val digital = ticket(40_000, 10_000, QRIS_METHOD)
        repairs.apply(digital, RepairAction.Collect("", TRANSFER_METHOD), "", staff)
        assertEquals(30_000L, repairs.ticket(digital.id)!!.cash)
        assertEquals(170_000, drawer())
    }

    @Test fun serviceMoneyBackNeedsReasonAndStaysWithinPrice() = runBlocking {
        val t = ticket(60_000)
        rejected("belum diambil") { kas.refundService(t.id, 1_000, "bunyi", CASH_METHOD, id(), staff) }
        repairs.apply(t, RepairAction.Collect("60000"), "", staff)
        rejected("alasan") { kas.refundService(t.id, 1_000, "", CASH_METHOD, id(), staff) }
        kas.refundService(t.id, 20_000, "bunyi", CASH_METHOD, id(), staff)
        rejected("melebihi") { kas.refundService(t.id, 40_001, "bunyi", CASH_METHOD, id(), staff) }
        assertEquals(40_000, drawer())
        assertEquals(40_000, store.serviceIncome(0, Long.MAX_VALUE).first())
        // Klaim garansi: tiket baru menunjuk servis asal.
        repairs.create("AJT-KLAIM", "Dewi", "0800", "Alamat", "Radio", "Mati lagi", staff, warrantyOf = t.id)
        assertEquals(t.id, repairs.ticket("AJT-KLAIM")!!.warrantyOf)
    }

    @Test fun returnGivesBackWhatWasPaidAndOnlyGoodItemsToStock() = runBlocking {
        val item = product()
        val (sale, lines) = store.checkout(listOf(CartLine(item, 300)), 100, "uji", 2_900, "", id(), staff)
        val line = lines.single()
        fun items(n: Long, good: Boolean = true) = listOf(ReturnItem(line.id, n, good))
        rejected("alasan") { kas.returnSale(sale.id, items(100), " ", CASH_METHOD, id(), staff) }
        rejected("Pilih barang") { kas.returnSale(sale.id, items(0), "x", CASH_METHOD, id(), staff) }
        val request = id()
        assertEquals(966, kas.returnSale(sale.id, items(100), "tidak cocok", CASH_METHOD, request, staff))
        assertEquals("ketuk dua kali", 966, kas.returnSale(sale.id, items(100), "tidak cocok", CASH_METHOD, request, staff))
        assertEquals(800, db.dao().item(item.id)!!.stock)
        assertEquals(1_934, drawer())
        // Rusak: uang kembali, stok tetap. Total semua pengembalian tepat sama dengan yang dibayar.
        assertEquals(1_934, kas.returnSale(sale.id, items(200, good = false), "rusak", CASH_METHOD, id(), staff))
        assertEquals(800, db.dao().item(item.id)!!.stock)
        assertEquals(0, drawer())
        rejected("melebihi") { kas.returnSale(sale.id, items(100), "x", CASH_METHOD, id(), staff) }
        rejected("retur") { store.voidSale(sale.id, "x", "", staff) }

        val totals = store.dayTotals(0, Long.MAX_VALUE).first()
        assertEquals("penjualan bersih", 0, totals.total)
        assertEquals(2_900, totals.returned)
        assertEquals("modal barang layak jual kembali", 600, totals.returnedCost)

        val (old, oldLines) = store.checkout(listOf(CartLine(db.dao().item(item.id)!!, 100)), 0, "", 1_000, "", id(), staff)
        rejected("Batas retur 7 hari") {
            kas.returnSale(old.id, listOf(ReturnItem(oldLines.single().id, 100, true)), "x", CASH_METHOD, id(), staff,
                now = old.createdAt + 8 * 86_400_000L)
        }
        store.voidSale(old.id, "x", "", staff)
        rejected("dibatalkan") { kas.returnSale(old.id, listOf(ReturnItem(oldLines.single().id, 100, true)), "x", CASH_METHOD, id(), staff) }
    }

    @Test fun receiptsShowDepositReturnAndPaymentMethod() = runBlocking {
        val item = product()
        val (sale, lines) = store.checkout(listOf(CartLine(item, 200)), 0, "", 0, "", id(), staff, QRIS_METHOD)
        kas.returnSale(sale.id, listOf(ReturnItem(lines.single().id, 100, true)), "tidak cocok", CASH_METHOD, id(), staff)
        fun text(c: ReceiptContent) = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, c).preview().replace(Regex("\\s+"), " ")
        val note = text(ReceiptContent.SaleNote(sale, lines, "PJ-1", returns = kas.returns(sale.id).first()))
        for (v in listOf("QRIS 2.000", "RETUR", "tidak cocok", "Uang kembali 1.000")) assertTrue("$v | $note", v in note)
        assertFalse("QRIS tidak punya kembalian", "Kembali 0" in note)

        val t = ticket(150_000, 50_000)
        assertTrue("DP diterima 50.000" in text(ReceiptContent.Service(t, false, "A", deposit = 50_000)))
        repairs.apply(t, RepairAction.Collect("100000"), "", staff)
        val pickup = text(ReceiptContent.Service(repairs.ticket(t.id)!!, true, "A", deposit = 50_000))
        for (v in listOf("DP sudah dibayar -50.000", "TOTAL BAYAR Rp100.000", "Kembali 0")) assertTrue("$v | $pickup", v in pickup)
    }
}
