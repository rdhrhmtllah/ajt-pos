package id.ajtelektronik.pos

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Kabar pelanggan lewat WhatsApp. Aturan dan kalimatnya harus sama dengan server (kabar.rs). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KabarTest {
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), StoreDatabase::class.java).allowMainThreadQueries().build()
    private val repairs = RepairRepository(db, StoreRepository(db))
    private val staff = Staff("Kasir", "kasir")
    private val day = 86_400_000L
    private val ticket = Ticket("AJT-1", "Dewi", "0812-3456-7890", "Alamat", "Radio", "Mati", 0, Stage.READY.name,
        price = 150_000, stageChangedAt = 0, number = "SV-00012")

    @After fun close() = db.close()

    @Test fun eachStepIsAskedOnce() {
        val r = 1_000 * day
        assertEquals(NewsStep.READY, newsDue(r, null, r))
        assertEquals("kabar dari sebelum dikerjakan ulang tidak berlaku", NewsStep.READY, newsDue(r, r - 1, r + 5))
        assertNull(newsDue(r, r + 1, r + 6 * day))
        assertEquals(NewsStep.WEEK, newsDue(r, r + 1, r + 7 * day))
        assertNull(newsDue(r, r + 7 * day, r + 29 * day))
        assertEquals(NewsStep.MONTH, newsDue(r, r + 7 * day, r + 30 * day))
    }

    @Test fun whatsappNumber() {
        assertEquals("6281234567890", whatsappNumber("0812-3456-7890"))
        assertEquals("6281234567890", whatsappNumber("+62 812 3456 7890"))
        assertEquals("6281234567890", whatsappNumber("81234567890"))
        assertEquals("60123456789", whatsappNumber("+60 12 345 6789"))
        for (bad in listOf("", "0800", "021 5551234", "-")) assertNull(bad, whatsappNumber(bad))
    }

    @Test fun messageNamesThePriceAndWhatIsLeft() {
        val store = ReceiptSettings(storeName = "AJT Elektronik", openHours = "08.00–21.00")
        assertEquals("Halo Kak Dewi, Radio dengan nomor servis SV-00012 sudah selesai dan bisa diambil di AJT Elektronik.\n\n" +
            "Biaya: Rp150.000\nDP: Rp50.000\nSisa bayar: Rp100.000\nJam buka: 08.00–21.00\n\nTerima kasih.", newsMessage(ticket, store, 50_000, day))
        assertTrue("sejak 8 hari lalu" in newsMessage(ticket, store, 0, 8 * day))
        val cancelled = newsMessage(ticket.copy(cancelled = true, price = 0), store.copy(openHours = ""), 50_000, day)
        assertEquals("Halo Kak Dewi, Radio dengan nomor servis SV-00012 tidak jadi diservis dan bisa diambil di AJT Elektronik.\n\n" +
            "DP Rp50.000 dikembalikan saat barang diambil.\n\nTerima kasih.", cancelled)
    }

    @Test fun sentNewsIsRememberedForTheTicket() = runBlocking {
        repairs.create("AJT-9", "Dewi", "081234567890", "Alamat", "Radio", "Mati", staff)
        try { repairs.newsSent("AJT-9", staff); fail("belum siap diambil") } catch (_: IllegalArgumentException) { }
        repairs.apply(repairs.ticket("AJT-9")!!, RepairAction.Start, "", staff)
        repairs.apply(repairs.ticket("AJT-9")!!, RepairAction.Ready("1000"), "", staff)
        assertNull(repairs.ready.first().single().told)
        repairs.newsSent("AJT-9", staff)
        val row = repairs.ready.first().single()
        assertNull(newsDue(row.ticket.stageChangedAt!!, row.told, System.currentTimeMillis()))
        assertTrue(db.dao().audit().first().any { it.description == "AJT-9 · Pelanggan dikabari: siap diambil" })
    }
}
