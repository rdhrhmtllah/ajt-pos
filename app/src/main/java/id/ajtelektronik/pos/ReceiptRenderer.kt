package id.ajtelektronik.pos

import java.text.Normalizer
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val DEFAULT_RECEIPT_NAME = "AJT Elektronik Lubuklinggau"

/** [margin] = kolom kosong di kiri dan kanan isi struk, supaya teks tidak menempel ke tepi area cetak. */
internal enum class PaperWidth(val label: String, val columns: Int, val margin: Int) {
    MM58("58 mm", 32, 0), MM80("80 mm", 48, 0)
}

internal data class ReceiptHeader(
    val name: String = DEFAULT_RECEIPT_NAME,
    val address: String = "",
    val phone: String = "",
    val footer: String = "",
)

internal sealed interface ReceiptContent {
    data class SaleNote(val sale: Sale, val lines: List<SaleLine>, val number: String) : ReceiptContent
    data class Service(val ticket: Ticket, val pickup: Boolean, val staff: String) : ReceiptContent
    data object Test : ReceiptContent
}

/** [before] dan [after] = umpan kertas tambahan dalam titik (8 titik = 1 mm) sebelum dan sesudah baris. */
internal data class ReceiptLine(
    val text: String,
    val centered: Boolean = false,
    val bold: Boolean = false,
    val tall: Boolean = false,
    val before: Int = 0,
    val after: Int = 0,
)

/** [logo] = cetak logo AJT (gambar 1-bit, [ReceiptLogo]) di atas baris pertama. */
internal data class RenderedReceipt(val columns: Int, val lines: List<ReceiptLine>, val logo: Boolean = false) {
    fun preview(): String = lines.joinToString("\n") { line ->
        if (line.centered) " ".repeat((columns - line.text.length) / 2) + line.text else line.text
    }
}

internal object ReceiptRenderer {
    private const val SECTION_GAP = 4 // 0,5 mm
    private const val ITEM_GAP = 3
    private val date = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm 'WIB'", Locale.ROOT).withZone(storeZone)
    private val substitutions = mapOf(
        '×' to "x", '–' to "-", '—' to "-", '’' to "'", '‘' to "'", '“' to "\"", '”' to "\"",
        'ß' to "ss", 'Æ' to "AE", 'æ' to "ae", 'Ø' to "O", 'ø' to "o", 'Ł' to "L", 'ł' to "l",
    )
    private val marks = Regex("\\p{M}+")
    private val words = Regex("\\s+")
    private val unsafe = Regex("[^ -~]")

    fun render(header: ReceiptHeader, width: PaperWidth, content: ReceiptContent, copy: Boolean = false, logo: Boolean = false): RenderedReceipt {
        val out = Layout(width.columns, width.margin)
        with(out) {
            // Dengan logo, nama toko tidak dicetak lagi (sudah diwakili logo): langsung alamat dan telepon/WA.
            // Tanpa logo (setelan dimatikan), nama toko tetap jadi kepala struk.
            if (!logo) text(header.name.ifBlank { DEFAULT_RECEIPT_NAME }, centered = true, bold = true, tall = true)
            text(header.address, centered = true)
            text(header.phone, centered = true)
            rule()
            if (copy) text("SALINAN", centered = true, bold = true)
            when (content) {
                is ReceiptContent.SaleNote -> sale(content)
                is ReceiptContent.Service -> service(content)
                ReceiptContent.Test -> {
                    text("CETAK TES", centered = true, bold = true)
                    text("${width.label} / ${width.columns} kolom", centered = true)
                    full("0123456789".repeat(5).take(width.columns)) // Penggaris selebar kertas penuh, tanpa margin.
                    text("Angka di atas harus 1 baris", centered = true)
                    rule()
                    sample()
                }
            }
            if (header.footer.isNotBlank()) {
                rule()
                text(header.footer, centered = true)
            }
        }
        return RenderedReceipt(width.columns, out.lines, logo)
    }

    private fun Layout.sale(note: ReceiptContent.SaleNote) {
        val sale = note.sale
        if (sale.voidedAt != null) text("BATAL", centered = true, bold = true, tall = true)
        text("Nota ${note.number}", bold = true)
        text(date.format(Instant.ofEpochMilli(sale.createdAt)))
        text("Petugas: ${sale.operatorName}")
        rule()
        for (line in note.lines) {
            text(line.productName)
            val unit = UnitOfSale.of(line.unit).label
            text("${quantityLabel(line.quantity)} $unit x ${moneyLabel(line.price)}")
            amount("  Subtotal barang", line.total)
            gap()
        }
        rule()
        amount("Subtotal", sale.subtotal)
        if (sale.discount > 0) {
            amount("Diskon", -sale.discount)
            sale.discountReason?.let { text("Alasan: $it") }
        }
        amount("Total", sale.total, bold = true)
        if (sale.paymentMethod == CASH_METHOD) {
            amount("Tunai diterima", sale.cashReceived)
            amount("Kembalian", sale.cashReceived - sale.total, bold = true)
        } else {
            text("Dibayar dengan ${sale.paymentMethod}")
        }
        if (sale.voidedAt != null) {
            rule()
            text("Batal: ${date.format(Instant.ofEpochMilli(sale.voidedAt))}")
            sale.voidedBy?.let { text("Oleh: $it") }
            sale.voidReason?.let { text("Alasan: $it") }
        }
    }

    /** Contoh tata letak nota untuk Cetak tes. Ditandai jelas sebagai contoh, tidak membuat transaksi. */
    private fun Layout.sample() {
        text("CONTOH NOTA", centered = true, bold = true, tall = true)
        text("bukan transaksi", centered = true)
        text("Nota CONTOH-001", bold = true)
        text("Petugas: Contoh")
        rule()
        for ((name, unit, quantity, price) in listOf(
            Sample("Kabel NYM 2x1,5", "METER", 250, 9_500),
            Sample("Lampu LED 12W", "PCS", 200, 38_000),
            Sample("Stop kontak 4 lubang dengan kabel 3 meter", "PCS", 100, 45_000),
        )) {
            text(name)
            text("${quantityLabel(quantity)} ${UnitOfSale.of(unit).label} x ${moneyLabel(price)}")
            amount("  Subtotal barang", price * quantity / 100)
            gap()
        }
        rule()
        amount("Subtotal", 144_750)
        amount("Diskon", -4_750)
        text("Alasan: Contoh diskon")
        amount("Total", 140_000, bold = true)
        amount("Tunai diterima", 150_000)
        amount("Kembalian", 10_000, bold = true)
    }

    private data class Sample(val name: String, val unit: String, val quantity: Long, val price: Long)

    private fun Layout.service(content: ReceiptContent.Service) {
        val ticket = content.ticket
        if (ticket.cancelled) text("BATAL", centered = true, bold = true, tall = true)
        text(if (content.pickup) "PENGAMBILAN SERVIS" else "PENERIMAAN SERVIS", centered = true, bold = true)
        text("No. servis ${ticket.id}", bold = true)
        text(date.format(Instant.ofEpochMilli(if (content.pickup) requireNotNull(ticket.pickedAt) else ticket.createdAt)))
        text("Petugas: ${content.staff}")
        rule()
        text("Pelanggan: ${ticket.customer}")
        text("Barang: ${ticket.device}")
        text("Keluhan: ${ticket.complaint}")
        if (content.pickup) {
            val price = requireNotNull(ticket.price)
            val cash = requireNotNull(ticket.cash)
            rule()
            amount("Biaya final", price, bold = true)
            val method = ticket.paymentMethod ?: CASH_METHOD
            if (method == CASH_METHOD) {
                amount("Tunai diterima", cash)
                amount("Kembalian", cash - price, bold = true)
            } else {
                text("Dibayar dengan $method")
            }
        }
    }

    /** [columns] = kolom kertas; isi memakai [columns] dikurangi [margin] di kiri dan kanan. */
    private class Layout(private val columns: Int, private val margin: Int) {
        private val width = columns - 2 * margin
        private val pad = " ".repeat(margin)
        val lines = mutableListOf<ReceiptLine>()

        private fun add(text: String, centered: Boolean = false, bold: Boolean = false, tall: Boolean = false) {
            lines += ReceiptLine(if (centered) text else pad + text, centered, bold, tall)
        }

        /** Garis pemisah bagian, dengan jarak 1 mm di atas dan bawahnya. */
        fun rule() {
            val already = lines.lastOrNull()?.after ?: 0
            lines += ReceiptLine(pad + "-".repeat(width), before = (SECTION_GAP - already).coerceAtLeast(0), after = SECTION_GAP)
        }

        /** Jarak kecil setelah baris terakhir (misalnya antarbarang). Garis pemisah sesudahnya tidak menambah jarak lagi. */
        fun gap() {
            val last = lines.lastOrNull() ?: return
            lines[lines.lastIndex] = last.copy(after = maxOf(last.after, ITEM_GAP))
        }

        fun full(text: String) { lines += ReceiptLine(text.take(columns)) }

        fun text(value: String, centered: Boolean = false, bold: Boolean = false, tall: Boolean = false) {
            for (paragraph in value.lines()) {
                val replaced = buildString { paragraph.forEach { append(substitutions[it] ?: it.toString()) } }
                var remaining = Normalizer.normalize(replaced.replace('\t', ' '), Normalizer.Form.NFKD)
                    .replace(marks, "").replace(unsafe, "?").trim().replace(words, " ")
                while (remaining.length > width) {
                    val cut = remaining.lastIndexOf(' ', width).takeIf { it > 0 } ?: width
                    add(remaining.take(cut), centered, bold, tall)
                    remaining = remaining.drop(cut).trimStart()
                }
                if (remaining.isNotEmpty()) add(remaining, centered, bold, tall)
            }
        }

        fun amount(label: String, value: Long, bold: Boolean = false) {
            val rupiah = if (value < 0) "-" + moneyLabel(-value) else moneyLabel(value)
            if (label.length + 1 + rupiah.length <= width) {
                add(label + rupiah.padStart(width - label.length), bold = bold)
            } else {
                text(label, bold = bold)
                add(rupiah.padStart(width), bold = bold)
            }
        }
    }
}
