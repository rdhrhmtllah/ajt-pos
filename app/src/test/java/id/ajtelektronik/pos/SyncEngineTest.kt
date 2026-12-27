package id.ajtelektronik.pos

import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

/**
 * Uji mesin sinkron HP dengan server uji sungguhan (bukan server produksi). Dilewati bila AJT_UJI_SERVER tidak diisi.
 *
 *   AJT_UJI_SERVER=http://<server uji>  AJT_UJI_KEY=<kunci daftar server uji>
 *   AJT_UJI_USER / AJT_UJI_PASS: akun berizin jual dan ubah barang di server uji.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncEngineTest {
    private val server = System.getenv("AJT_UJI_SERVER").orEmpty().trimEnd('/')
    private val key = System.getenv("AJT_UJI_KEY").orEmpty()
    private val user = System.getenv("AJT_UJI_USER").orEmpty()
    private val pass = System.getenv("AJT_UJI_PASS").orEmpty()

    private class Client(name: String, server: String, key: String) {
        val app = RuntimeEnvironment.getApplication()
        val db: StoreDatabase = Room.inMemoryDatabaseBuilder(app, StoreDatabase::class.java).build()
        val sync = ServerSync(app, db, CoroutineScope(SupervisorJob() + Dispatchers.IO), "uji-$name-${System.nanoTime()}")
        val store = StoreRepository(db, tempNumber = { sync.nextTempNumber() })
        val token: String = post("$server/api/v1/daftar", JSONObject().put("key", key).put("name", "Uji Robolectric $name")).getString("token")
    }

    @Test fun twoPhonesShareCentralDataAndNumbers() = runBlocking {
        assumeTrue("server uji tidak diatur", server.isNotBlank() && key.isNotBlank() && user.isNotBlank())
        val a = Client("a", server, key)
        val b = Client("b", server, key)
        for (c in listOf(a, b)) {
            c.sync.useServerForTest(server, c.token)
            c.sync.login(user, pass)
            c.sync.currentUser = user
            c.sync.syncOnce()
            assertTrue("data pertama turun dari server", c.sync.status.ready)
        }
        val staff = Staff("Uji Robolectric", user)

        // Penjualan di A: nomor resmi PJ dari server, nomor sementara S-<kode HP>-NNNN tersimpan.
        // Barang dibuat uji ini sendiri supaya tidak bergantung pada isi database uji.
        val name = "Uji Robolectric " + java.util.UUID.randomUUID().toString().take(8)
        a.store.saveProduct(null, ProductDraft(name, "Uji", UnitOfSale.PCS, "15000", "10000"), "", staff)
        val picked = a.store.inventory.first().first { it.name == name }
        // Stok masuk di A dulu (juga menguji peristiwa stok masuk), lalu jual 1.
        a.store.receiveStock(picked.id, "5", false, (maxOf(picked.averageCost, 1) * 5).toString(), "Uji", staff,
            java.util.UUID.randomUUID().toString(), confirmed = true)
        val item = a.db.dao().item(picked.id)!!
        assertTrue(item.available >= 200)
        val (sale, _) = a.store.checkout(listOf(CartLine(item, 100)), 0, "", item.price, "", java.util.UUID.randomUUID().toString(), staff)
        assertTrue(sale.tempNumber!!.startsWith("S-"))
        a.sync.syncOnce()
        val numbered = a.db.dao().sale(sale.id)!!
        assertTrue("nomor resmi: ${numbered.number}", numbered.number!!.matches(Regex("PJ-\\d{4}-\\d{4,}")))

        // B melihat nota yang sama dengan nomor yang sama, dan stok yang sama.
        b.sync.syncOnce()
        val seen = b.db.dao().sale(sale.id)
        assertNotNull("nota dari HP A ada di HP B", seen)
        assertEquals(numbered.number, seen!!.number)
        assertEquals(a.db.dao().item(item.id)!!.available, b.db.dao().item(item.id)!!.available)

        // Tabrakan: A dan B mengubah harga barang yang sama. A duluan; perubahan B ditolak, B kembali ke harga A.
        val draft = { price: Long -> ProductDraft(item.name, item.category, item.unitOfSale, price.toString(), item.averageCost.toString(),
            (item.minimum / 100).toString(), item.barcode.orEmpty()) }
        a.store.saveProduct(item.id, draft(item.price + 7), "", staff)
        b.store.saveProduct(item.id, draft(item.price + 9), "", staff)
        a.sync.syncOnce()
        b.sync.syncOnce()
        assertEquals(item.price + 7, b.db.dao().item(item.id)!!.price)
        assertTrue("B diberi tahu penolakan", b.sync.notices().any { "tidak disimpan" in it.second })
        // Kembalikan harga semula.
        a.sync.syncOnce()
        a.store.saveProduct(item.id, draft(item.price), "", staff)
        a.sync.syncOnce()
        b.sync.syncOnce()
        assertEquals(item.price, b.db.dao().item(item.id)!!.price)

        // Batal di B atas nota A: tersinkron ke A.
        b.store.voidSale(sale.id, "Uji sinkron", "", staff)
        b.sync.syncOnce()
        a.sync.syncOnce()
        assertNotNull(a.db.dao().sale(sale.id)!!.voidedAt)
        // Offline: nota dibuat tanpa kirim (struk sementara), nomor resmi datang saat sinkron; nomor sementara tetap tercatat.
        val (offline, _) = a.store.checkout(listOf(CartLine(a.db.dao().item(item.id)!!, 100)), 0, "", item.price, "",
            java.util.UUID.randomUUID().toString(), staff)
        a.sync.markOffline("Sale", offline.id)
        assertNull(a.db.dao().sale(offline.id)!!.number)
        a.sync.syncOnce()
        val final = a.db.dao().sale(offline.id)!!
        assertTrue(final.number!!.startsWith("PJ-"))
        assertEquals(offline.tempNumber, final.tempNumber)
        assertEquals(1L, final.tempPrinted)
        b.sync.syncOnce()
        val other = b.db.dao().sale(offline.id)!!
        assertEquals(final.number, other.number)
        assertEquals("HP lain tahu struk sementara pernah dicetak", 1L, other.tempPrinted)
        // Nomor di struk pelanggan ditemukan di HP mana pun: nomor sementara maupun resmi.
        assertEquals(listOf(offline.id), b.store.salesByNumber(offline.tempNumber!!.lowercase(), 10).first().map { it.id })
        assertEquals(offline.id, b.store.salesByNumber(final.number!!, 10).first().first().id)
        assertTrue(b.store.salesByNumber("S-%", 10).first().isEmpty())

        // Struk sementara tercetak setelah server telanjur menerima nota: penandanya menyusul.
        val (late, _) = a.store.checkout(listOf(CartLine(a.db.dao().item(item.id)!!, 100)), 0, "", item.price, "",
            java.util.UUID.randomUUID().toString(), staff)
        a.sync.syncOnce()
        assertNull(a.db.dao().sale(late.id)!!.tempPrinted)
        a.sync.markOffline("Sale", late.id)
        a.sync.syncOnce()
        b.sync.syncOnce()
        assertEquals(1L, a.db.dao().sale(late.id)!!.tempPrinted)
        assertEquals(1L, b.db.dao().sale(late.id)!!.tempPrinted)

        // Server menolak kiriman online (stok habis dijual B), tetapi struk sementara sudah tercetak: nota tetap diterima, tidak hilang.
        val left = a.db.dao().item(item.id)!!.available
        val aItem = a.db.dao().item(item.id)!!
        val (sold, _) = b.store.checkout(listOf(CartLine(b.db.dao().item(item.id)!!, left)), 0, "", item.price * left / 100, "",
            java.util.UUID.randomUUID().toString(), staff)
        b.sync.syncOnce()
        val (raced, _) = a.store.checkout(listOf(CartLine(aItem, 100)), 0, "", item.price, "", java.util.UUID.randomUUID().toString(), staff)
        a.db.openHelper.writableDatabase.execSQL("INSERT INTO SyncApplying(x) VALUES (1)")
        a.db.openHelper.writableDatabase.execSQL("UPDATE Sale SET tempPrinted = 1 WHERE id = ?", arrayOf<Any?>(raced.id))
        a.db.openHelper.writableDatabase.execSQL("DELETE FROM SyncApplying")
        a.sync.syncOnce()
        val kept = a.db.dao().sale(raced.id)
        assertNotNull("nota yang struknya sudah tercetak tidak boleh hilang", kept)
        assertTrue(kept!!.number!!.startsWith("PJ-"))
        assertEquals(1L, kept.tempPrinted)
        b.sync.syncOnce()
        assertEquals(kept.number, b.db.dao().sale(raced.id)!!.number)
        for (id in listOf(sold.id, raced.id, late.id)) { b.store.voidSale(id, "Uji sinkron", "", staff); b.sync.syncOnce() }
        a.sync.syncOnce()

        // Tiket servis: nomor SV dari server, tampil sama di B.
        val repairs = RepairRepository(b.db, b.store)
        val ticketId = "AJT-UJI" + (100000..999999).random()
        repairs.create(ticketId, "Pelanggan uji", "0800", "Alamat", "Kipas", "Mati total", staff)
        b.sync.syncOnce()
        a.sync.syncOnce()
        val ticket = a.db.repairs().ticket(ticketId)!!
        assertTrue("nomor servis: ${ticket.number}", ticket.number!!.matches(Regex("SV-\\d{5,}")))
        assertEquals(ticket.number, b.db.repairs().ticket(ticketId)!!.displayNumber)

        // Kas, DP, dan retur: angka dan stok sama di dua HP, dan server menolak retur kedua atas barang yang sama.
        val kasA = CashRepository(a.db, a.store)
        val kasB = CashRepository(b.db, b.store)
        val uuid = { java.util.UUID.randomUUID().toString() }
        val (bought, boughtLines) = a.store.checkout(listOf(CartLine(a.db.dao().item(item.id)!!, 100)), 0, "", 0, "", uuid(), staff, QRIS_METHOD)
        repairs.create("$ticketId-DP", "Pelanggan DP", "0800", "Alamat", "Kipas", "Mati", staff, 25_000, CASH_METHOD, warrantyOf = ticketId)
        a.sync.syncOnce(); b.sync.syncOnce(); a.sync.syncOnce()
        assertEquals(QRIS_METHOD, b.db.dao().sale(bought.id)!!.paymentMethod)
        assertEquals(25_000, kasA.held("$ticketId-DP").first())
        assertEquals(ticketId, a.db.repairs().ticket("$ticketId-DP")!!.warrantyOf)
        val back = listOf(ReturnItem(boughtLines.single().id, 100, true))
        kasA.returnSale(bought.id, back, "Uji sinkron", QRIS_METHOD, uuid(), staff)
        val second = uuid()
        kasB.returnSale(bought.id, back, "Uji sinkron", QRIS_METHOD, second, staff)
        a.sync.syncOnce()
        assertEquals(NumberResult.Final(""), a.sync.awaitSent("CashEntry", a.db.cash().entries(0).first().first { it.kind == "RETUR" }.id, 1_000))
        b.sync.syncOnce()
        assertTrue("retur ganda dibatalkan di HP B", b.db.cash().returnsOf(second).isEmpty())
        assertEquals(1, kasB.returns(bought.id).first().size)
        assertEquals(a.db.dao().item(item.id)!!.available, b.db.dao().item(item.id)!!.available)
        kasB.returnDeposit("$ticketId-DP", CASH_METHOD, uuid(), staff)
        kasB.count(kasB.expected().first(), "Uji sinkron", uuid(), staff)
        b.sync.syncOnce(); a.sync.syncOnce()
        assertEquals(kasB.expected().first(), kasA.expected().first())

        // HP baru: antrean gaya lama tidak membuat sinkron macet walau jalur lama ditutup, dan data yang tidak
        // diterima sebagai data lama (dibuat setelah pindah) tetap ada di HP, tidak dihapus.
        val c = Client("c", server, key)
        c.sync.useServerForTest(server, c.token)
        c.sync.login(user, pass)
        c.sync.currentUser = user
        val raw = c.db.openHelper.writableDatabase
        SyncSchema.install(raw)
        val category = "Uji antrean " + java.util.UUID.randomUUID().toString().take(8)
        raw.execSQL("INSERT INTO Category(name) VALUES (?)", arrayOf<Any?>(category))
        raw.execSQL("INSERT INTO SyncApplying(x) VALUES (1)")
        val local = numbered.copy(id = java.util.UUID.randomUUID().toString(), createdAt = System.currentTimeMillis() + 86_400_000L, number = null, voidedAt = null)
        c.db.dao().insertSale(local)
        raw.execSQL("DELETE FROM SyncApplying")
        c.sync.syncOnce()
        assertTrue(c.sync.status.ready)
        assertNotNull("data yang tidak diterima server tidak boleh hilang dari HP", c.db.dao().sale(local.id))
        assertNull(c.db.dao().sale(local.id)!!.number)
        b.sync.syncOnce()
        assertNull(b.db.dao().sale(local.id))
        b.db.openHelper.readableDatabase.query("SELECT 1 FROM Category WHERE name = ?", arrayOf(category)).use { assertTrue("antrean lama sampai ke HP lain", it.moveToFirst()) }
        c.db.close()

        assertNull(b.sync.status.lastError)
        assertEquals(0, a.sync.status.pending + b.sync.status.pending)
        a.db.close(); b.db.close()
    }

    private companion object {
        fun post(url: String, body: JSONObject): JSONObject {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val text = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }
            require(c.responseCode in 200..299) { "daftar gagal ${c.responseCode}: $text" }
            return JSONObject(text)
        }
    }
}
