package id.ajtelektronik.pos

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ReceiptRendererTest {
    private val created = Instant.parse("2026-12-07T18:21:00Z").toEpochMilli()
    private val sale = Sale("sale", "staff", "José", created, 2_500_000_000, 1_234_567, "Langganan",
        2_498_765_433, 3_000_000_000)
    private val line = SaleLine("line", "sale", "product",
        "Kabel édisi 2×1,5 mm gulung ExtraPanjangTanpaSpasiYangHarusTerpotongRapi", 250, "METER", 1_000_000_000,
        100, 2_500_000_000)

    @Test fun narrowAndWideReceiptsWrapAndPreserveIndonesianAmounts() {
        val note = ReceiptContent.SaleNote(sale, listOf(line), "2026-12-08 #001")
        val header = ReceiptHeader(address = "Jl. Uji", phone = "012345", footer = "Terima kasih")
        val narrow = ReceiptRenderer.render(header, PaperWidth.MM58, note)
        val wide = ReceiptRenderer.render(header, PaperWidth.MM80, note)
        for (receipt in listOf(narrow, wide)) {
            assertTrue(receipt.lines.all { row -> row.text.length <= receipt.columns && row.text.all { it in ' '..'~' } })
            val preview = receipt.preview()
            assertTrue(preview.contains("Kabel edisi 2x1,5 mm"))
            // Baris lanjutan diawali margin, jadi sambungkan tanpa spasi margin.
            assertTrue(preview.replace(Regex("\n *"), "").contains("ExtraPanjangTanpaSpasiYangHarusTerpotongRapi"))
            assertTrue(preview.contains("08/12/2026 01:21 WIB"))
            assertTrue(preview.contains("Petugas: Jose"))
            assertTrue(preview.contains("2,5 m x Rp1.000.000.000"))
            assertTrue(preview.contains("Rp2.500.000.000"))
            assertTrue(preview.contains("Rp2.498.765.433"))
            assertTrue(preview.contains("Alasan: Langganan"))
            assertTrue(preview.contains("Rp501.234.567"))
            assertTrue(preview.contains("Terima kasih"))
            val margin = PaperWidth.entries.first { it.columns == receipt.columns }.margin
            assertTrue(receipt.lines.any { it.text == " ".repeat(margin) + "-".repeat(receipt.columns - 2 * margin) })
            // Isi tidak menyentuh tepi: baris rata kiri diawali margin, tidak ada yang melewati margin kanan.
            assertTrue(receipt.lines.filter { !it.centered && it.text.isNotEmpty() }.all { it.text.startsWith(" ".repeat(margin)) })
            assertTrue(receipt.lines.all { it.text.trimEnd().length <= receipt.columns - margin })
        }
        assertTrue(narrow.lines.size > wide.lines.size)
    }

    @Test fun voidCopyAndServiceHaveTheirOwnContent() {
        val void = sale.copy(voidedAt = sale.createdAt + 1, voidedBy = "Bu Sari", voidReason = "Barang salah")
        val preview = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58,
            ReceiptContent.SaleNote(void, listOf(line), "2026-12-08 #001"), copy = true).preview()
        for (value in listOf("BATAL", "SALINAN", "Bu Sari", "Barang salah")) assertTrue(preview.contains(value))

        val ticket = Ticket("AJT-123", "Dewi", "", "", "Radio", "Tidak menyala", created,
            price = 10_000, cash = 20_000, pickedAt = created + 1)
        val intake = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, ReceiptContent.Service(ticket, false, "Rani")).preview()
        for (value in listOf("PENERIMAAN SERVIS", "AJT-123", "Dewi", "Radio", "Tidak menyala")) assertTrue(intake.contains(value))
        assertFalse(intake.contains("Biaya final"))
        val pickup = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM80, ReceiptContent.Service(ticket, true, "Rani")).preview()
        for (value in listOf("PENGAMBILAN SERVIS", "Biaya final", "Tunai diterima", "Kembalian", "Rp20.000")) assertTrue(pickup.contains(value))
    }

    @Test fun testPrintShowsRulerAndClearlyMarkedSampleNote() {
        for (width in PaperWidth.entries) {
            val test = ReceiptRenderer.render(ReceiptHeader(), width, ReceiptContent.Test)
            val text = test.preview()
            assertTrue(test.lines.any { it.text == "0123456789".repeat(5).take(width.columns) })
            for (value in listOf("CETAK TES", "CONTOH NOTA", "bukan transaksi", "2,5 m x Rp9.500", "Rp23.750", "Rp140.000", "Kembalian", "-Rp4.750", "Angka di atas harus 1 baris"))
                assertTrue("$value ${width.label}", text.contains(value))
            assertTrue(test.lines.all { it.text.length <= width.columns })
            // Hanya penggaris yang memakai lebar penuh; isi lain berhenti sebelum margin kanan.
            assertTrue(test.lines.filter { !it.text.startsWith("0123") }.all { it.text.trimEnd().length <= width.columns - width.margin })
            assertFalse(text.contains("Rp-"))
        }
    }

    @Test fun cashOnlyLinesAreHiddenForOtherPaymentMethods() {
        val cash = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, ReceiptContent.SaleNote(sale, listOf(line), "1")).preview()
        assertTrue(cash.contains("Tunai diterima") && cash.contains("Kembalian"))
        val qris = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58,
            ReceiptContent.SaleNote(sale.copy(paymentMethod = "QRIS", cashReceived = sale.total), listOf(line), "1")).preview()
        assertTrue(qris.contains("Dibayar dengan QRIS"))
        assertFalse(qris.contains("Tunai diterima") || qris.contains("Kembalian"))
    }

    @Test fun escPosBytesIncludeFormattingFeedAndOptionalCut() {
        val receipt = RenderedReceipt(32, listOf(ReceiptLine("AJT", centered = true, bold = true, tall = true)))
        val withoutCut = byteArrayOf(
            0x1b, 0x40, 0x1b, 0x74, 0, 0x1b, 0x4a, 20, 0x1b, 0x61, 1, 0x1b, 0x45, 1,
            0x1d, 0x21, 1, 0x41, 0x4a, 0x54, 0x0a, 0x1b, 0x61, 0, 0x1b, 0x45, 0,
            0x1d, 0x21, 0, 0x1b, 0x4a, 20, 0x1b, 0x64, 4,
        )
        assertArrayEquals(withoutCut, EscPos.encode(receipt, cut = false))
        assertArrayEquals(withoutCut + byteArrayOf(0x1d, 0x56, 1), EscPos.encode(receipt, cut = true))
    }

    @Test fun logoIsSentAsRasterBandsBeforeTextAndCentredOnWidePaper() {
        val receipt = RenderedReceipt(32, listOf(ReceiptLine("AJT")), logo = true)
        val bytes = EscPos.encode(receipt, cut = false)
        val plain = EscPos.encode(receipt.copy(logo = false), cut = false)
        val bands = (ReceiptLogo.HEIGHT + 23) / 24
        // ESC a 0 + tiap pita: GS v 0 (8 byte) + 48 byte per baris.
        assertEquals(plain.size + 3 + bands * 8 + ReceiptLogo.HEIGHT * 48, bytes.size)
        assertArrayEquals(byteArrayOf(0x1b, 0x40, 0x1b, 0x74, 0, 0x1b, 0x4a, 20, 0x1b, 0x61, 0, 0x1d, 0x76, 0x30, 0, 48, 0, 24, 0), bytes.copyOf(19))
        assertTrue("teks setelah logo", bytes.toString(Charsets.ISO_8859_1).endsWith("AJT\n" + String(byteArrayOf(0x1b, 0x61, 0, 0x1b, 0x45, 0, 0x1d, 0x21, 0, 0x1b, 0x4a, 20, 0x1b, 0x64, 4), Charsets.ISO_8859_1)))

        val narrow = ReceiptLogo.raster(384)
        val wide = ReceiptLogo.raster(576)
        assertEquals(384 / 8 * ReceiptLogo.HEIGHT, narrow.size)
        for (y in 0 until ReceiptLogo.HEIGHT) {
            // 80 mm: 12 byte kosong di kiri dan kanan, isi sama dengan versi 58 mm.
            assertArrayEquals(narrow.copyOfRange(y * 48, y * 48 + 48), wide.copyOfRange(y * 72 + 12, y * 72 + 60))
            assertTrue(wide.copyOfRange(y * 72, y * 72 + 12).all { it == 0.toByte() })
        }
        val ink = narrow.sumOf { Integer.bitCount(it.toInt() and 0xff) }
        assertTrue("logo tidak kosong dan tidak penuh: $ink titik", ink in 2_000..6_000)
        // Ruang kosong atas dan bawah (12 baris) tanpa tinta.
        assertTrue(narrow.copyOfRange(0, 12 * 48).all { it == 0.toByte() })
        assertTrue(narrow.copyOfRange((ReceiptLogo.HEIGHT - 12) * 48, narrow.size).all { it == 0.toByte() })
    }

    @Test fun withLogoStoreNameIsReplacedByLogoAndAddressFollows() {
        val header = ReceiptHeader(address = "Jl. Uji 1", phone = "WA 0812")
        val withLogo = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test, logo = true)
        val without = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test)
        assertTrue(withLogo.logo)
        assertFalse(without.logo)
        assertFalse("nama toko tidak dobel dengan logo", withLogo.preview().contains(DEFAULT_RECEIPT_NAME))
        assertEquals(listOf("Jl. Uji 1", "WA 0812"), withLogo.lines.take(2).map { it.text })
        assertEquals(DEFAULT_RECEIPT_NAME, without.lines.first().text)
        assertTrue(without.lines.first().tall)
        assertEquals(without.lines.drop(1), withLogo.lines)
    }

    @Test fun sectionsGetExtraFeedWithoutDoubleGapBeforeRule() {
        // Harga biasa, supaya "Subtotal barang" dan nominalnya muat satu baris.
        val small = line.copy(productName = "Lampu LED", quantity = 100, unit = "PCS", price = 38_000, total = 38_000)
        val note = ReceiptContent.SaleNote(sale, listOf(small, small.copy(id = "line2")), "1")
        val receipt = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, note)
        val rules = receipt.lines.filter { it.text.trim().all { c -> c == '-' } && it.text.isNotBlank() }
        assertTrue(rules.all { it.after == 8 })
        val itemEnds = receipt.lines.filter { it.text.contains("Subtotal barang") }
        assertTrue(itemEnds.all { it.after == 6 })
        val afterLastItem = receipt.lines[receipt.lines.lastIndexOf(itemEnds.last()) + 1]
        assertEquals(2, afterLastItem.before)
        val bytes = EscPos.encode(receipt, cut = false).toList()
        assertTrue(bytes.windowed(3).any { it == listOf<Byte>(0x1b, 0x4a, 8) })
    }
}
