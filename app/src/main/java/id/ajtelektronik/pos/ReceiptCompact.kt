package id.ajtelektronik.pos

/**
 * Struk ringkas hemat kertas, mengikuti mock-struk-ringkas-final: logo kecil di tengah (ikut saklar logo), alamat dan
 * "WA | website" huruf kecil di tengah, nomor nota kiri + tanggal kanan, kasir kiri + pelanggan kanan, barang nama +
 * nominal dengan jumlah x harga huruf kecil menjorok, servis tebal + nominal dengan "No. servis | keluhan" menjorok,
 * TOTAL besar, Tunai/Kembali kiri-kanan, penutup di tengah. Isi memenuhi lebar cetak dari tepi ke tepi dan dikirim
 * sebagai gambar ([ReceiptImage]). Semua isi dari data dan Setelan; yang kosong tidak dicetak.
 */
internal object CompactReceipt {
    private const val RULE_BEFORE = 6
    private const val RULE_AFTER = 7
    private const val ITEM_GAP = 3

    fun render(header: ReceiptHeader, width: PaperWidth, content: ReceiptContent, copy: Boolean, logo: Boolean): RenderedReceipt {
        val dots = width.columns * ReceiptLine.CELL
        val out = ReceiptRenderer.Layout(ReceiptImage.width(dots) / ReceiptImage.CELL, 0, ReceiptImage.width(dots))
        with(out) {
            // Dengan logo, nama toko tidak dicetak (diwakili logo), seperti mock. Tanpa logo, nama toko jadi kepala.
            if (!logo) text(header.name.ifBlank { DEFAULT_RECEIPT_NAME }, centered = true, bold = true)
            small(listOf(header.address), centered = true)
            small(listOf(wa(header.phone), header.website), centered = true)
            rule()
            if (copy) text("SALINAN", centered = true, bold = true)
            val service = when (content) {
                is ReceiptContent.SaleNote -> { sale(content); false }
                is ReceiptContent.Service -> { service(content); content.pickup }
                is ReceiptContent.Combined -> { combined(content); true }
                is ReceiptContent.Test -> {
                    text("CETAK TES", centered = true, bold = true)
                    small(listOf("Contoh ${content.kind.label.lowercase()}, ${content.length.label.lowercase()}. Bukan transaksi."), centered = true)
                    rule()
                    when (val sample = ReceiptRenderer.sample(content)) {
                        is ReceiptContent.SaleNote -> sale(sample)
                        is ReceiptContent.Service -> service(sample)
                        is ReceiptContent.Combined -> combined(sample)
                        is ReceiptContent.Test -> Unit
                    }
                    content.kind != TestKind.SALE
                }
            }
            closing(header, service)
        }
        return RenderedReceipt(out.columns, out.lines, logo = logo, image = true, dots = dots)
    }

    private fun number(value: Long) = ReceiptRenderer.number(value)
    private fun time(ms: Long) = ReceiptRenderer.time(ms)
    private fun wa(phone: String): String {
        val p = phone.trim()
        return if (p.isEmpty() || p.startsWith("WA", ignoreCase = true)) p else "WA $p"
    }

    private fun ReceiptRenderer.Layout.sale(note: ReceiptContent.SaleNote) {
        val sale = note.sale
        if (sale.voidedAt != null) text("BATAL", centered = true, bold = true, tall = true)
        if (note.temporary) text("NOTA SEMENTARA", centered = true, bold = true)
        info(note.number, time(sale.createdAt), sale.operatorName, "", numberNote(note))
        items(note)
        totals(sale.total, listOf(Pay(sale.paymentMethod, sale.cashReceived, sale.total)))
        returned(note.returns)
        voided(sale)
    }

    /** Servis saja: nomor servis tetap di detail servis, jadi baris pertama info hanya tanggal. */
    private fun ReceiptRenderer.Layout.service(content: ReceiptContent.Service) {
        val ticket = content.ticket
        if (ticket.cancelled) text("BATAL", centered = true, bold = true, tall = true)
        if (!content.pickup) text("TANDA TERIMA SERVIS", centered = true, bold = true)
        val at = if (content.pickup) requireNotNull(ticket.pickedAt) else ticket.createdAt
        info("", time(at), content.staff, ticket.customer, staffLabel = if (content.pickup) "Kasir" else "Petugas")
        serviceLines(content)
        if (content.pickup) {
            val due = maxOf(requireNotNull(ticket.price) - content.deposit, 0)
            totals(due, listOf(Pay(ticket.paymentMethod ?: CASH_METHOD, requireNotNull(ticket.cash), due)))
        }
    }

    private fun ReceiptRenderer.Layout.combined(content: ReceiptContent.Combined) {
        val sale = content.note.sale
        val ticket = content.service.ticket
        if (sale.voidedAt != null) text("BATAL", centered = true, bold = true, tall = true)
        if (content.note.temporary) text("NOTA SEMENTARA", centered = true, bold = true)
        info(content.note.number, time(sale.createdAt), sale.operatorName, ticket.customer, numberNote(content.note))
        items(content.note)
        itemGap()
        serviceLines(content.service)
        val price = maxOf((ticket.price ?: 0) - content.service.deposit, 0)
        totals(sale.total + price, listOf(Pay(sale.paymentMethod, sale.cashReceived, sale.total),
            Pay(ticket.paymentMethod ?: CASH_METHOD, ticket.cash ?: price, price)))
        voided(sale)
    }

    /** "No. nota" kiri + tanggal kanan; "Kasir: X" kiri + "Pelanggan: Y" kanan. Yang kosong dilewati. */
    private fun ReceiptRenderer.Layout.info(number: String, at: String, staff: String, customer: String, note: String = "", staffLabel: String = "Kasir") {
        sides(number.trim().takeIf { it.isNotEmpty() }?.let { "No. $it" }.orEmpty(), at)
        sides(staff.trim().takeIf { it.isNotEmpty() }?.let { "$staffLabel: $it" }.orEmpty(),
            customer.trim().takeIf { it.isNotEmpty() }?.let { "Pelanggan: $it" }.orEmpty())
        small(listOf(note))
        rule()
    }

    /** Hubungan nomor sementara dengan nomor resmi, supaya struk lama tetap bisa dilacak. */
    private fun numberNote(note: ReceiptContent.SaleNote) = when {
        note.temporary -> "Nomor nota resmi menyusul."
        note.replaces != null -> "Pengganti nota sementara ${note.replaces}"
        else -> ""
    }

    private fun ReceiptRenderer.Layout.returned(returns: List<SaleReturn>) {
        if (returns.isEmpty()) return
        rule()
        text("RETUR", bold = true)
        returns.forEach { r ->
            item(r.productName, number(-r.amount))
            small(listOf("${quantityLabel(r.quantity)} dikembalikan", time(r.createdAt), r.reason), indent = 1)
        }
        sides("Uang kembali", number(returns.sumOf { it.amount }))
    }

    private fun ReceiptRenderer.Layout.items(note: ReceiptContent.SaleNote) {
        val sale = note.sale
        note.lines.forEachIndexed { i, line ->
            item(line.productName, number(line.total))
            val unit = if (line.unit.equals("PCS", ignoreCase = true)) "" else " " + UnitOfSale.of(line.unit).label + " "
            val times = if (unit.isEmpty()) "x" else "x "
            small(listOf("${quantityLabel(line.quantity)}${unit}$times${number(line.price)}"), indent = 1)
            if (i < note.lines.lastIndex) itemGap()
        }
        if (sale.discount > 0) {
            itemGap()
            item("Diskon", number(-sale.discount))
            sale.discountReason?.let { small(listOf(it), indent = 1) }
        }
    }

    /** "Servis: barang" tebal + nominal; di bawahnya "No. servis | keluhan" huruf kecil menjorok. */
    private fun ReceiptRenderer.Layout.serviceLines(content: ReceiptContent.Service) {
        val ticket = content.ticket
        val amount = if (content.pickup) ticket.price?.let(::number).orEmpty()
            else ticket.estimate?.let { "Est. " + number(it) }.orEmpty()
        item(ticket.device.trim().takeIf { it.isNotEmpty() }?.let { "Servis: $it" } ?: "Servis", amount, bold = true)
        small(listOf(ticket.displayNumber.trim().takeIf { it.isNotEmpty() }?.let { "No. $it" }.orEmpty(), ticket.complaint), indent = 2)
        if (!ticket.numberFinal) small(listOf("Nomor servis sementara; nomor resmi menyusul."), indent = 2)
        else if (ticket.number != null && ticket.tempPrinted == 1L) ticket.tempNumber?.let { small(listOf("Pengganti nomor sementara $it"), indent = 2) }
        if (content.deposit > 0) {
            itemGap()
            if (!content.pickup) sides("DP diterima", number(content.deposit))
            else {
                sides("DP sudah dibayar", number(-content.deposit))
                val back = content.deposit - (ticket.price ?: 0)
                if (back > 0) sides("DP dikembalikan", number(back))
            }
        }
    }

    private data class Pay(val method: String, val received: Long, val due: Long)

    private fun ReceiptRenderer.Layout.totals(total: Long, payments: List<Pay>) {
        rule()
        lines += ReceiptLine("TOTAL" + moneyLabel(total).padStart(width - 5), bold = true, tall = true, right = moneyLabel(total).length)
        val cash = payments.filter { it.method == CASH_METHOD }
        for (other in payments - cash.toSet()) sides(other.method, number(other.due))
        if (cash.isNotEmpty()) {
            val received = cash.sumOf { it.received }
            sides(CASH_METHOD, number(received))
            sides("Kembali", number(received - cash.sumOf { it.due }))
        }
    }

    private fun ReceiptRenderer.Layout.voided(sale: Sale) {
        val at = sale.voidedAt ?: return
        small(listOf(listOfNotNull("Dibatalkan ${time(at)}", sale.voidedBy?.let { "oleh $it" }).joinToString(" "), sale.voidReason.orEmpty()))
    }

    /** Penutup sebaris di tengah: ucapan | garansi servis (garansi hanya bila struk memuat pengambilan servis). */
    private fun ReceiptRenderer.Layout.closing(header: ReceiptHeader, service: Boolean) {
        val footer = header.footer.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        val warranty = header.warranty.trim().takeIf { service && it.isNotEmpty() }?.let { "Garansi servis $it" }.orEmpty()
        if (footer.isEmpty() && warranty.isEmpty()) return
        rule()
        small(listOf(footer, warranty), centered = true)
    }

    // ---------- tata letak ----------

    /** Garis putus-putus selebar isi. */
    private fun ReceiptRenderer.Layout.rule() {
        lines += ReceiptLine("", before = RULE_BEFORE, after = RULE_AFTER, style = LineStyle.DASHED)
    }

    private fun ReceiptRenderer.Layout.itemGap() {
        val last = lines.lastOrNull() ?: return
        lines[lines.lastIndex] = last.copy(after = maxOf(last.after, ITEM_GAP))
    }

    /** Kiri dan kanan sebaris: huruf biasa, lalu huruf kecil bila tidak muat, lalu dua baris. Yang kosong dilewati. */
    private fun ReceiptRenderer.Layout.sides(left: String, right: String) {
        val l = clean(left)
        val r = clean(right)
        val length = l.length + 1 + r.length
        when {
            l.isEmpty() && r.isEmpty() -> return
            length <= width -> row(l, r, width)
            length <= smallWidth(0) -> row(l, r, smallWidth(0), small = true)
            else -> { wrap(l, width).forEach { row(it, "", width) }; wrap(r, width).forEach { row("", it, width) } }
        }
    }

    private fun ReceiptRenderer.Layout.row(left: String, right: String, room: Int, bold: Boolean = false, small: Boolean = false) {
        lines += ReceiptLine(if (right.isEmpty()) left else left + right.padStart(room - left.length), bold = bold, small = small, right = right.length)
    }

    /** Nama kiri (berlanjut ke baris berikut bila panjang), nominal kanan di baris pertama. */
    private fun ReceiptRenderer.Layout.item(name: String, amount: String, bold: Boolean = false) {
        val right = clean(amount)
        val room = if (right.isEmpty()) width else width - right.length - 1
        val parts = wrap(clean(name), room.coerceAtLeast(8))
        row(parts.firstOrNull().orEmpty(), right, width, bold)
        if (parts.size > 1) wrap(parts.drop(1).joinToString(" "), width).forEach { row(it, "", width, bold) }
    }

    /** Banyaknya huruf kecil yang muat sebaris setelah [indent] kolom huruf biasa. */
    private fun ReceiptRenderer.Layout.smallWidth(indent: Int) = (contentDots - indent * ReceiptImage.CELL) / ReceiptFont.SMALL.width

    /** Huruf kecil: bagian yang tidak kosong digabung " | ", dilipat sesuai lebar huruf kecil. [indent] = kolom huruf biasa dari tepi. */
    private fun ReceiptRenderer.Layout.small(parts: List<String>, centered: Boolean = false, indent: Int = 0) {
        val text = parts.map { clean(it) }.filter { it.isNotEmpty() }.joinToString(" | ")
        if (text.isEmpty()) return
        wrap(text, smallWidth(indent)).forEach { lines += ReceiptLine(it, centered = centered, indent = if (centered) 0 else indent, small = true) }
    }
}
