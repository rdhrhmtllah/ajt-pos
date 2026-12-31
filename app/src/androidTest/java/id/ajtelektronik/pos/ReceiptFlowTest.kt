package id.ajtelektronik.pos

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptFlowTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation

    @Test fun automaticPrintFailureCanRetryAndHistoryPrintsCopyWithoutAnotherSale() {
        val name = "uji-struk-${UUID.randomUUID()}"
        val fake = FakeReceiptPrinter()
        val db = Room.databaseBuilder(context, StoreDatabase::class.java, name).build()
        val store = StoreRepository(db)
        val staff = Staff("Rani Uji")
        val pin = "275368"
        runBlocking {
            store.createOperator(staff.name, pin)
            store.saveProduct(null, ProductDraft("Saklar Uji", "Listrik", UnitOfSale.PCS, "1500", "1000"), pin, staff)
            val product = store.inventory.first().single()
            store.receiveStock(product.id, "10", false, "10000", "", staff, "stok-uji")
            db.dao().saveReceiptSettings(ReceiptSettings(printerName = fake.device.name,
                printerAddress = fake.device.address, autoPrint = true, footer = "Terima kasih"))
        }
        StoreViewModel.environmentForTest = ReceiptTestEnvironment(name, fake)
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            tap(staff.name)
            tap("Setelan")
            tap("Printer struk")
            find("58 mm")
            capture("01-setelan-printer")
            tap("Cetak tes", scroll = true)
            find("Data dikirim.", exact = false)
            assertTrue(fake.documents.single().contains("CETAK TES"))
            tap("Tutup")

            tap("Kasir")
            tap("Tambah Saklar Uji")
            tap("Bayar Rp1.500")
            tap("Rp2.000")
            tap("Bayar")
            find("Pembayaran berhasil")
            find("Kembalian")
            find("Rp500")
            find("Kertas printer habis.", exact = false, scroll = true)
            capture("02-cetak-gagal")
            val sale = runBlocking { db.dao().sales().first().single() }
            assertEquals(1500L, sale.total)

            tap("Coba lagi", scroll = true)
            find("Data dikirim.", exact = false)
            capture("03-pembayaran-berhasil")
            assertEquals(2, fake.documents.size)
            assertFalse(fake.documents.last().contains("SALINAN"))
            tap("Selesai")
            tap("Laporan")
            tap("Nota")
            tap("Nota #001")
            find("Rincian penjualan")
            tap("Cetak ulang struk", scroll = true)
            find("Data dikirim.", exact = false)
            capture("04-rincian-salinan")
            assertEquals(3, fake.documents.size)
            assertTrue(fake.documents.last().contains("SALINAN"))
            runBlocking {
                assertEquals(listOf(sale.id), db.dao().sales().first().map { it.id })
                val prints = db.dao().audit().first().filter { it.referenceId == sale.id && it.description.contains("data dikirim") }
                assertEquals(2, prints.size)
                assertTrue(prints.all { it.operatorName == staff.name && it.createdAt >= sale.createdAt })
                assertTrue(prints.any { it.description.contains("Cetak ulang (SALINAN)") })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            StoreViewModel.environmentForTest = null
            db.close()
            context.deleteDatabase(name)
            context.deleteSharedPreferences(name)
        }
    }

    private fun tap(label: String, scroll: Boolean = false) {
        find(label, scroll = scroll) { node ->
            val clickable = generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }

    private fun find(
        label: String,
        exact: Boolean = true,
        scroll: Boolean = false,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 15_000
        var scrollAt = SystemClock.uptimeMillis() + 900
        var lastTree = emptyList<String>()
        do {
            val nodes = automation.rootInActiveWindow?.let(::tree)?.toList().orEmpty()
            val matching = nodes.firstOrNull { node ->
                sequenceOf(node.text, node.contentDescription).filterNotNull().any {
                    if (exact) it.toString() == label else it.contains(label)
                } && node.isVisibleToUser && accept(node)
            }
            if (matching != null) return matching
            lastTree = nodes.flatMap { listOfNotNull(it.text?.toString(), it.contentDescription?.toString()) }
            if (scroll && SystemClock.uptimeMillis() >= scrollAt) {
                nodes.firstOrNull { node ->
                    node.isVisibleToUser && node.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id }
                }?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id)
                scrollAt = SystemClock.uptimeMillis() + 900
            }
            SystemClock.sleep(150)
        } while (SystemClock.uptimeMillis() < until)
        error("Tidak menemukan '$label'. Teks tersedia: $lastTree")
    }

    private fun tree(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (i in 0 until node.childCount) node.getChild(i)?.let { yieldAll(tree(it)) }
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureReceipts") != "true" ||
            !Build.FINGERPRINT.startsWith("generic") && !Build.PRODUCT.contains("sdk")) return
        instrumentation.waitForIdleSync()
        val image = requireNotNull(automation.takeScreenshot())
        File(context.filesDir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private class FakeReceiptPrinter : ReceiptPrinter {
        val device = PairedPrinter("00:11:22:33:44:55", "Thermal Bluetooth Uji")
        val documents = CopyOnWriteArrayList<String>()
        private val failFirstSale = AtomicBoolean(true)
        override fun availability() = PrinterAvailability(listOf(device))
        override suspend fun send(address: String?, data: ByteArray, pause: Long, onConnected: () -> Unit) {
            check(address == device.address)
            onConnected()
            val document = data.toString(Charsets.US_ASCII)
            if (document.contains("Nota ") && failFirstSale.getAndSet(false)) throw PrinterFailure(PrinterProblem.PAPER)
            documents += document
        }
    }
}
