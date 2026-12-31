package id.ajtelektronik.pos

import java.io.ByteArrayOutputStream

internal object EscPos {
    /** Lebar satu kolom huruf (Font A) dalam titik. */
    private const val CELL = ReceiptLine.CELL

    fun encode(receipt: RenderedReceipt, cut: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        fun command(vararg bytes: Int) { bytes.forEach(output::write) }
        val dots = receipt.dots
        command(0x1b, 0x40) // Initialize.
        command(0x1b, 0x74, 0) // PC437; receipt text uses the common ASCII range.
        if (receipt.image) {
            // Gaya ringkas: seluruh isi berupa gambar.
            command(0x1b, 0x61, 0)
            if (receipt.logo) logo(output, dots, small = true)
            ReceiptImage.write(output, receipt)
            ReceiptImage.blank(output, ReceiptImage.TEAR) // Ruang sobek; ESC d di RPP02N mengumpan lebih panjang dari seharusnya.
            if (cut) command(0x1d, 0x56, 1)
            return output.toByteArray()
        }
        command(0x1b, 0x4a, EDGE_FEED) // Ruang kosong 2,5 mm di atas isi.
        if (receipt.logo) {
            logo(output, dots)
            command(0x1b, 0x4a, 12) // Jarak logo ke baris berikutnya.
        }
        val left = receipt.margin * CELL
        val width = receipt.contentWidth * CELL
        for (line in receipt.lines) {
            if (line.before > 0) command(0x1b, 0x4a, line.before.coerceAtMost(255)) // ESC J: umpan n titik.
            when (line.style) {
                LineStyle.DOUBLE_RULE -> {
                    command(0x1b, 0x61, 0)
                    raster(output, dots, left, width, listOf(true, true, false, false, false, true, true))
                }
                LineStyle.DASHED -> Unit // Hanya dipakai struk ringkas (gambar).
                LineStyle.THICK_RULE -> {
                    command(0x1b, 0x61, 0)
                    raster(output, dots, left, width, List(THICK_ROWS) { true })
                }
                LineStyle.TEXT -> {
                    command(0x1b, 0x61, if (line.centered) 1 else 0)
                    command(0x1b, 0x45, if (line.bold) 1 else 0)
                    if (line.indent > 0) {
                        command(0x1d, 0x21, 0) // Margin selalu selebar huruf biasa.
                        output.write(" ".repeat(line.indent).toByteArray(Charsets.US_ASCII))
                    }
                    command(0x1d, 0x21, (if (line.wide) 0x10 else 0) or (if (line.tall) 1 else 0))
                    output.write(line.text.toByteArray(Charsets.US_ASCII))
                    command(0x0a)
                }
            }
            if (line.after > 0) command(0x1b, 0x4a, line.after.coerceAtMost(255))
        }
        command(0x1b, 0x61, 0, 0x1b, 0x45, 0, 0x1d, 0x21, 0)
        command(0x1b, 0x4a, EDGE_FEED) // Ruang kosong 2,5 mm di bawah isi, sebanding dengan atas.
        command(0x1b, 0x64, 4) // Feed to the manual tear bar or auto cutter.
        if (cut) command(0x1d, 0x56, 1)
        return output.toByteArray()
    }

    /** Gambar raster (GS v 0) selebar kertas [dots]; tiap baris di [rows] hitam dari titik [left] sepanjang [width], atau kosong. */
    private fun raster(output: ByteArrayOutputStream, dots: Int, left: Int, width: Int, rows: List<Boolean>) {
        val rowBytes = dots / 8
        val ink = ByteArray(rowBytes)
        for (x in left until left + width) ink[x / 8] = (ink[x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
        output.write(byteArrayOf(0x1d, 0x76, 0x30, 0, (rowBytes and 0xff).toByte(), (rowBytes shr 8).toByte(),
            (rows.size and 0xff).toByte(), (rows.size shr 8).toByte()))
        for (filled in rows) output.write(if (filled) ink else ByteArray(rowBytes))
    }

    /** Logo sebagai gambar raster (GS v 0), dikirim per 24 baris supaya muat di buffer printer kecil. */
    private fun logo(output: ByteArrayOutputStream, dots: Int, small: Boolean = false) {
        val rowBytes = dots / 8
        val raster = ReceiptLogo.raster(dots, small)
        val height = ReceiptLogo.height(dots, small)
        output.write(byteArrayOf(0x1b, 0x61, 0)) // Rata kiri: logo sudah ditengahkan di dalam gambar.
        var row = 0
        while (row < height) {
            val rows = minOf(LOGO_BAND, height - row)
            output.write(byteArrayOf(0x1d, 0x76, 0x30, 0, (rowBytes and 0xff).toByte(), (rowBytes shr 8).toByte(),
                (rows and 0xff).toByte(), (rows shr 8).toByte()))
            output.write(raster, row * rowBytes, rows * rowBytes)
            row += rows
        }
    }

    private const val LOGO_BAND = 24
    /** Garis tebal di bawah judul bagian: 5 titik (0,6 mm). */
    private const val THICK_ROWS = 5
    /** 2,5 mm (8 titik per mm) di atas dan di bawah isi struk. */
    private const val EDGE_FEED = 20
}

internal data class PairedPrinter(val address: String, val name: String)

internal enum class PrinterProblem(val message: String) {
    UNSUPPORTED("Bluetooth Classic tidak tersedia di perangkat ini."),
    PERMISSION("Izinkan Perangkat di sekitar agar AJT POS dapat terhubung ke printer yang sudah dipasangkan."),
    BLUETOOTH_OFF("Bluetooth mati. Nyalakan Bluetooth lalu coba lagi."),
    NO_PRINTER("Pilih printer yang sudah dipasangkan di Setelan > Printer struk."),
    NOT_PAIRED("Printer belum dipasangkan di HP ini. Pasangkan di pengaturan Bluetooth, lalu pilih lagi."),
    OFFLINE("Printer tidak terhubung. Periksa daya, jarak, dan apakah printer sedang dipakai perangkat lain."),
    PAPER("Kertas printer habis. Isi gulungan kertas, lalu coba lagi."),
    UNKNOWN("Pengiriman terputus. Periksa hasil dan kertas printer sebelum mencetak salinan."),
    AUDIT("Catatan cetak tidak dapat disimpan. Coba lagi."),
}

internal data class PrinterAvailability(
    val devices: List<PairedPrinter> = emptyList(),
    val problem: PrinterProblem? = null,
)

internal class PrinterFailure(val problem: PrinterProblem) : Exception(problem.message)

internal interface ReceiptPrinter {
    fun availability(): PrinterAvailability
    suspend fun send(address: String?, data: ByteArray, pause: Long, onConnected: () -> Unit)
}
