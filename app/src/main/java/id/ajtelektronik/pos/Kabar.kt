package id.ajtelektronik.pos

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Embedded
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * Kabar pelanggan lewat WhatsApp saat servis siap diambil. Dikirim petugas dari WhatsApp di HP-nya; setelah dikonfirmasi
 * terkirim dicatat di log ([NEWS_MARK]) yang ikut sinkron. Aturan dan kalimatnya harus sama dengan server (kabar.rs).
 */
internal const val NEWS_MARK = "Pelanggan dikabari"
private const val DAY_MS = 86_400_000L

internal enum class NewsStep(val days: Long, val label: String) {
    READY(0, "siap diambil"), WEEK(7, "pengingat 7 hari"), MONTH(30, "pengingat 30 hari")
}

/** Tiket siap diambil dan waktu terakhir pelanggannya dikabari. */
data class ReadyTicket(@Embedded val ticket: Ticket, val told: Long?)

internal val Ticket.readyAt: Long get() = stageChangedAt ?: createdAt

internal fun newsStep(readyAt: Long, now: Long): NewsStep =
    NewsStep.entries.lastOrNull { (now - readyAt) / DAY_MS >= it.days } ?: NewsStep.READY

/** Kabar yang perlu dikirim sekarang, atau null bila tahap ini sudah dikabari. */
internal fun newsDue(readyAt: Long, told: Long?, now: Long): NewsStep? =
    newsStep(readyAt, now).takeIf { told == null || told < readyAt + it.days * DAY_MS }

/** Nomor untuk wa.me (kode negara, tanpa tanda), atau null bila bukan nomor HP yang lengkap. */
internal fun whatsappNumber(phone: String): String? {
    val digits = phone.filter { it in '0'..'9' }
    val international = phone.trimStart().startsWith("+")
    val number = when {
        digits.startsWith("08") -> "62" + digits.drop(1)
        digits.startsWith("8") && !international -> "62$digits"
        digits.startsWith("628") || international -> digits
        else -> return null
    }
    return number.takeIf { it.length in 10..15 }
}

internal fun newsMessage(t: Ticket, store: ReceiptSettings, held: Long, now: Long): String {
    val item = "${t.device.trim()} dengan nomor servis ${t.displayNumber}"
    val days = (now - t.readyAt) / DAY_MS
    val opening = when {
        t.cancelled -> "$item tidak jadi diservis dan bisa diambil di ${store.storeName}."
        days >= NewsStep.WEEK.days -> "kami mengingatkan $item sudah siap diambil di ${store.storeName} sejak $days hari lalu."
        else -> "$item sudah selesai dan bisa diambil di ${store.storeName}."
    }
    val details = buildList {
        val price = t.price
        if (t.cancelled) { if (held > 0) add("DP ${moneyLabel(held)} dikembalikan saat barang diambil.") }
        else if (price != null) {
            add(if (price == 0L) "Biaya: gratis" else "Biaya: ${moneyLabel(price)}")
            if (held > 0) { add("DP: ${moneyLabel(held)}"); add("Sisa bayar: ${moneyLabel(maxOf(price - held, 0))}") }
        }
        if (store.openHours.isNotBlank()) add("Jam buka: ${store.openHours.trim()}")
    }
    return listOf("Halo Kak ${t.customer.trim()}, $opening", details.joinToString("\n"), "Terima kasih.").filter { it.isNotEmpty() }.joinToString("\n\n")
}

private val noteDate = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm").withZone(storeZone)

/** Nota servis (penerimaan atau pengambilan) sebagai teks WhatsApp; isinya sama dengan struk cetak. */
internal fun serviceNoteMessage(content: ReceiptContent.Service, store: ReceiptSettings): String {
    val t = content.ticket
    val head = listOf("*${store.storeName}*", store.address.trim(), store.phone.trim())
    val facts = buildList {
        add(if (content.pickup) "*Nota pengambilan servis*" else "*Nota penerimaan servis*")
        add("No. servis: *${t.displayNumber}*" + if (t.numberFinal) "" else " (sementara, nomor resmi menyusul)")
        if (t.number != null && t.tempPrinted == 1L && t.tempNumber != null) add("Pengganti nomor sementara ${t.tempNumber}")
        add("Tanggal: ${noteDate.format(Instant.ofEpochMilli(if (content.pickup) requireNotNull(t.pickedAt) else t.createdAt))}")
        add("Pelanggan: ${t.customer.trim()}")
        add("Barang: ${t.device.trim()}")
        add("Keluhan: ${t.complaint.trim()}")
        add("${if (content.pickup) "Kasir" else "Petugas"}: ${content.staff}")
    }
    val money = buildList {
        if (t.cancelled) add("Servis dibatalkan")
        if (!content.pickup) {
            t.estimate?.let { add("Estimasi biaya: ${moneyLabel(it)}") }
            if (content.deposit > 0) add("DP diterima: ${moneyLabel(content.deposit)}")
        } else {
            val price = requireNotNull(t.price)
            add("Biaya servis: ${moneyLabel(price)}")
            if (content.deposit > 0) add("DP sudah dibayar: ${moneyLabel(content.deposit)}")
            if (content.deposit > price) add("DP dikembalikan: ${moneyLabel(content.deposit - price)}")
            add("*Dibayar saat pengambilan: ${moneyLabel(maxOf(price - content.deposit, 0))}* (${t.paymentMethod ?: CASH_METHOD})")
            if (!t.cancelled && store.serviceWarranty.isNotBlank()) add("Garansi servis: ${store.serviceWarranty.trim()}")
        }
    }
    val closing = buildList {
        if (!content.pickup) add("Simpan pesan ini dan tunjukkan nomor servisnya saat mengambil barang.")
        if (store.openHours.isNotBlank()) add("Jam buka: ${store.openHours.trim()}")
    }
    return listOf(head, facts, money, closing, listOf(store.footer.trim()))
        .map { part -> part.filter { it.isNotBlank() }.joinToString("\n") }.filter { it.isNotEmpty() }.joinToString("\n\n")
}

/** Buka WhatsApp di HP ini dengan pesan terisi. False bila tidak ada aplikasi yang bisa membukanya. */
internal fun openWhatsapp(context: Context, number: String, message: String): Boolean = runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number").buildUpon().appendQueryParameter("text", message).build()))
}.isSuccess
