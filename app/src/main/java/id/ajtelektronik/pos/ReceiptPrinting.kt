package id.ajtelektronik.pos

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Entity
data class ReceiptSettings(
    @PrimaryKey val id: Int = 1,
    val printerAddress: String? = null,
    val printerName: String? = null,
    val paperColumns: Int = 32,
    val autoPrint: Boolean = false,
    val cutPaper: Boolean = false,
    val storeName: String = DEFAULT_RECEIPT_NAME,
    val address: String = "",
    val phone: String = "",
    val footer: String = "",
    @ColumnInfo(defaultValue = "") val openHours: String = "",
    @ColumnInfo(defaultValue = "") val serviceWarranty: String = "",
    /** Batas retur barang (hari), diatur di web admin. */
    @ColumnInfo(defaultValue = "7") val returnDays: Long = DEFAULT_RETURN_DAYS,
    /** Gaya struk: GARIS (v13, lengkap) atau RINGKAS (hemat kertas). */
    @ColumnInfo(defaultValue = "GARIS") val receiptStyle: String = ReceiptStyle.LINES.code,
    @ColumnInfo(defaultValue = "") val website: String = "",
) {
    internal val width get() = if (paperColumns == 48) PaperWidth.MM80 else PaperWidth.MM58
    internal val header get() = ReceiptHeader(storeName, address, phone, footer, openHours, serviceWarranty,
        ReceiptStyle.of(receiptStyle), website)
}

internal enum class PrintPhase(val message: String) {
    CONNECTING("Menghubungkan ke printer…"),
    SENDING("Terhubung. Mengirim struk…"),
    SENT("Data dikirim. Periksa hasil di printer."),
}

internal data class PrintState(val phase: PrintPhase? = null, val problem: PrinterProblem? = null) {
    val inProgress get() = phase == PrintPhase.CONNECTING || phase == PrintPhase.SENDING
    val message get() = phase?.message ?: problem?.message
}

internal data class PrintRequest(
    val content: ReceiptContent,
    val reference: String,
    val originalKey: String,
    val copy: Boolean = false,
    val key: String = originalKey,
) {
    fun asCopy() = copy(copy = true, key = "receipt:copy:${UUID.randomUUID()}")

    companion object {
        fun sale(receipt: SaleReceipt): PrintRequest {
            val sale = receipt.sale
            return PrintRequest(ReceiptContent.SaleNote(sale, receipt.lines, receipt.number, receipt.replaces, receipt.returns), sale.id,
                "receipt:sale:${sale.id}")
        }

        fun service(ticket: Ticket, pickup: Boolean, staff: String, deposit: Long = 0): PrintRequest {
            val kind = if (pickup) "pickup" else "intake"
            return PrintRequest(ReceiptContent.Service(ticket, pickup, staff, deposit), ticket.id,
                "receipt:service:$kind:${ticket.id}")
        }
    }
}

internal class ReceiptPrinting(
    private val dao: StoreDao,
    private val printer: ReceiptPrinter,
    /** Setelan perangkat "Cetak logo di kepala struk" (printer yang tidak mendukung gambar bisa mematikannya). */
    private val printLogo: () -> Boolean = { true },
) {
    suspend fun previous(key: String): PrintState? = dao.printAudit(key)?.let(::auditState)

    suspend fun print(request: PrintRequest, staff: Staff, testSettings: ReceiptSettings?, testLogo: Boolean? = null,
                      onConnected: () -> Unit): PrintState =
        withContext(Dispatchers.IO) {
            val settings = testSettings ?: dao.receiptSettings() ?: ReceiptSettings()
            val label = when (val content = request.content) {
                is ReceiptContent.SaleNote -> "nota ${content.number}" + if (content.sale.voidedAt != null) " BATAL" else ""
                is ReceiptContent.Service -> (if (content.pickup) "pengambilan" else "penerimaan") +
                    " servis ${content.ticket.displayNumber}" + if (content.ticket.cancelled) " BATAL" else ""
                is ReceiptContent.Combined -> "nota ${content.note.number} dan servis ${content.service.ticket.displayNumber}" +
                    if (content.note.sale.voidedAt != null) " BATAL" else ""
                is ReceiptContent.Test -> "tes printer"
            }
            val description = if (request.copy) "Cetak ulang (SALINAN) $label" else "Cetak $label"
            val test = request.content is ReceiptContent.Test
            val rendered = ReceiptRenderer.render(settings.header, settings.width, request.content, request.copy,
                logo = testLogo ?: printLogo())
            val bytes = EscPos.encode(rendered, settings.cutPaper)
            val event = AuditEvent(request.key, staff.id, staff.name, request.reference,
                "$description · hasil belum diketahui", System.currentTimeMillis())
            if (!test && dao.claimPrint(event) == -1L) return@withContext previous(request.key) ?: PrintState(problem = PrinterProblem.AUDIT)
            try {
                printer.send(settings.printerAddress, bytes, if (rendered.image) SendPacing.IMAGE_PAUSE else SendPacing.PAUSE, onConnected)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: PrinterFailure) {
                if (!test && failure.problem != PrinterProblem.UNKNOWN) dao.releasePrintClaim(request.key)
                return@withContext PrintState(problem = failure.problem)
            }
            if (!test) dao.updatePrintAudit(event.copy(description = "$description · data dikirim"))
            PrintState(phase = PrintPhase.SENT)
        }

    private fun auditState(event: AuditEvent) =
        if (event.description.endsWith(" · data dikirim")) PrintState(phase = PrintPhase.SENT)
        else PrintState(problem = PrinterProblem.UNKNOWN)
}
