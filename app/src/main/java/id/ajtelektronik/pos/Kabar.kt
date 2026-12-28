package id.ajtelektronik.pos

import androidx.room.Embedded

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
