package id.ajtelektronik.pos

import java.io.ByteArrayOutputStream

internal object EscPos {
    fun encode(receipt: RenderedReceipt, cut: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        fun command(vararg bytes: Int) { bytes.forEach(output::write) }
        command(0x1b, 0x40) // Initialize.
        command(0x1b, 0x74, 0) // PC437; receipt text uses the common ASCII range.
        command(0x1b, 0x4a, EDGE_FEED) // Ruang kosong 2,5 mm di atas isi struk.
        if (receipt.logo) logo(output, if (receipt.columns >= PaperWidth.MM80.columns) 576 else 384)
        for (line in receipt.lines) {
            if (line.before > 0) command(0x1b, 0x4a, line.before.coerceAtMost(255)) // ESC J: umpan n titik.
            command(0x1b, 0x61, if (line.centered) 1 else 0)
            command(0x1b, 0x45, if (line.bold) 1 else 0)
            command(0x1d, 0x21, if (line.tall) 1 else 0)
            output.write(line.text.toByteArray(Charsets.US_ASCII))
            command(0x0a)
            if (line.after > 0) command(0x1b, 0x4a, line.after.coerceAtMost(255))
        }
        command(0x1b, 0x61, 0, 0x1b, 0x45, 0, 0x1d, 0x21, 0)
        command(0x1b, 0x4a, EDGE_FEED) // Ruang kosong 2,5 mm di bawah isi, sebanding dengan atas.
        command(0x1b, 0x64, 4) // Feed to the manual tear bar or auto cutter.
        if (cut) command(0x1d, 0x56, 1)
        return output.toByteArray()
    }

    /** Logo sebagai gambar raster (GS v 0), dikirim per 24 baris supaya muat di buffer printer kecil. */
    private fun logo(output: ByteArrayOutputStream, dots: Int) {
        val rowBytes = dots / 8
        val raster = ReceiptLogo.raster(dots)
        output.write(byteArrayOf(0x1b, 0x61, 0)) // Rata kiri: logo sudah ditengahkan di dalam gambar.
        var row = 0
        while (row < ReceiptLogo.HEIGHT) {
            val rows = minOf(LOGO_BAND, ReceiptLogo.HEIGHT - row)
            output.write(byteArrayOf(0x1d, 0x76, 0x30, 0, (rowBytes and 0xff).toByte(), (rowBytes shr 8).toByte(),
                (rows and 0xff).toByte(), (rows shr 8).toByte()))
            output.write(raster, row * rowBytes, rows * rowBytes)
            row += rows
        }
    }

    private const val LOGO_BAND = 24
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
    suspend fun send(address: String?, data: ByteArray, onConnected: () -> Unit)
}
