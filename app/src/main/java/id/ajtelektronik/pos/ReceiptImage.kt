package id.ajtelektronik.pos

import java.io.ByteArrayOutputStream

/**
 * Struk ringkas sebagai gambar raster (GS v 0), satu gambar per baris struk. Huruf, jarak baris, dan rata kiri-kanan
 * ditentukan di sini, bukan oleh printer: printer murah (contoh: RPP02N) mengabaikan huruf kecil dan menambah jarak baris.
 */
internal object ReceiptImage {
    /** Tepi kiri dan kanan isi dalam titik; kertasnya sendiri masih punya tepi yang tidak tercetak sekitar 5 mm. */
    const val INSET = 3
    val CELL = ReceiptFont.NORMAL.width
    private const val DASH = 8
    private const val DASH_GAP = 4
    private const val RULE_ROWS = 2
    private const val LOGO_GAP = 8
    /** Kertas kosong setelah isi sampai pisau sobek: 11 mm. */
    const val TEAR = 88

    fun width(dots: Int) = dots - 2 * INSET

    fun font(line: ReceiptLine) = when {
        line.tall -> ReceiptFont.BIG
        line.small -> ReceiptFont.SMALL
        line.bold -> ReceiptFont.BOLD
        else -> ReceiptFont.NORMAL
    }

    /** Kiri dan kanan baris; [ReceiptLine.right] huruf terakhir menempel di tepi kanan. */
    private fun parts(line: ReceiptLine) = line.text.dropLast(line.right).trimEnd() to line.text.takeLast(line.right)

    /** Titik yang dipakai baris ini, termasuk jarak minimal antara kiri dan kanan. */
    fun used(line: ReceiptLine): Int {
        val (left, right) = parts(line)
        val gap = if (left.isNotEmpty() && right.isNotEmpty()) 1 else 0
        return line.indent * CELL + (left.length + gap + right.length) * font(line).width
    }

    fun write(output: ByteArrayOutputStream, receipt: RenderedReceipt) {
        val dots = receipt.dots
        if (receipt.logo) blank(output, LOGO_GAP)
        var gap = 0
        for (line in receipt.lines) {
            blank(output, gap + line.before)
            if (line.style == LineStyle.DASHED) emit(output, dashes(dots), dots / 8, RULE_ROWS) else text(output, line, dots)
            gap = line.after
        }
        blank(output, gap)
    }

    private fun text(output: ByteArrayOutputStream, line: ReceiptLine, dots: Int) {
        val font = font(line)
        val rowBytes = dots / 8
        val image = ByteArray(rowBytes * font.height)
        fun draw(text: String, start: Int) = text.forEachIndexed { i, char ->
            for (row in 0 until font.height) {
                val bits = font.row(char, row)
                for (x in 0 until font.width) if (bits and (0x8000 ushr x) != 0) ink(image, row * rowBytes, start + i * font.width + x)
            }
        }
        val (left, right) = parts(line)
        if (line.centered) draw(line.text, ((dots - line.text.length * font.width) / 2).coerceAtLeast(0))
        else {
            draw(left, INSET + line.indent * CELL)
            draw(right, dots - INSET - right.length * font.width)
        }
        emit(output, image, rowBytes, font.height)
    }

    /** Garis putus-putus yang mulai dan berakhir tepat di tepi isi. */
    private fun dashes(dots: Int): ByteArray {
        val row = ByteArray(dots / 8)
        val count = (width(dots) + DASH_GAP) / (DASH + DASH_GAP)
        for (i in 0 until count) {
            val start = INSET + i * (width(dots) - DASH) / (count - 1)
            for (x in start until start + DASH) ink(row, 0, x)
        }
        return ByteArray(row.size * RULE_ROWS) { row[it % row.size] }
    }

    private fun ink(image: ByteArray, offset: Int, x: Int) {
        val at = offset + x / 8
        image[at] = (image[at].toInt() or (0x80 ushr (x % 8))).toByte()
    }

    /** Ruang kosong [rows] titik sebagai gambar selebar 1 byte: ukurannya pasti, tidak bergantung setelan printer. */
    fun blank(output: ByteArrayOutputStream, rows: Int) { if (rows > 0) raster(output, ByteArray(rows), 1, 1, rows) }

    /** Kirim gambar tanpa kolom kosong di kanan, supaya data lebih kecil dan cetak lebih cepat. */
    private fun emit(output: ByteArrayOutputStream, image: ByteArray, rowBytes: Int, rows: Int) {
        val used = (rowBytes downTo 1).firstOrNull { n -> (0 until rows).any { image[it * rowBytes + n - 1] != 0.toByte() } } ?: 1
        raster(output, image, rowBytes, used, rows)
    }

    private fun raster(output: ByteArrayOutputStream, image: ByteArray, rowBytes: Int, used: Int, rows: Int) {
        output.write(byteArrayOf(0x1d, 0x76, 0x30, 0, used.toByte(), 0, (rows and 0xff).toByte(), (rows shr 8).toByte()))
        for (row in 0 until rows) output.write(image, row * rowBytes, used)
    }
}
