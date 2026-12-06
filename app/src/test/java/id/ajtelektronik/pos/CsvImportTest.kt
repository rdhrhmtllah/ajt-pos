package id.ajtelektronik.pos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvImportTest {
    private fun csv(vararg lines: String, bom: Boolean = false) =
        ((if (bom) "\uFEFF" else "") + lines.joinToString("\r\n")).toByteArray(Charsets.UTF_8)

    private val header = "nama;kategori;satuan;harga jual;modal;stok awal;stok minimum;barcode"

    @Test fun readsBomSemicolonAndIndonesianNumbers() {
        val parsed = parseProductCsv(csv(header, "Kabel NYM 2x1,5 mm;Kabel;m;8.000;5.500;1.234,5;20;", bom = true))
        assertEquals(0, parsed.errors.size)
        val row = parsed.rows.single()
        assertEquals("Kabel NYM 2x1,5 mm", row.name)
        assertEquals(UnitOfSale.METER, row.unit)
        assertEquals(8_000L, row.price)
        assertEquals(5_500L, row.cost)
        assertEquals(123_450L, row.stock)
        assertEquals(2_000L, row.minimum)
        assertNull(row.barcode)
    }

    @Test fun readsCommaDelimitedWithQuotesEscapedQuotesAndNewlines() {
        val parsed = parseProductCsv(csv(
            "nama,kategori,satuan,harga jual,modal,stok awal,stok minimum,barcode",
            "\"Kabel, NYM \"\"A\"\"\",Kabel,m,\"8.000\",5500,10,0,",
            "\"Lampu\nLED\",Lampu,pcs,32000,24000,24,5,899",
        ))
        assertEquals(0, parsed.errors.size)
        assertEquals("Kabel, NYM \"A\"", parsed.rows[0].name)
        assertEquals("Lampu LED", parsed.rows[1].name)
        assertEquals("899", parsed.rows[1].barcode)
        assertEquals(2400L, parsed.rows[1].stock)
    }

    @Test fun detectsDelimiterAndKeepsLineNumbersAcrossQuotedNewlines() {
        assertEquals(';', CsvParser.detectDelimiter("a;b;c\n1,2"))
        assertEquals(',', CsvParser.detectDelimiter("a,b,c\n1;2"))
        assertEquals('\t', CsvParser.detectDelimiter("a\tb\tc"))
        val records = CsvParser.parse("a;b\r\n\"x\ny\";z\r\n\r\nlast;1")
        assertEquals(listOf(1, 2, 5), records.map { it.line })
    }

    @Test fun parsesIndonesianNumberFormats() {
        assertEquals(8_000L, parseRupiahCell("8000"))
        assertEquals(8_000L, parseRupiahCell("Rp 8.000"))
        assertEquals(1_234_000L, parseRupiahCell("1.234.000,00"))
        assertNull(parseRupiahCell("8.000,50"))
        assertNull(parseRupiahCell("-5"))
        assertNull(parseRupiahCell("1.00"))
        assertNull(parseRupiahCell("abc"))
        assertNull(parseRupiahCell("1000000001"))
        assertEquals(123_450L, parseQuantityCell("1.234,5", UnitOfSale.METER))
        assertEquals(250L, parseQuantityCell("2.5", UnitOfSale.METER))
        assertEquals(250L, parseQuantityCell("2,5", UnitOfSale.METER))
        assertEquals(123_400L, parseQuantityCell("1.234", UnitOfSale.METER))
        assertEquals(1_200L, parseQuantityCell("12", UnitOfSale.PCS))
        assertEquals(123_400L, parseQuantityCell("1.234", UnitOfSale.PCS))
        assertEquals(500L, parseQuantityCell("5,00", UnitOfSale.PCS))
        assertNull(parseQuantityCell("1,5", UnitOfSale.PCS))
        assertNull(parseQuantityCell("1,234", UnitOfSale.METER))
        assertNull(parseQuantityCell("abc", UnitOfSale.METER))
        assertEquals(0L, parseQuantityCell("", UnitOfSale.PCS))
        assertNull(parseQuantityCell("100.001", UnitOfSale.METER))
    }

    @Test fun reportsRowErrorsWithLineNumbersAndReasons() {
        val parsed = parseProductCsv(csv(
            header,
            ";Kabel;m;100;50;1;1;",
            "A;Kabel;kg;100;50;1;1;",
            "B;Kabel;pcs;seratus;50;1;1;",
            "C;Kabel;pcs;100;50;1,5;1;",
            "D;;pcs;100;50;1;1;",
            "E;Kabel;pcs;100;50;1;1;X1",
            "e;Kabel;pcs;100;50;1;1;",
            "F;Kabel;pcs;100;50;1;1;x1",
            "G;Kabel;pcs;100;50;1;1;;sisa",
        ))
        assertEquals(listOf(1), parsed.rows.map { it.line - 6 })
        val byLine = parsed.errors.associate { it.line to it.reason }
        assertEquals(setOf(2, 3, 4, 5, 6, 8, 9, 10), byLine.keys)
        assertTrue(byLine[2]!!.contains("Nama kosong"))
        assertTrue(byLine[3]!!.contains("Satuan"))
        assertTrue(byLine[4]!!.contains("Harga jual"))
        assertTrue(byLine[5]!!.contains("Stok awal"))
        assertTrue(byLine[6]!!.contains("Kategori"))
        assertTrue(byLine[8]!!.contains("Nama sama dengan baris 7"))
        assertTrue(byLine[9]!!.contains("Barcode sama dengan baris 7"))
        assertTrue(byLine[10]!!.contains("Kolom lebih banyak"))
    }

    @Test fun rejectsBadFilesAsAWhole() {
        assertThrows(IllegalArgumentException::class.java) { parseProductCsv(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { parseProductCsv(csv("a;b", "1;2")) }
        assertThrows(IllegalArgumentException::class.java) { parseProductCsv(byteArrayOf(0x6e, 0x61, 0xFF.toByte(), 0xFE.toByte())) }
        assertThrows(IllegalArgumentException::class.java) { parseProductCsv(ByteArray(IMPORT_MAX_BYTES + 1) { 'a'.code.toByte() }) }
        assertThrows(IllegalArgumentException::class.java) { CsvParser.parse("a;b\n\"x;1") }
        val many = (listOf(header) + (1..IMPORT_MAX_ROWS + 1).map { "B$it;K;pcs;1;1;1;1;" }).joinToString("\n")
        assertThrows(IllegalArgumentException::class.java) { parseProductCsv(many.toByteArray()) }
        val limit = (listOf(header) + (1..IMPORT_MAX_ROWS).map { "B$it;K;pcs;1;1;1;1;" }).joinToString("\n")
        assertEquals(IMPORT_MAX_ROWS, parseProductCsv(limit.toByteArray()).rows.size)
    }

    @Test fun templateParsesWithoutErrors() {
        val parsed = parseProductCsv(TEMPLATE_CSV.toByteArray(Charsets.UTF_8))
        assertEquals(0, parsed.errors.size)
        assertEquals(2, parsed.rows.size)
        assertEquals(10_050L, parsed.rows[0].stock)
    }

    private fun existing(name: String, unit: UnitOfSale, barcode: String?) =
        Product("id-$name", name, "K", unit.name, 100, 50, 0, barcode, null, null)

    @Test fun plansCreateUpdateAndConflictsAgainstExistingProducts() {
        val parsed = parseProductCsv(csv(
            header,
            "Baru;K;pcs;1;1;1;1;",
            "KABEL lama;K;m;2;2;0;3;",
            "Satuan Salah;K;pcs;1;1;1;1;",
            "Tabrak;K;pcs;1;1;1;1;ABC",
        ))
        val plan = planImport(parsed.rows, listOf(
            existing("Kabel Lama", UnitOfSale.METER, null), existing("Satuan salah", UnitOfSale.METER, null),
            existing("Lain", UnitOfSale.PCS, "abc"),
        ))
        assertEquals(listOf("Baru"), plan.create.map { it.name })
        assertEquals(listOf("Kabel Lama"), plan.update.map { it.second.name })
        assertEquals(listOf(4, 5), plan.errors.map { it.line })
        assertTrue(plan.errors[0].reason.contains("Satuan berbeda"))
        assertTrue(plan.errors[1].reason.contains("Barcode sudah dipakai"))
    }

    @Test fun acceptsRegisteredCustomUnitsAndRejectsUnknownOnes() {
        val roll = UnitOfSale.custom("roll", false)
        val kg = UnitOfSale.custom("kg", true)
        val parsed = parseProductCsv(csv(header,
            "Kabel Roll;Kabel;Roll;150.000;120.000;3;1;",
            "Paku;Perkakas;kg;25.000;20.000;2,5;1;",
            "Lem;Perkakas;liter;10.000;8.000;1;1;",
            "Isolasi;Aksesori;roll;5.000;4.000;1,5;1;",
        ), listOf(roll, kg))
        assertEquals(listOf("Kabel Roll", "Paku"), parsed.rows.map { it.name })
        assertEquals(roll, parsed.rows[0].unit)
        assertEquals(250L, parsed.rows[1].stock)
        assertEquals(listOf(4, 5), parsed.errors.map { it.line })
        assertEquals("Satuan belum terdaftar", parsed.errors[0].short)
        assertTrue(parsed.errors[1].reason.contains("bilangan bulat"))
    }
}
