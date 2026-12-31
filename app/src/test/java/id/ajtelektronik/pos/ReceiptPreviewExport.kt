package id.ajtelektronik.pos

import java.io.File
import java.util.Base64
import java.time.Instant
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Menyusun semua jenis struk dengan penyusun struk aplikasi dan menyimpannya ke
 * app/build/receipt-preview/receipts.json, bahan halaman pratinjau struk.
 * Data di sini contoh untuk pratinjau, bukan transaksi toko.
 */
class ReceiptPreviewExport {
    private val at = Instant.parse("2026-12-24T03:15:00Z").toEpochMilli() // 10.15 WIB
    /** Setelan > Printer struk belum diisi (bawaan aplikasi): alamat, telepon, catatan kaki kosong dan tidak dicetak. */
    private val empty = ReceiptHeader()
    /** Setelan diisi. Alamat dan telepon di sini contoh, bukan data toko. */
    private val filled = ReceiptHeader(
        address = "Jl. Contoh No. 12, Lubuklinggau",
        phone = "0812-0000-0000",
        footer = "Terima kasih sudah belanja\ndan servis di AJT",
        hours = "08.00-17.00",
        warranty = "14 hari",
        website = "www.contoh.id",
    )

    private fun line(id: String, name: String, unit: String, quantity: Long, price: Long, cost: Long) =
        SaleLine(id, "s", id, name, quantity, unit, price, cost, price * quantity / 100)

    private val simple = listOf(line("a", "Lampu LED 12W", "PCS", 200, 38_000, 30_000), line("b", "Isolasi listrik", "PCS", 100, 6_000, 4_000))
    private val simpleSale = Sale("s", "o", "Rina", at, 82_000, 0, null, 82_000, 100_000)
    private val busy = listOf(
        line("c", "Kabel NYM 2x1,5", "METER", 1250, 9_500, 7_000),
        line("d", "Stop kontak 4 lubang dengan kabel 3 meter merk lokal", "PCS", 100, 45_000, 32_000),
        line("e", "MCB 10A", "PCS", 300, 54_000, 42_000),
    )
    private val busySale = Sale("s", "o", "Dedi", at, 325_750, 5_750, "Pelanggan tetap", 320_000, 350_000)
    private val ticket = Ticket("S-0142", "Pak Contoh", "0812-0000-0000", "", "TV LED 32 inci", "Mati total, lampu siaga berkedip",
        at - 3 * 86_400_000L, price = 175_000, cash = 200_000, pickedAt = at, paymentMethod = CASH_METHOD)

    /** Seperti di HP: logo dicetak (setelan bawaan "Cetak logo AJT di kepala struk" menyala). */
    private var header = empty
    private fun render(width: PaperWidth, content: ReceiptContent, copy: Boolean = false) =
        ReceiptRenderer.render(header, width, content, copy, logo = true)

    private fun cases(width: PaperWidth): List<Pair<String, RenderedReceipt>> = TestKind.entries.flatMap { kind ->
        TestLength.entries.map { length -> "Cetak tes ${kind.label} ${length.label.lowercase()}" to render(width, ReceiptContent.Test(kind, length)) }
    } + listOf(
        "Nota biasa" to render(width, ReceiptContent.SaleNote(simpleSale, simple, "2026-12-24 #001")),
        "Nota dengan diskon, barang meter, nama panjang" to
            render(width, ReceiptContent.SaleNote(busySale, busy, "2026-12-24 #002")),
        "Salinan nota" to render(width, ReceiptContent.SaleNote(simpleSale, simple, "2026-12-24 #001"), copy = true),
        "Nota dibatalkan" to render(width, ReceiptContent.SaleNote(
            simpleSale.copy(voidedAt = at + 600_000, voidedBy = "Rina", voidReason = "Salah input jumlah"), simple, "2026-12-24 #001"), copy = true),
        "Tanda terima servis" to render(width, ReceiptContent.Service(ticket, false, "Rina")),
        "Bukti pengambilan servis" to render(width, ReceiptContent.Service(ticket, true, "Dedi")),
        "Belanja dan servis" to render(width, ReceiptContent.Combined(ReceiptContent.SaleNote(simpleSale, simple, "2026-12-24 #003"),
            ReceiptContent.Service(ticket, true, "Rina"))),
    )

    private fun String.json() = "\"" + replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test fun exportAllReceipts() {
        val out = StringBuilder("[")
        var first = true
        for (style in ReceiptStyle.entries) for ((setting, chosen) in listOf("kosong" to empty, "diisi" to filled)) for (width in PaperWidth.entries) {
          header = chosen.copy(style = style)
          for ((name, receipt) in cases(width)) {
            assertTrue("$name ${width.label}: baris melebihi kertas", receipt.lines.all { it.span <= receipt.columns })
            assertTrue("$name ${width.label}: karakter di luar ASCII", receipt.lines.all { l -> l.text.all { it in ' '..'~' } })
            if (!first) out.append(",\n")
            first = false
            // Byte ESC/POS yang sungguh dikirim aplikasi ke printer.
            val escpos = Base64.getEncoder().encodeToString(EscPos.encode(receipt, false))
            out.append("{\"name\":${name.json()},\"gaya\":\"${style.code.lowercase()}\",\"setelan\":\"$setting\",\"paper\":${width.label.json()},\"columns\":${receipt.columns},\"bytes\":${EscPos.encode(receipt, false).size},\"escpos\":\"$escpos\",\"lines\":[")
            out.append(receipt.lines.joinToString(",") { "{\"t\":${it.text.json()},\"c\":${it.centered},\"b\":${it.bold},\"h\":${it.tall}}" })
            out.append("]}")
          }
        }
        out.append("]\n")
        File("build/receipt-preview").apply { mkdirs() }.resolve("receipts.json").writeText(out.toString())
    }

    /**
     * Isi mock-struk-ringkas-final, hanya untuk pratinjau berdampingan (data uji, bukan kode aplikasi):
     * struk ringkas dengan isi yang sama harus tampil sama dengan mock pada lebar yang sama.
     */
    @Test fun exportMockReplica() {
        val header = ReceiptHeader(address = "Jl. H. Matnur No.560, Lubuklinggau Barat I", phone = "0853-6733-7008",
            footer = "Terima kasih", warranty = "30 hari", website = "www.ajt.my.id", style = ReceiptStyle.COMPACT)
        val when_ = Instant.parse("2026-12-27T03:50:00Z").toEpochMilli() // 27/12/2026 10:50 WIB
        val items = listOf(line("a", "Kabel NYM 2x1,5", "PCS", 1000, 9_500, 0), line("b", "Stop kontak broco", "PCS", 400, 18_000, 0),
            line("c", "MCB 6A", "PCS", 100, 48_000, 0))
        val sale = Sale("s", "o", "Admin", when_, 215_000, 0, null, 215_000, 215_000)
        val ticket = Ticket("SV-0017", "Budi", "", "", "TV LED 32\"", "Mati total, ganti power supply", when_,
            price = 200_000, cash = 285_000, pickedAt = when_, paymentMethod = CASH_METHOD)
        val content = ReceiptContent.Combined(ReceiptContent.SaleNote(sale, items, "PJ-2512-0043"), ReceiptContent.Service(ticket, true, "Admin"))
        val out = StringBuilder("[")
        for ((i, width) in PaperWidth.entries.withIndex()) {
            val receipt = ReceiptRenderer.render(header, width, content, logo = true)
            assertTrue(receipt.lines.all { it.span <= receipt.columns })
            if (i > 0) out.append(",\n")
            val escpos = Base64.getEncoder().encodeToString(EscPos.encode(receipt, false))
            out.append("{\"name\":\"Mock ringkas\",\"gaya\":\"ringkas\",\"setelan\":\"mock\",\"paper\":${width.label.json()},\"columns\":${receipt.columns},\"bytes\":0,\"escpos\":\"$escpos\",\"lines\":[]}")
        }
        out.append("]\n")
        File("build/receipt-preview").apply { mkdirs() }.resolve("mock.json").writeText(out.toString())
    }
}
