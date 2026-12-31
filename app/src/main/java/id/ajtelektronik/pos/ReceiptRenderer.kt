package id.ajtelektronik.pos

import java.text.Normalizer
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val DEFAULT_RECEIPT_NAME = "AJT Elektronik Lubuklinggau"

/**
 * [margin] = kolom kosong di kiri dan kanan isi struk (1 kolom = 12 titik = 1,5 mm). Garis dan pita hitam
 * selebar isi, sejajar margin ini. Proporsinya mengikuti mock struk v8 (tepi isi kira-kira 6% lebar cetak).
 */
internal enum class PaperWidth(val label: String, val columns: Int, val margin: Int) {
    MM58("58 mm", 32, 2), MM80("80 mm", 48, 3)
}

/** Kepala dan penutup struk, semuanya dari Setelan > Printer struk. Yang kosong tidak dicetak. */
internal data class ReceiptHeader(
    val name: String = DEFAULT_RECEIPT_NAME,
    val address: String = "",
    val phone: String = "",
    val footer: String = "",
    val hours: String = "",
    val warranty: String = "",
    val style: ReceiptStyle = ReceiptStyle.LINES,
    /** Alamat situs toko; dicetak di gaya ringkas setelah nomor WA. */
    val website: String = "",
)

/** Gaya struk di Setelan > Printer struk. [code] disimpan di database. */
internal enum class ReceiptStyle(val label: String, val code: String) {
    LINES("Garis", "GARIS"), COMPACT("Ringkas", "RINGKAS");

    companion object {
        fun of(code: String?) = entries.firstOrNull { it.code == code } ?: LINES

        /** Pilihan di web admin (Pengaturan > Toko): STANDARD atau COMPACT. */
        fun ofServer(value: String?) = if (value == "COMPACT") COMPACT else LINES
    }
}

internal sealed interface ReceiptContent {
    /** [replaces]: nomor nota sementara yang digantikan nota bernomor resmi ini (dicetak saat cetak ulang). */
    data class SaleNote(val sale: Sale, val lines: List<SaleLine>, val number: String, val replaces: String? = null,
                        val returns: List<SaleReturn> = emptyList()) : ReceiptContent {
        /** Nota dibuat saat server belum terjangkau: nomor resmi menyusul saat sinkron. */
        val temporary get() = sale.number == null && sale.tempNumber != null && number == sale.tempNumber
    }
    /** [deposit]: DP yang sudah dibayar (dipotong dari tagihan saat pengambilan). */
    data class Service(val ticket: Ticket, val pickup: Boolean, val staff: String, val deposit: Long = 0) : ReceiptContent
    /** Belanja dan pengambilan servis dibayar dalam satu struk. */
    data class Combined(val note: SaleNote, val service: Service) : ReceiptContent
    /** Cetak tes dari Setelan > Printer struk: contoh [kind] sepanjang [length]. Ditandai jelas sebagai contoh. */
    data class Test(val kind: TestKind = TestKind.BOTH, val length: TestLength = TestLength.MEDIUM) : ReceiptContent
}

internal enum class TestKind(val label: String) { SALE("Belanja"), SERVICE("Servis"), BOTH("Keduanya") }

/** Banyaknya isi contoh: pendek 1 barang, sedang 3 barang + diskon, panjang 8 barang + diskon + keluhan panjang. */
internal enum class TestLength(val label: String, val items: Int) { SHORT("Pendek", 1), MEDIUM("Sedang", 3), LONG("Panjang", 8) }

/**
 * TEXT = baris teks; DOUBLE_RULE = garis dobel selebar isi; THICK_RULE = garis tebal selebar isi (di bawah judul bagian).
 * Garis dicetak sebagai gambar tipis, bukan blok hitam, supaya cetak tetap cepat (mock struk v13).
 */
internal enum class LineStyle { TEXT, DOUBLE_RULE, THICK_RULE, DASHED }

/**
 * Satu baris struk. [indent] = kolom kosong di kiri (margin), selalu ukuran huruf biasa. [wide] = lebar ganda
 * (satu huruf memakai dua kolom). [before] dan [after] = umpan kertas tambahan dalam titik (8 titik = 1 mm).
 */
internal data class ReceiptLine(
    val text: String,
    val centered: Boolean = false,
    val bold: Boolean = false,
    val tall: Boolean = false,
    val before: Int = 0,
    val after: Int = 0,
    val indent: Int = 0,
    val wide: Boolean = false,
    val style: LineStyle = LineStyle.TEXT,
    /** Huruf kecil untuk keterangan di struk ringkas. */
    val small: Boolean = false,
    /** Banyaknya huruf terakhir yang menempel di tepi kanan (struk ringkas). */
    val right: Int = 0,
) {
    /** Kolom kertas (Font A, 12 titik) yang dipakai baris ini. */
    val span get() = indent + text.length * (if (wide) 2 else 1)

    companion object { const val CELL = 12 }
}

/** [logo] = cetak logo AJT (gambar 1-bit, [ReceiptLogo]) di atas baris pertama. */
/** [image] = seluruh isi dikirim sebagai gambar dengan logo kecil (gaya ringkas, [ReceiptImage]); [dots] = lebar cetak printer. */
internal data class RenderedReceipt(val columns: Int, val lines: List<ReceiptLine>, val logo: Boolean = false, val margin: Int = 0,
                                    val image: Boolean = false, val dots: Int = columns * ReceiptLine.CELL) {
    val contentWidth get() = columns - 2 * margin

    /** Baris tidak melewati lebar cetak. */
    fun fits(line: ReceiptLine) = if (image) ReceiptImage.used(line) <= ReceiptImage.width(dots) else line.span <= columns

    /** Tampilan teks polos untuk layar (pratinjau di aplikasi dan test). */
    fun preview(): String = lines.joinToString("\n") { line ->
        val pad = " ".repeat(line.indent)
        when {
            line.style == LineStyle.DOUBLE_RULE -> pad + "=".repeat(contentWidth)
            line.style == LineStyle.THICK_RULE -> pad + "#".repeat(contentWidth)
            line.style == LineStyle.DASHED -> pad + "-".repeat(contentWidth)
            line.wide -> {
                val parts = line.text.trim().split(Regex(" {2,}"))
                pad + if (parts.size == 2) parts[0] + parts[1].padStart(contentWidth - parts[0].length) else line.text
            }
            line.centered -> " ".repeat(((columns - line.text.length) / 2).coerceAtLeast(0)) + line.text
            else -> pad + line.text
        }
    }
}

internal object ReceiptRenderer {
    private const val SECTION_GAP = 12 // 1,5 mm di sekitar garis dobel dan sesudah garis tebal
    private const val TITLE_GAP = 4
    private const val THICK_AFTER = 20 // 2,5 mm antara garis tebal judul dan isi bagian
    private const val RULE_GAP = 8 // 1 mm di sekitar garis putus-putus
    private const val ITEM_GAP = 6
    private val date = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm", Locale.ROOT).withZone(storeZone)
    private val substitutions = mapOf(
        '×' to "x", '–' to "-", '—' to "-", '’' to "'", '‘' to "'", '“' to "\"", '”' to "\"",
        'ß' to "ss", 'Æ' to "AE", 'æ' to "ae", 'Ø' to "O", 'ø' to "o", 'Ł' to "L", 'ł' to "l",
    )
    private val marks = Regex("\\p{M}+")
    private val words = Regex("\\s+")
    private val unsafe = Regex("[^ -~]")

    fun render(header: ReceiptHeader, width: PaperWidth, content: ReceiptContent, copy: Boolean = false, logo: Boolean = false): RenderedReceipt {
        if (header.style == ReceiptStyle.COMPACT) return CompactReceipt.render(header, width, content, copy, logo)
        val out = Layout(width.columns, width.margin)
        with(out) {
            // Dengan logo, nama toko tidak dicetak lagi (sudah diwakili logo). Tanpa logo, nama toko jadi kepala struk.
            if (!logo) text(header.name.ifBlank { DEFAULT_RECEIPT_NAME }, centered = true, bold = true, tall = true)
            text(header.address, centered = true)
            contact(header.phone, header.hours)
            doubleRule()
            if (copy) text("SALINAN", centered = true, bold = true)
            val service = when (content) {
                is ReceiptContent.SaleNote -> { saleReceipt(content); false }
                is ReceiptContent.Service -> { serviceReceipt(content); content.pickup }
                is ReceiptContent.Combined -> { combined(content); true }
                is ReceiptContent.Test -> { test(width, content); content.kind != TestKind.SALE }
            }
            closing(header, service)
        }
        return RenderedReceipt(width.columns, out.lines, logo, width.margin)
    }

    internal fun time(epochMillis: Long) = date.format(Instant.ofEpochMilli(epochMillis))

    /** Nominal tanpa "Rp" untuk kolom kanan; "Rp" hanya di TOTAL BAYAR. */
    internal fun number(value: Long) = if (value < 0) "-" + moneyLabel(-value).removePrefix("Rp") else moneyLabel(value).removePrefix("Rp")

    private data class Payment(val method: String, val received: Long, val due: Long)

    private fun Layout.saleReceipt(note: ReceiptContent.SaleNote) {
        val sale = note.sale
        if (sale.voidedAt != null) text("BATAL", centered = true, bold = true, tall = true)
        temporaryMark(note)
        info(listOf("No. Nota" to note.number, "Tanggal" to time(sale.createdAt), "Kasir" to sale.operatorName))
        replaced(note)
        shopping(note)
        totals(sale.total, listOf(Payment(sale.paymentMethod, sale.cashReceived, sale.total)))
        returned(note.returns)
        voided(sale)
    }

    private fun Layout.returned(returns: List<SaleReturn>) {
        if (returns.isEmpty()) return
        section("RETUR")
        for (r in returns) {
            text(r.productName)
            pair("${quantityLabel(r.quantity)} dikembalikan", number(-r.amount), indent = 2)
            text("${time(r.createdAt)} · ${r.reason}".replace(" · ", " - "))
        }
        dashed()
        pair("Uang kembali", number(returns.sumOf { it.amount }), bold = true)
    }

    private fun Layout.temporaryMark(note: ReceiptContent.SaleNote) {
        if (note.temporary) text("NOTA SEMENTARA", centered = true, bold = true)
    }

    private fun Layout.replaced(note: ReceiptContent.SaleNote) {
        if (note.temporary) text("Nomor nota resmi menyusul.", centered = true)
        note.replaces?.let {
            text("Pengganti nota sementara", centered = true)
            text(it, centered = true)
        }
    }

    private fun Layout.serviceReceipt(content: ReceiptContent.Service) {
        val ticket = content.ticket
        if (ticket.cancelled) text("BATAL", centered = true, bold = true, tall = true)
        val at = if (content.pickup) requireNotNull(ticket.pickedAt) else ticket.createdAt
        info(listOf("Tanggal" to time(at), (if (content.pickup) "Kasir" else "Petugas") to content.staff, "Pelanggan" to ticket.customer))
        serviceSection(content)
        if (content.pickup) {
            val due = maxOf(requireNotNull(ticket.price) - content.deposit, 0)
            totals(due, listOf(Payment(ticket.paymentMethod ?: CASH_METHOD, requireNotNull(ticket.cash), due)))
        }
    }

    private fun Layout.combined(content: ReceiptContent.Combined) {
        val sale = content.note.sale
        val ticket = content.service.ticket
        if (sale.voidedAt != null) text("BATAL", centered = true, bold = true, tall = true)
        temporaryMark(content.note)
        info(listOf("No. Nota" to content.note.number, "Tanggal" to time(sale.createdAt), "Kasir" to sale.operatorName,
            "Pelanggan" to ticket.customer))
        replaced(content.note)
        shopping(content.note)
        serviceSection(content.service)
        val price = maxOf((ticket.price ?: 0) - content.service.deposit, 0)
        totals(sale.total + price, listOf(Payment(sale.paymentMethod, sale.cashReceived, sale.total),
            Payment(ticket.paymentMethod ?: CASH_METHOD, ticket.cash ?: price, price)))
        voided(sale)
    }

    private fun Layout.shopping(note: ReceiptContent.SaleNote) {
        val sale = note.sale
        section("BELANJA")
        note.lines.forEachIndexed { i, line ->
            text(line.productName)
            // Satuan biasa (pcs) tidak ditulis, seperti mock; satuan lain (m, roll, ...) tetap ditulis.
            val unit = if (line.unit.equals("PCS", ignoreCase = true)) "" else " " + UnitOfSale.of(line.unit).label
            pair("${quantityLabel(line.quantity)}$unit x ${number(line.price)}", number(line.total), indent = 2)
            if (i < note.lines.lastIndex) gap()
        }
        dashed()
        if (sale.discount > 0) {
            pair("Harga barang", number(sale.subtotal))
            pair("Diskon", number(-sale.discount))
            sale.discountReason?.let { pair("Alasan", it, indent = 2) }
        }
        pair("Subtotal belanja", number(sale.total), bold = true)
    }

    private fun Layout.serviceSection(content: ReceiptContent.Service) {
        val ticket = content.ticket
        section(if (content.pickup) "SERVIS" else "TERIMA SERVIS")
        text(ticket.device, bold = true)
        details(listOf("No. servis" to ticket.displayNumber, "Keluhan" to ticket.complaint))
        if (!ticket.numberFinal) text("Nomor servis sementara; nomor resmi menyusul.")
        else if (ticket.number != null && ticket.tempPrinted == 1L) ticket.tempNumber?.let { text("Pengganti nomor sementara $it") }
        if (!content.pickup) {
            ticket.estimate?.let { pair("Estimasi biaya", number(it)) }
            if (content.deposit > 0) pair("DP diterima", number(content.deposit), bold = true)
            return
        }
        val price = requireNotNull(ticket.price)
        gap()
        pair("Biaya servis", number(price))
        if (content.deposit > 0) {
            pair("DP sudah dibayar", number(-content.deposit))
            if (content.deposit > price) pair("DP dikembalikan", number(content.deposit - price))
        }
        dashed()
        pair("Subtotal servis", number(maxOf(price - content.deposit, 0)), bold = true)
    }

    private fun Layout.totals(total: Long, payments: List<Payment>) {
        doubleRule()
        big("TOTAL BAYAR", moneyLabel(total))
        val cash = payments.filter { it.method == CASH_METHOD }
        for (other in payments - cash.toSet()) pair(other.method, number(other.due))
        if (cash.isNotEmpty()) {
            val received = cash.sumOf { it.received }
            pair(CASH_METHOD, number(received))
            pair("Kembali", number(received - cash.sumOf { it.due }))
        }
    }

    private fun Layout.voided(sale: Sale) {
        val at = sale.voidedAt ?: return
        dashed()
        pair("Dibatalkan", time(at))
        sale.voidedBy?.let { pair("Oleh", it) }
        sale.voidReason?.let { text("Alasan: $it") }
    }

    private fun Layout.closing(header: ReceiptHeader, service: Boolean) {
        val warranty = header.warranty.trim().takeIf { service && it.isNotEmpty() }
        if (header.footer.isBlank() && warranty == null) return
        doubleRule()
        text(header.footer, centered = true)
        warranty?.let { text("Garansi servis $it", centered = true) }
    }

    /** Cetak tes: penggaris kolom, lalu contoh struk dengan susunan yang sama seperti transaksi asli. */
    private fun Layout.test(width: PaperWidth, test: ReceiptContent.Test) {
        testHeading(width, test)
        when (val sample = sample(test)) {
            is ReceiptContent.SaleNote -> saleReceipt(sample)
            is ReceiptContent.Service -> serviceReceipt(sample)
            is ReceiptContent.Combined -> combined(sample)
            is ReceiptContent.Test -> Unit
        }
    }

    private fun Layout.testHeading(width: PaperWidth, test: ReceiptContent.Test) {
        text("CETAK TES", centered = true, bold = true)
        text("${width.label} / ${width.columns} kolom", centered = true)
        full("0123456789".repeat(5).take(width.columns)) // Penggaris selebar area cetak penuh, tanpa margin.
        text("Angka di atas harus 1 baris", centered = true)
        text("Contoh ${test.kind.label.lowercase()}, ${test.length.label.lowercase()}", centered = true)
        text("Bukan transaksi", centered = true)
    }

    /** Data contoh untuk cetak tes; ditandai jelas sebagai contoh dan tidak pernah disimpan. */
    internal fun sample(test: ReceiptContent.Test): ReceiptContent {
        val at = 1_767_229_200_000L // 01/01/2026 08:00 WIB
        val lines = sampleItems.take(test.length.items).mapIndexed { i, (name, quantity, unit, price) ->
            SaleLine("c$i", "contoh", "c$i", name, quantity, unit, price, 0, quantity * price / 100)
        }
        val gross = lines.sumOf { it.total }
        val discount = if (test.length == TestLength.SHORT) 0L else gross % 10_000 + if (test.length == TestLength.LONG) 10_000 else 0
        val total = gross - discount
        val sale = Sale("contoh", "contoh", "Contoh", at, gross, discount, if (discount > 0) "Contoh diskon" else null, total,
            roundUp(total))
        val complaint = when (test.length) {
            TestLength.SHORT -> "Mati total"
            TestLength.MEDIUM -> "Contoh keluhan yang cukup panjang"
            TestLength.LONG -> "Contoh keluhan panjang: suara kadang hilang, tombol volume macet, dan lampu indikator berkedip saat dinyalakan"
        }
        val price = if (test.length == TestLength.LONG) 185_000L else 75_000L
        val ticket = Ticket("CONTOH-S1", "Contoh", "", "", "Contoh barang servis", complaint, at,
            price = price, cash = roundUp(price), pickedAt = at, paymentMethod = CASH_METHOD)
        val note = ReceiptContent.SaleNote(sale, lines, "CONTOH-001")
        val service = ReceiptContent.Service(ticket, true, "Contoh")
        return when (test.kind) {
            TestKind.SALE -> note
            TestKind.SERVICE -> service
            TestKind.BOTH -> ReceiptContent.Combined(note, service)
        }
    }

    private fun roundUp(value: Long) = (value + 49_999) / 50_000 * 50_000

    /** Nama, jumlah (seperseratus), satuan, harga. Sengaja ada satuan desimal dan nama panjang untuk menguji lipatan baris. */
    private val sampleItems = listOf(
        SampleItem("Contoh kabel", 250, "METER", 9_500),
        SampleItem("Contoh lampu", 200, "PCS", 38_000),
        SampleItem("Contoh barang dengan nama yang panjang sekali", 100, "PCS", 45_000),
        SampleItem("Contoh stop kontak", 100, "PCS", 27_500),
        SampleItem("Contoh isolasi", 300, "PCS", 6_000),
        SampleItem("Contoh remote TV", 100, "PCS", 55_000),
        SampleItem("Contoh baterai AA", 400, "PCS", 4_500),
        SampleItem("Contoh kabel antena", 1_000, "METER", 3_500),
    )

    private data class SampleItem(val name: String, val quantity: Long, val unit: String, val price: Long)

    /** [columns] = kolom kertas; isi memakai [columns] dikurangi [margin] di kiri dan kanan. */
    internal class Layout(val columns: Int, val margin: Int, val contentDots: Int = columns * ReceiptLine.CELL) {
        val width = columns - 2 * margin
        val lines = mutableListOf<ReceiptLine>()

        fun add(text: String, centered: Boolean = false, bold: Boolean = false, tall: Boolean = false, wide: Boolean = false) {
            lines += ReceiptLine(text, centered, bold, tall, indent = if (centered) 0 else margin, wide = wide)
        }

        /** Jarak [gap] titik sebelum baris baru, dikurangi jarak yang sudah ada sesudah baris sebelumnya. */
        private fun space(gap: Int) = (gap - (lines.lastOrNull()?.after ?: 0)).coerceAtLeast(0)

        fun doubleRule() {
            lines += ReceiptLine("", before = space(SECTION_GAP), after = SECTION_GAP, indent = margin, style = LineStyle.DOUBLE_RULE)
        }

        /** Pembuka bagian: garis dobel, judul tebal di tengah, garis tebal. */
        fun section(title: String) {
            doubleRule()
            text(title, centered = true, bold = true)
            lines += ReceiptLine("", before = TITLE_GAP, after = THICK_AFTER, indent = margin, style = LineStyle.THICK_RULE)
        }

        fun dashed() {
            lines += ReceiptLine("-".repeat(width), before = space(RULE_GAP), after = RULE_GAP, indent = margin)
        }

        /** Jarak kecil setelah baris terakhir (antarbarang). Garis sesudahnya tidak menambah jarak lagi. */
        fun gap() {
            val last = lines.lastOrNull() ?: return
            lines[lines.lastIndex] = last.copy(after = maxOf(last.after, ITEM_GAP))
        }

        fun full(text: String) { lines += ReceiptLine(text.take(columns)) }

        /** Huruf aman untuk printer (ASCII), spasi dirapikan. */
        fun clean(value: String): String {
            val replaced = buildString { value.forEach { append(substitutions[it] ?: it.toString()) } }
            return Normalizer.normalize(replaced.replace('\t', ' '), Normalizer.Form.NFKD)
                .replace(marks, "").replace(unsafe, "?").trim().replace(words, " ")
        }

        fun wrap(value: String, room: Int): List<String> {
            val out = mutableListOf<String>()
            var remaining = value
            while (remaining.length > room) {
                val cut = remaining.lastIndexOf(' ', room).takeIf { it > 0 } ?: room
                out += remaining.take(cut)
                remaining = remaining.drop(cut).trimStart()
            }
            if (remaining.isNotEmpty()) out += remaining
            return out
        }

        fun text(value: String, centered: Boolean = false, bold: Boolean = false, tall: Boolean = false) {
            for (paragraph in value.lines()) wrap(clean(paragraph), width).forEach { add(it, centered, bold, tall) }
        }

        /** Kepala: "WA nomor | jam buka" satu baris bila muat, kalau tidak dua baris. Yang kosong dilewati. */
        fun contact(phone: String, hours: String) {
            val number = clean(phone)
            val wa = if (number.isEmpty() || number.startsWith("WA", ignoreCase = true)) number else "WA $number"
            val parts = listOf(wa, clean(hours)).filter { it.isNotEmpty() }
            val joined = parts.joinToString(" | ")
            if (joined.length <= width) text(joined, centered = true) else parts.forEach { text(it, centered = true) }
        }

        /** Baris label kiri, nilai kanan. Nilai kosong: baris tidak dicetak. */
        fun pair(label: String, value: String, bold: Boolean = false, indent: Int = 0) {
            val left = " ".repeat(indent) + clean(label)
            val right = clean(value)
            if (right.isEmpty()) return
            when {
                left.length + 1 + right.length <= width -> add(left + right.padStart(width - left.length), bold = bold)
                right.length <= width -> { add(left.take(width), bold = bold); add(right.padStart(width), bold = bold) }
                else -> { add(left.take(width), bold = bold); wrap(right, width).forEach { add(it, bold = bold) } }
            }
        }

        fun info(rows: List<Pair<String, String>>) { rows.forEach { (label, value) -> pair(label, value) } }

        /** Rincian berlabel, titik dua sejajar, nilai panjang berlanjut di bawah nilainya. */
        fun details(rows: List<Pair<String, String>>) {
            val shown = rows.map { clean(it.first) to clean(it.second) }.filter { it.second.isNotEmpty() }
            if (shown.isEmpty()) return
            val labelWidth = shown.maxOf { it.first.length }
            val prefix = 2 + labelWidth + 3
            for ((label, value) in shown) {
                wrap(value, width - prefix).forEachIndexed { i, chunk ->
                    add(if (i == 0) "  " + label.padEnd(labelWidth) + " : " + chunk else " ".repeat(prefix) + chunk)
                }
            }
        }

        /** Baris besar (TOTAL BAYAR): lebar dan tinggi ganda bila muat dengan jarak minimal 2 kolom, kalau tidak tinggi ganda saja. */
        fun big(label: String, value: String) {
            val half = width / 2
            if (label.length + 2 + value.length <= half) {
                lines += ReceiptLine(label + value.padStart(half - label.length), bold = true, tall = true,
                    before = 4, after = 6, indent = margin, wide = true)
            } else if (label.length + 1 + value.length <= width) {
                lines += ReceiptLine(label + value.padStart(width - label.length), bold = true, tall = true,
                    before = 4, after = 6, indent = margin)
            } else {
                lines += ReceiptLine(label, bold = true, tall = true, before = 4, indent = margin)
                lines += ReceiptLine(value.padStart(width), bold = true, tall = true, after = 6, indent = margin)
            }
        }
    }
}
