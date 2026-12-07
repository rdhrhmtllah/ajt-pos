package id.ajtelektronik.pos

import java.io.ByteArrayOutputStream

internal object EscPos {
    fun encode(receipt: RenderedReceipt, cut: Boolean): ByteArray {
        val output = ByteArrayOutputStream()
        fun command(vararg bytes: Int) { bytes.forEach(output::write) }
        command(0x1b, 0x40) // Initialize.
        command(0x1b, 0x74, 0) // PC437; receipt text uses the common ASCII range.
        for (line in receipt.lines) {
            command(0x1b, 0x61, if (line.centered) 1 else 0)
            command(0x1b, 0x45, if (line.bold) 1 else 0)
            command(0x1d, 0x21, if (line.tall) 1 else 0)
            output.write(line.text.toByteArray(Charsets.US_ASCII))
            command(0x0a)
        }
        command(0x1b, 0x61, 0, 0x1b, 0x45, 0, 0x1d, 0x21, 0)
        command(0x1b, 0x64, 4) // Feed to the manual tear bar or auto cutter.
        if (cut) command(0x1d, 0x56, 1)
        return output.toByteArray()
    }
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
