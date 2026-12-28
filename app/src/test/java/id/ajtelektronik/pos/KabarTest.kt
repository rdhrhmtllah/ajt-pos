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

    /** Isi nota WhatsApp harus sama angkanya dengan struk cetak. */
    @Test fun serviceNoteAsMessage() = runBlocking {
        val store = ReceiptSettings(storeName = "AJT Elektronik", address = "Jl. Yos Sudarso", footer = "Terima kasih", serviceWarranty = "30 hari")
        val intake = serviceNoteMessage(ReceiptContent.Service(ticket.copy(stage = Stage.RECEIVED.name, price = null), false, "Rina", 50_000), store)
        assertEquals("*AJT Elektronik*\nJl. Yos Sudarso\n\n*Nota penerimaan servis*\nNo. servis: *SV-00012*\nTanggal: 01/01/1970 07:00\nPelanggan: Dewi\n" +
            "Barang: Radio\nKeluhan: Mati\nPetugas: Rina\n\nDP diterima: Rp50.000\n\nSimpan pesan ini dan tunjukkan nomor servisnya saat mengambil barang.\n\nTerima kasih", intake)
        val done = ticket.copy(stage = Stage.COLLECTED.name, pickedAt = 0, cash = 100_000, paymentMethod = QRIS_METHOD)
        val pickup = serviceNoteMessage(ReceiptContent.Service(done, true, "Rina", 50_000), store)
        assertTrue(pickup, "Biaya servis: Rp150.000\nDP sudah dibayar: Rp50.000\n*Dibayar saat pengambilan: Rp100.000* ($QRIS_METHOD)\nGaransi servis: 30 hari" in pickup)
        val over = serviceNoteMessage(ReceiptContent.Service(done.copy(price = 30_000, cash = 0), true, "Rina", 50_000), store)
        assertTrue(over, "DP dikembalikan: Rp20.000" in over && "pengambilan: Rp0*" in over)
        val void = serviceNoteMessage(ReceiptContent.Service(done.copy(price = 0, cash = 0, cancelled = true), true, "Rina"), store)
        assertTrue(void, "Servis dibatalkan" in void && "Garansi" !in void)
        val temporary = serviceNoteMessage(ReceiptContent.Service(ticket.copy(number = null, tempNumber = "S-A-0001"), false, "Rina"), store)
        assertTrue(temporary, "S-A-0001* (sementara, nomor resmi menyusul)" in temporary)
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
