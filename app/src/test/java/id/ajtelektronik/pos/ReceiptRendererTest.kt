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
    private val ticket = Ticket("SV-9", "Dewi", "", "", "Radio", "Tidak menyala sama sekali setelah kena air hujan", created,
        price = 10_000, cash = 20_000, pickedAt = created + 1)
    private val header = ReceiptHeader(address = "Jl. Uji", phone = "012345", footer = "Terima kasih", hours = "08.00-17.00",
        warranty = "7 hari")

    private fun RenderedReceipt.fits() = lines.all { row ->
        fits(row) && row.text.all { it in ' '..'~' } &&
            // Selain penggaris Cetak tes, isi tidak melewati margin kanan.
            (row.text.startsWith("0123") || row.style != LineStyle.TEXT || row.centered || image || row.span <= columns - margin)
    }

    @Test fun narrowAndWideReceiptsWrapAndPreserveIndonesianAmounts() {
        val note = ReceiptContent.SaleNote(sale, listOf(line), "2026-12-08 #001")
        val narrow = ReceiptRenderer.render(header, PaperWidth.MM58, note)
        val wide = ReceiptRenderer.render(header, PaperWidth.MM80, note)
        for (receipt in listOf(narrow, wide)) {
            assertTrue(receipt.fits())
            val preview = receipt.preview()
            assertTrue(preview.contains("Kabel edisi 2x1,5 mm"))
            assertTrue(preview.replace(Regex("\n *"), "").contains("ExtraPanjangTanpaSpasiYangHarusTerpotongRapi"))
            for (value in listOf("No. Nota", "2026-12-08 #001", "08/12/2026 01:21", "Kasir", "Jose", "2,5 m x 1.000.000.000",
                "2.500.000.000", "Diskon", "-1.234.567", "Langganan", "Subtotal belanja", "2.498.765.433", "TOTAL BAYAR",
                "Rp2.498.765.433", "Tunai", "3.000.000.000", "Kembali", "501.234.567", "Terima kasih"))
                assertTrue("$value ${receipt.columns}", preview.contains(value))
            // Belanja saja: tidak ada bagian servis, tidak ada baris garansi, tidak ada pelanggan kosong.
            assertFalse(preview.contains("SERVIS") || preview.contains("Garansi") || preview.contains("Pelanggan"))
            // Rata kiri dan pita sejajar margin; garis putus-putus selebar isi.
            assertTrue(receipt.lines.filter { !it.centered && it.text.isNotEmpty() && !it.text.startsWith("0123") }.all { it.indent == receipt.margin })
            assertTrue(receipt.lines.any { it.text == "-".repeat(receipt.contentWidth) })
            // Bagian dibuka garis dobel, judul tebal di tengah, garis tebal.
            val title = receipt.lines.indexOfFirst { it.text == "BELANJA" }
            assertTrue(receipt.lines[title].centered && receipt.lines[title].bold)
            assertEquals(LineStyle.DOUBLE_RULE, receipt.lines[title - 1].style)
            assertEquals(LineStyle.THICK_RULE, receipt.lines[title + 1].style)
            assertEquals(1, receipt.lines.count { it.style == LineStyle.THICK_RULE })
        }
        assertEquals(2, PaperWidth.MM58.margin)
        assertEquals(3, PaperWidth.MM80.margin)
        assertTrue(narrow.lines.size > wide.lines.size)
    }

    @Test fun headerPrintsOnlyWhatSettingsHold() {
        val full = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.SaleNote(sale, listOf(line), "1"), logo = true)
        assertEquals(listOf("Jl. Uji", "WA 012345 | 08.00-17.00"), full.lines.take(2).map { it.text })
        assertFalse("nama toko tidak dobel dengan logo", full.preview().contains(DEFAULT_RECEIPT_NAME))
        // Setelan kosong: tidak ada alamat, WA, jam, penutup, dan tidak ada tulisan pengganti.
        val empty = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, ReceiptContent.SaleNote(sale, listOf(line), "1"), logo = true)
        assertEquals(LineStyle.DOUBLE_RULE, empty.lines.first().style)
        assertTrue(empty.lines.none { it.text.contains("Pelanggan") })
        assertFalse(empty.preview().contains("WA") || empty.preview().contains("Setelan") || empty.preview().contains("Terima"))
        // Kepala, pembuka BELANJA, TOTAL; penutup kosong: tidak ada garis dobel penutup.
        assertEquals(3, empty.lines.count { it.style == LineStyle.DOUBLE_RULE })
        // Tanpa logo: nama toko jadi kepala struk.
        val noLogo = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test())
        assertEquals(DEFAULT_RECEIPT_NAME, noLogo.lines.first().text)
        assertTrue(noLogo.lines.first().tall)
        // Nomor WA dan jam yang tidak muat satu baris dipecah, tidak terpotong.
        val long = ReceiptRenderer.render(header.copy(phone = "0812-3456-7890", hours = "Senin-Sabtu 08.00-17.00"), PaperWidth.MM58,
            ReceiptContent.Test(), logo = true)
        assertEquals(listOf("WA 0812-3456-7890", "Senin-Sabtu 08.00-17.00"), long.lines.drop(1).take(2).map { it.text })
    }

    @Test fun voidCopyAndServiceHaveTheirOwnContent() {
        val void = sale.copy(voidedAt = sale.createdAt + 1, voidedBy = "Bu Sari", voidReason = "Barang salah")
        val preview = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58,
            ReceiptContent.SaleNote(void, listOf(line), "2026-12-08 #001"), copy = true).preview()
        for (value in listOf("BATAL", "SALINAN", "Bu Sari", "Barang salah", "BELANJA")) assertTrue(preview.contains(value))

        val intake = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Service(ticket, false, "Rani"))
        val intakeText = intake.preview()
        for (value in listOf("TERIMA SERVIS", "SV-9", "Pelanggan", "Dewi", "Radio", "Petugas", "Rani")) assertTrue(value, intakeText.contains(value))
        assertTrue(intakeText.replace(Regex("\n +"), " ").contains("Tidak menyala sama sekali setelah kena air hujan"))
        assertFalse(intakeText.contains("TOTAL BAYAR") || intakeText.contains("Garansi") || intakeText.contains("BELANJA"))
        assertTrue(intake.fits())

        val pickup = ReceiptRenderer.render(header, PaperWidth.MM80, ReceiptContent.Service(ticket, true, "Rani"))
        val pickupText = pickup.preview()
        for (value in listOf("SERVIS", "Biaya servis", "Subtotal servis", "TOTAL BAYAR", "Rp10.000", "Tunai", "20.000", "Kembali",
            "Garansi servis 7 hari", "Kasir")) assertTrue(value, pickupText.contains(value))
        assertFalse(pickupText.contains("BELANJA") || pickupText.contains("No. Nota"))
        // Rincian berlabel: titik dua sejajar.
        val details = pickup.lines.filter { it.text.contains(" : ") }.map { it.text.indexOf(" : ") }
        assertEquals(2, details.size)
        assertEquals(1, details.distinct().size)
        assertTrue(pickup.fits())
    }

    @Test fun offlineSaleIsMarkedTemporaryAndReprintNamesTheTemporaryNumber() {
        val offline = sale.copy(tempNumber = "S-Z2-0007")
        val temp = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.SaleNote(offline, listOf(line), "S-Z2-0007"))
        val tempText = temp.preview()
        for (value in listOf("NOTA SEMENTARA", "S-Z2-0007", "Nomor nota resmi menyusul.")) assertTrue(value, tempText.contains(value))
        assertTrue(temp.fits())

        val final = offline.copy(number = "PJ-2612-0042")
        val reprint = ReceiptRenderer.render(header, PaperWidth.MM58,
            ReceiptContent.SaleNote(final, listOf(line), "PJ-2612-0042", replaces = "S-Z2-0007"), copy = true).preview()
            .replace(Regex("\\s+"), " ")
        for (value in listOf("SALINAN", "PJ-2612-0042", "Pengganti nota sementara S-Z2-0007")) assertTrue(value, reprint.contains(value))
        assertFalse(reprint.contains("NOTA SEMENTARA"))

        // Nota online: nomor resmi langsung, tanpa tanda sementara walau nomor sementara tercatat.
        val online = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.SaleNote(final, listOf(line), "PJ-2612-0042")).preview()
        assertFalse(online.contains("SEMENTARA") || online.contains("menyusul"))

        val ticketTemp = ReceiptRenderer.render(header, PaperWidth.MM58,
            ReceiptContent.Service(ticket.copy(id = "AJT-X", tempNumber = "S-Z2-0008"), false, "Rani")).preview()
        assertTrue(ticketTemp, ticketTemp.contains("S-Z2-0008") && ticketTemp.replace(Regex("\\s+"), " ").contains("nomor resmi menyusul"))

        val ticketFinal = ticket.copy(id = "AJT-X", number = "SV-00042", tempNumber = "S-Z2-0008")
        fun service(t: Ticket) = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Service(t, true, "Rani")).preview().replace(Regex("\\s+"), " ")
        assertTrue(service(ticketFinal.copy(tempPrinted = 1)).contains("Pengganti nomor sementara S-Z2-0008"))
        assertFalse(service(ticketFinal).contains("S-Z2-0008"))
    }

    @Test fun combinedReceiptHasBothSectionsAndOneTotal() {
        val small = line.copy(productName = "Lampu", quantity = 200, unit = "PCS", price = 38_000, total = 76_000)
        val shop = sale.copy(subtotal = 76_000, discount = 0, discountReason = null, total = 76_000, cashReceived = 80_000)
        for (width in PaperWidth.entries) {
            val receipt = ReceiptRenderer.render(header, width, ReceiptContent.Combined(
                ReceiptContent.SaleNote(shop, listOf(small), "N-1"), ReceiptContent.Service(ticket, true, "Rani")))
            val text = receipt.preview()
            val titles = receipt.lines.withIndex().filter { (i, l) -> i + 1 < receipt.lines.size && receipt.lines[i + 1].style == LineStyle.THICK_RULE }
            assertEquals(listOf("BELANJA", "SERVIS"), titles.map { it.value.text })
            for (value in listOf("2 x 38.000", "Subtotal belanja", "Subtotal servis", "Rp86.000", "100.000", "14.000", "Pelanggan",
                "Garansi servis 7 hari")) assertTrue("$value ${width.label}", text.contains(value))
            assertFalse("satuan pcs tidak ditulis", text.contains("pcs x"))
            assertEquals(1, receipt.lines.count { it.text.contains("TOTAL BAYAR") })
            assertTrue(receipt.fits())
        }
    }

    @Test fun testPrintShowsRulerAndClearlyMarkedSampleNote() {
        for (width in PaperWidth.entries) {
            val test = ReceiptRenderer.render(header, width, ReceiptContent.Test())
            val text = test.preview()
            assertTrue(test.lines.any { it.text == "0123456789".repeat(5).take(width.columns) })
            for (value in listOf("CETAK TES", "Bukan transaksi", "Contoh keduanya, sedang", "Angka di atas harus 1 baris", "CONTOH-001", "2,5 m x 9.500", "23.750",
                "-4.750", "Subtotal belanja", "Subtotal servis", "TOTAL BAYAR", "Rp215.000", "Kembali", "35.000"))
                assertTrue("$value ${width.label}", text.contains(value))
            assertTrue(test.fits())
            assertFalse(text.contains("Rp-"))
        }
    }

    @Test fun testPrintOffersSaleServiceOrBothInThreeLengths() {
        for (width in PaperWidth.entries) for (kind in TestKind.entries) for (length in TestLength.entries) {
            val test = ReceiptRenderer.render(header, width, ReceiptContent.Test(kind, length), logo = true)
            val text = test.preview()
            val name = "${kind.label} ${length.label} ${width.label}"
            assertTrue(name, test.fits())
            assertTrue(name, text.contains("CETAK TES") && text.contains("Bukan transaksi") && text.contains("TOTAL BAYAR"))
            assertEquals(name, kind != TestKind.SERVICE, text.contains("BELANJA"))
            assertEquals(name, kind != TestKind.SALE, text.contains("SERVIS"))
            if (kind != TestKind.SERVICE) {
                assertEquals(name, length.items, Regex("Contoh (kabel|lampu|barang dengan|stop|isolasi|remote|baterai)").findAll(text).count())
                assertEquals(name, length != TestLength.SHORT, text.contains("Diskon"))
            }
        }
        val short = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test(TestKind.SALE, TestLength.SHORT), logo = true)
        val long = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test(TestKind.BOTH, TestLength.LONG), logo = true)
        assertTrue(long.lines.size > short.lines.size + 20)
        assertTrue(ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.Test(TestKind.SALE, TestLength.SHORT)).preview().contains("Rp23.750"))
    }

    @Test fun longReceiptsAreSentInPacedChunksWithTimeToFinish() {
        val longest = ReceiptRenderer.render(header, PaperWidth.MM80, ReceiptContent.Test(TestKind.BOTH, TestLength.LONG), logo = true)
        val bytes = EscPos.encode(longest, true).size
        assertEquals(3_820L, SendPacing.millis(7_176)) // 29 potong x 80 ms + 1,5 detik
        assertTrue("$bytes byte", SendPacing.millis(bytes) < 15_000)
    }

    @Test fun compactStyleFollowsTheFinalMockAndOnlyPrintsWhatExists() {
        val compact = header.copy(style = ReceiptStyle.COMPACT, website = "www.uji.id")
        val sale = sale.copy(operatorName = "Rina")
        val both = ReceiptContent.Combined(ReceiptContent.SaleNote(sale, listOf(line), "N-1"), ReceiptContent.Service(ticket, true, "Rina"))
        for (width in PaperWidth.entries) {
            val r = ReceiptRenderer.render(compact, width, both, logo = true)
            val text = r.preview()
            assertTrue(width.label, r.fits())
            assertTrue(r.logo && r.image && r.dots == width.columns * ReceiptLine.CELL)
            // Tanpa judul bagian dan subtotal; garis putus-putus selebar isi.
            for (absent in listOf("BELANJA", "Subtotal", "TOTAL BAYAR", DEFAULT_RECEIPT_NAME)) assertFalse("$absent ${width.label}", text.contains(absent))
            assertTrue(r.lines.any { it.style == LineStyle.DASHED })
            for (value in listOf("No. N-1", "Kasir: Rina", "Pelanggan: Dewi", "Servis: Radio", "No. SV-9 | Tidak menyala", "TOTAL",
                "Kembali", "Terima kasih | Garansi servis 7 hari", "www.uji.id", "WA 012345"))
                assertTrue("$value ${width.label}\n$text", text.contains(value))
            // Kepala dan jumlah x harga memakai huruf kecil, menjorok dari tepi.
            assertTrue(r.lines.first { it.text.contains("2,5 m x") }.let { it.small && it.indent == 1 })
            assertTrue(r.lines.first { it.text.startsWith("No. SV-9") }.let { it.small && it.indent == 2 })
            val total = r.lines.first { it.text.startsWith("TOTAL") }
            assertTrue(total.tall && total.bold && total.text.endsWith(moneyLabel(sale.total + 10_000)))
        }
        // Setelan kosong: tanpa logo nama toko jadi kepala; alamat/WA/website/penutup tidak dicetak.
        val bare = ReceiptRenderer.render(ReceiptHeader(style = ReceiptStyle.COMPACT), PaperWidth.MM58,
            ReceiptContent.SaleNote(sale, listOf(line), "N-1"))
        val text = bare.preview()
        assertTrue(text.contains(DEFAULT_RECEIPT_NAME))
        for (absent in listOf("WA", "Garansi", "|", "Pelanggan")) assertFalse(absent, text.contains(absent))
        // Servis saja: nomor servis hanya di detail, tidak ada baris "No." terpisah di kepala.
        val service = ReceiptRenderer.render(compact, PaperWidth.MM58, ReceiptContent.Service(ticket, true, "Rina"))
        assertEquals(1, Regex("No\\. SV-9").findAll(service.preview()).count())
        assertFalse(service.preview().lines().any { it.trim().startsWith("No. ") && !it.contains("SV-9") })
    }

    @Test fun compactStyleShowsTemporaryNumbersDepositsAndReturns() {
        val compact = header.copy(style = ReceiptStyle.COMPACT)
        fun text(content: ReceiptContent, width: PaperWidth) = ReceiptRenderer.render(compact, width, content, logo = true)
            .also { assertTrue(width.label, it.fits()) }.preview().replace(Regex(" +"), " ").replace(Regex("\n "), "\n")
        for (width in PaperWidth.entries) {
            val offline = text(ReceiptContent.SaleNote(sale.copy(tempNumber = "S-Z2-0007"), listOf(line), "S-Z2-0007"), width)
            assertTrue(offline, "NOTA SEMENTARA" in offline && "No. S-Z2-0007" in offline && "Nomor nota resmi menyusul." in offline)
            val official = text(ReceiptContent.SaleNote(sale.copy(number = "PJ-2612-0042", tempNumber = "S-Z2-0007"), listOf(line),
                "PJ-2612-0042", replaces = "S-Z2-0007"), width)
            assertTrue(official, "No. PJ-2612-0042" in official && "Pengganti nota sementara S-Z2-0007" in official && "NOTA SEMENTARA" !in official)

            val numbered = ticket.copy(number = "SV-00017", price = 200_000, cash = 200_000)
            val intake = text(ReceiptContent.Service(numbered.copy(pickedAt = null, price = null, cash = null), false, "Rina", deposit = 50_000), width)
            assertTrue(intake, "No. SV-00017" in intake && "DP diterima 50.000" in intake)
            val pickup = text(ReceiptContent.Service(numbered, true, "Rina", deposit = 50_000), width)
            assertTrue(pickup, "DP sudah dibayar -50.000" in pickup && "TOTAL Rp150.000" in pickup && "Kembali 50.000" in pickup)
            val back = text(ReceiptContent.Service(numbered.copy(price = 20_000, cash = 0), true, "Rina", deposit = 50_000), width)
            assertTrue(back, "DP dikembalikan 30.000" in back && "TOTAL Rp0" in back)
            val waiting = text(ReceiptContent.Service(numbered.copy(number = null, tempNumber = "S-Z2-0009"), true, "Rina"), width)
            assertTrue(waiting, "No. S-Z2-0009" in waiting && "Nomor servis sementara" in waiting)

            val returns = listOf(SaleReturn("r", "g", "sale", "line", "product", "Kabel", 100, 25_000, true, "Salah ukuran", "staff", "Rina", created))
            val returned = text(ReceiptContent.SaleNote(sale, listOf(line), "N-1", returns = returns), width)
            assertTrue(returned, "RETUR" in returned && "Kabel -25.000" in returned && "Salah ukuran" in returned && "Uang kembali 25.000" in returned)
        }
        assertEquals(ReceiptStyle.COMPACT, ReceiptStyle.ofServer("COMPACT"))
        assertEquals(ReceiptStyle.LINES, ReceiptStyle.ofServer("STANDARD"))
    }

    /** Gambar struk (GS v 0) dari byte printer: baris-baris titik hitam. Perintah teks tidak boleh ada. */
    private fun dots(bytes: ByteArray, width: Int): List<BooleanArray> {
        val rows = mutableListOf<BooleanArray>()
        fun at(i: Int) = bytes[i].toInt() and 0xff
        var i = 0
        while (i < bytes.size) when {
            at(i) == 0x1b && at(i + 1) == 0x40 -> i += 2
            at(i) == 0x1b && at(i + 1) in listOf(0x74, 0x61) -> i += 3
            at(i) == 0x1d && at(i + 1) == 0x76 -> {
                val w = at(i + 4) or (at(i + 5) shl 8)
                val h = at(i + 6) or (at(i + 7) shl 8)
                assertTrue("lebar gambar", w * 8 <= width)
                for (y in 0 until h) rows += BooleanArray(width) { x -> x < w * 8 && at(i + 8 + y * w + x / 8) and (0x80 ushr (x % 8)) != 0 }
                i += 8 + w * h
            }
            else -> fail("perintah ${at(i)} di byte $i bukan gambar")
        }
        return rows
    }

    /** Printer RPP02N mengabaikan huruf kecil (ESC M) dan melebarkan jarak baris (ESC 3), jadi struk ringkas harus berupa gambar. */
    @Test fun compactReceiptIsAnImageThatFillsThePaperWidth() {
        val compact = ReceiptHeader(address = "Jl. H. Matnur No 560, Lubuklinggau Barat 1", phone = "085367337008", website = "www.ajt.my.id",
            footer = "Terima Kasih", warranty = "7 Hari", style = ReceiptStyle.COMPACT)
        val items = listOf(SaleLine("a", "s", "a", "Kabel NYM 2x1,5", 1000, "PCS", 9_500, 0, 95_000), SaleLine("b", "s", "b", "MCB 6A", 100, "PCS", 48_000, 0, 48_000))
        val note = ReceiptContent.SaleNote(Sale("s", "o", "Ridho", created, 143_000, 0, null, 143_000, 150_000), items, "PJ-2612-0043")
        for (width in PaperWidth.entries) {
            val r = ReceiptRenderer.render(compact, width, note, logo = true)
            // Nomor dan tanggal sebaris, alamat toko sebaris.
            assertTrue(width.label, r.lines.any { it.text.startsWith("No. PJ-2612-0043") && it.text.endsWith("08/12/2026 01:21") && !it.small })
            assertTrue(width.label, r.lines.any { it.text == "Jl. H. Matnur No 560, Lubuklinggau Barat 1" })
            val image = dots(EscPos.encode(r, false), r.dots)
            // Logo di kepala struk sebesar logo gaya lain, supaya tulisannya terbaca.
            val logo = image.take(ReceiptLogo.height(r.dots)).flatMap { row -> row.indices.filter { row[it] } }
            assertTrue(width.label, logo.max() - logo.min() + 1 >= r.dots * 3 / 4)
            // Garis putus-putus dan nominal menyentuh tepi isi kiri dan kanan.
            val rule = image.filter { row -> row.count { it } > r.dots / 2 && row[ReceiptImage.INSET] && row[r.dots - ReceiptImage.INSET - 1] }
            assertEquals(width.label, 2 * r.lines.count { it.style == LineStyle.DASHED }, rule.size)
            assertTrue(width.label, image.all { row -> row.indices.none { x -> row[x] && (x < ReceiptImage.INSET || x >= r.dots - ReceiptImage.INSET) } })
            // Hemat kertas: 2 barang di bawah 7 cm termasuk ruang sobek (8 titik per mm).
            assertTrue("${width.label} ${image.size} titik", image.size < 70 * 8)
            assertTrue(width.label, image.takeLast(ReceiptImage.TEAR).all { row -> row.none { it } })
        }
        val longest = EscPos.encode(ReceiptRenderer.render(compact, PaperWidth.MM80, ReceiptContent.Test(TestKind.BOTH, TestLength.LONG), logo = true), true)
        assertTrue("${longest.size} byte", SendPacing.millis(longest.size, SendPacing.IMAGE_PAUSE) < 15_000)
    }

    @Test fun otherPaymentMethodsShowNoChange() {
        val cash = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58, ReceiptContent.SaleNote(sale, listOf(line), "1")).preview()
        assertTrue(cash.contains("Kembali"))
        val qris = ReceiptRenderer.render(ReceiptHeader(), PaperWidth.MM58,
            ReceiptContent.SaleNote(sale.copy(paymentMethod = "QRIS", cashReceived = sale.total), listOf(line), "1")).preview()
        assertTrue(qris.contains("QRIS"))
        assertFalse(qris.contains("Tunai") || qris.contains("Kembali"))
    }

    @Test fun totalIsLargeAndUsesDoubleWidthWhenItFits() {
        val small = sale.copy(subtotal = 15_000, discount = 0, total = 15_000, cashReceived = 20_000)
        val wide = ReceiptRenderer.render(header, PaperWidth.MM80, ReceiptContent.SaleNote(small, listOf(line), "1"))
        val total = wide.lines.single { it.text.contains("TOTAL BAYAR") }
        assertTrue(total.wide && total.tall && total.bold)
        assertTrue(total.span <= wide.columns - wide.margin)
        // Kalau lebar ganda membuat label dan nominal berdempet, cukup tinggi ganda.
        val crowded = ReceiptRenderer.render(header, PaperWidth.MM80,
            ReceiptContent.SaleNote(small.copy(subtotal = 415_000, total = 415_000, cashReceived = 500_000), listOf(line), "1"))
        assertFalse(crowded.lines.single { it.text.contains("TOTAL BAYAR") }.wide)
        // 58 mm: tidak muat lebar ganda, tetap tinggi ganda dan tebal.
        val narrow = ReceiptRenderer.render(header, PaperWidth.MM58, ReceiptContent.SaleNote(small, listOf(line), "1"))
        val narrowTotal = narrow.lines.single { it.text.contains("TOTAL BAYAR") }
        assertTrue(!narrowTotal.wide && narrowTotal.tall && narrowTotal.bold)
        assertTrue(narrowTotal.text.endsWith("Rp15.000"))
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

    @Test fun marginIsPrintedInNormalSizeBeforeDoubleWidthText() {
        val receipt = RenderedReceipt(48, listOf(ReceiptLine("AB", indent = 3, wide = true, tall = true)), margin = 3)
        val bytes = EscPos.encode(receipt, cut = false).toList()
        val expected = listOf<Byte>(0x1d, 0x21, 0, 0x20, 0x20, 0x20, 0x1d, 0x21, 0x11, 0x41, 0x42, 0x0a)
        assertTrue(bytes.windowed(expected.size).any { it == expected })
    }

    @Test fun rulesAreThinImagesAcrossTheContentWidthOnly() {
        for (width in PaperWidth.entries) {
            val receipt = RenderedReceipt(width.columns, listOf(
                ReceiptLine("", indent = width.margin, style = LineStyle.DOUBLE_RULE),
                ReceiptLine("BELANJA", centered = true, bold = true),
                ReceiptLine("", indent = width.margin, style = LineStyle.THICK_RULE)), margin = width.margin)
            val bytes = EscPos.encode(receipt, cut = false)
            val rowBytes = width.columns * 12 / 8
            val left = width.margin * 12
            val right = (width.columns - width.margin) * 12
            var i = 0
            val rows = mutableListOf<ByteArray>()
            while (i < bytes.size - 3) {
                if (bytes[i] == 0x1d.toByte() && bytes[i + 1] == 0x76.toByte() && bytes[i + 2] == 0x30.toByte()) {
                    val count = (bytes[i + 6].toInt() and 0xff) or ((bytes[i + 7].toInt() and 0xff) shl 8)
                    for (r in 0 until count) rows += bytes.copyOfRange(i + 8 + r * rowBytes, i + 8 + (r + 1) * rowBytes)
                    i += 8 + count * rowBytes
                } else i++
            }
            // Garis dobel 2+3+2 baris, garis tebal 5 baris: total hanya 9 baris hitam, tidak ada blok hitam.
            assertEquals(7 + 5, rows.size)
            val inked = rows.filter { r -> r.any { it != 0.toByte() } }
            assertEquals(9, inked.size)
            for (row in inked) for (x in 0 until width.columns * 12) {
                val ink = (row[x / 8].toInt() and (0x80 ushr (x % 8))) != 0
                assertEquals("titik $x ${width.label}", x in left until right, ink)
            }
            assertFalse("tanpa cetak putih di atas hitam", bytes.toString(Charsets.ISO_8859_1).contains("\u001dB"))
        }
    }

    @Test fun logoIsTheFullBrandLogoSizedForEachPaperWidth() {
        val receipt = RenderedReceipt(32, listOf(ReceiptLine("AJT")), logo = true)
        val bytes = EscPos.encode(receipt, cut = false)
        val plain = EscPos.encode(receipt.copy(logo = false), cut = false)
        val height = ReceiptLogo.height(384)
        val bands = (height + 23) / 24
        // ESC a 0 + tiap pita: GS v 0 (8 byte) + 48 byte per baris, lalu ESC J 12.
        assertEquals(plain.size + 3 + bands * 8 + height * 48 + 3, bytes.size)
        assertArrayEquals(byteArrayOf(0x1b, 0x40, 0x1b, 0x74, 0, 0x1b, 0x4a, 20, 0x1b, 0x61, 0, 0x1d, 0x76, 0x30, 0, 48, 0, 24, 0), bytes.copyOf(19))
        for ((dots, logoWidth) in listOf(384 to 296, 576 to 448)) {
            val raster = ReceiptLogo.raster(dots)
            val rowBytes = dots / 8
            val rows = ReceiptLogo.height(dots)
            assertEquals(rowBytes * rows, raster.size)
            val inked = (0 until dots).filter { x -> (0 until rows).any { y -> (raster[y * rowBytes + x / 8].toInt() and (0x80 ushr (x % 8))) != 0 } }
            // Logo selebar yang dirancang (pembulatan tepi boleh 2 titik) dan tepat di tengah.
            assertTrue("$dots: ${inked.last() - inked.first() + 1}", inked.last() - inked.first() + 1 in logoWidth - 2..logoWidth)
            assertTrue("$dots: kiri ${inked.first()} kanan ${dots - 1 - inked.last()}", kotlin.math.abs(inked.first() - (dots - 1 - inked.last())) <= 2)
            // Proporsi logo tidak berubah: tinggi : lebar = 141 : 682,7.
            assertEquals(logoWidth * 141.0 / 682.7, rows - 8.0, 1.0)
        }
        assertTrue(ReceiptLogo.height(384) < ReceiptLogo.height(576))
    }
}
