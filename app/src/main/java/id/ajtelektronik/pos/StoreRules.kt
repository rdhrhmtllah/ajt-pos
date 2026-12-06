package id.ajtelektronik.pos

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

const val CASH_METHOD = "Tunai"
const val MAX_RUPIAH = 1_000_000_000L
const val MAX_UNITS = 10_000_000L

/**
 * Satuan jual. [name] adalah kode yang disimpan di Product.unit: "PCS" dan "METER" untuk satuan bawaan,
 * atau nama satuan itu sendiri untuk satuan dari master (mis. "roll"). [decimal] menentukan apakah jumlah boleh pecahan.
 */
data class UnitOfSale(val name: String, val label: String, val decimal: Boolean) {
    companion object {
        val PCS = UnitOfSale("PCS", "pcs", false)
        val METER = UnitOfSale("METER", "m", true)
        val builtIns: List<UnitOfSale> = listOf(PCS, METER)
        /** Satuan dari kode yang tersimpan; satuan master memakai [decimal] dari tabel UnitDef. */
        fun of(code: String, decimal: Boolean = false): UnitOfSale = builtIns.firstOrNull { it.name == code } ?: UnitOfSale(code, code, decimal)
        fun valueOf(code: String): UnitOfSale = of(code)
        fun custom(label: String, decimal: Boolean) = UnitOfSale(label, label, decimal)
    }
}

/** Nama satuan baru: huruf, angka, spasi, titik, atau garis miring; 1–20 karakter. */
fun normalizeUnitLabel(raw: String): String {
    val label = raw.trim().replace(Regex("\\s+"), " ")
    require(label.length in 1..20) { "Nama satuan 1–20 karakter." }
    require(Regex("[\\p{L}\\p{N} ./²³]+").matches(label)) { "Nama satuan hanya boleh huruf, angka, spasi, titik, atau garis miring." }
    require(UnitOfSale.builtIns.none { it.label.equals(label, true) || it.name.equals(label, true) } &&
        !label.equals("meter", true) && !label.equals("pc", true)) { "Satuan $label sudah ada." }
    return label
}

/** Nama kategori: spasi dirapikan, 1–60 karakter. */
fun normalizeCategory(raw: String): String {
    val name = raw.trim().replace(Regex("\\s+"), " ")
    require(name.length in 1..60) { "Nama kategori 1–60 karakter." }
    return name
}

fun quantity(text: String, unit: UnitOfSale, allowZero: Boolean = false): Long {
    val value = text.trim().replace(',', '.')
    val pattern = if (!unit.decimal) "\\d+" else "\\d+(\\.\\d{1,2})?"
    require(value.length <= 20 && value.matches(Regex(pattern))) {
        if (!unit.decimal) "Jumlah pcs harus bilangan bulat."
        else "Jumlah meter boleh memakai sampai 2 angka desimal."
    }
    val scaled = value.toBigDecimal().movePointRight(2)
    require(scaled <= BigDecimal.valueOf(MAX_UNITS)) { "Jumlah terlalu besar. Maksimal 100.000." }
    return scaled.longValueExact().also {
        require(allowZero || it > 0) { "Jumlah harus lebih dari nol." }
    }
}

fun convertedQuantity(packages: String, saleUnitsPerPackage: Long): Long =
    Math.multiplyExact(quantity(packages, UnitOfSale.PCS) / 100, saleUnitsPerPackage)

fun rupiah(text: String): Long {
    val value = text.trim().toLongOrNull()
    require(value != null && value >= 0) { "Masukkan nominal rupiah bulat, tanpa titik atau koma." }
    require(value <= MAX_RUPIAH) { "Nominal terlalu besar. Maksimal Rp1.000.000.000." }
    return value
}

fun lineTotal(units: Long, price: Long): Long {
    require(units >= 0 && price >= 0) { "Jumlah dan harga harus positif atau nol." }
    val total = BigDecimal.valueOf(units, 2).multiply(BigDecimal.valueOf(price)).setScale(0, RoundingMode.HALF_UP)
    require(total <= BigDecimal.valueOf(Long.MAX_VALUE)) { "Total baris terlalu besar. Periksa jumlah dan harga." }
    return total.longValueExact()
}

fun averageCost(stock: Long, cost: Long, received: Long, amountPaid: Long): Long {
    val previousValue = BigDecimal.valueOf(stock, 2).multiply(BigDecimal.valueOf(cost))
    val newQuantity = BigDecimal.valueOf(Math.addExact(stock, received), 2)
    return previousValue.add(BigDecimal.valueOf(amountPaid))
        .divide(newQuantity, 0, RoundingMode.HALF_UP).longValueExact()
}

enum class CostCheck { OK, CONFIRM, OWNER }

/**
 * Menilai harga beli per satuan terhadap modal rata-rata. Rp0 atau penyimpangan di atas 50% butuh PIN pemilik,
 * penyimpangan di atas 25% butuh konfirmasi.
 */
fun receiptCostCheck(currentCost: Long, received: Long, paid: Long): CostCheck {
    if (paid == 0L) return CostCheck.OWNER
    if (currentCost <= 0L || received <= 0L) return CostCheck.OK
    val unit = BigDecimal.valueOf(paid).multiply(BigDecimal(100)).divide(BigDecimal.valueOf(received), 4, RoundingMode.HALF_UP)
    val ratio = unit.divide(BigDecimal.valueOf(currentCost), 4, RoundingMode.HALF_UP)
    return when {
        ratio > BigDecimal("1.5") || ratio < BigDecimal("0.5") -> CostCheck.OWNER
        ratio > BigDecimal("1.25") || ratio < BigDecimal("0.75") -> CostCheck.CONFIRM
        else -> CostCheck.OK
    }
}

fun totalAfterDiscount(subtotal: Long, discount: Long, reason: String): Long {
    require(discount in 0..subtotal) { "Potongan tidak boleh melebihi subtotal." }
    require(discount == 0L || reason.isNotBlank()) { "Isi alasan potongan." }
    return subtotal - discount
}

/** Laba kotor = total nota setelah potongan dikurangi modal rata-rata saat dijual. */
fun grossProfit(total: Long, lines: List<SaleLine>): Long =
    lines.fold(total) { sum, line -> Math.subtractExact(sum, lineTotal(line.quantity, line.averageCost)) }

/** Selisih persen terhadap pembanding; null bila pembanding nol. */
fun deltaPercent(today: Long, before: Long): Int? =
    if (before <= 0L) null else BigDecimal.valueOf(today - before).multiply(BigDecimal(100))
        .divide(BigDecimal.valueOf(before), 0, RoundingMode.HALF_UP).toInt()

fun quantityLabel(units: Long): String =
    BigDecimal.valueOf(units, 2).stripTrailingZeros().toPlainString().replace('.', ',')

fun moneyLabel(value: Long): String =
    "Rp" + NumberFormat.getIntegerInstance(Locale.forLanguageTag("id-ID")).format(value)

private val cashDenominations = listOf(2_000L, 5_000L, 10_000L, 20_000L, 50_000L, 100_000L)

fun cashSuggestions(total: Long): List<Long> = cashDenominations.filter { it > total }.take(2)

fun groupedRupiahDigits(digits: String): String = digits.reversed().chunked(3).joinToString(".").reversed()

private val groupedRupiah = Regex("[0-9]{1,3}(\\.[0-9]{3})+")

fun rupiahInputDigits(input: String): String? {
    val value = input.trim().removePrefix("Rp").trim()
    val digits = when {
        value.all { it in '0'..'9' } -> value
        groupedRupiah.matches(value) -> value.replace(".", "")
        else -> return null
    }
    return digits.takeIf { it.isEmpty() || it.toLongOrNull() != null }
}

/** Papan angka rupiah: tambah digit, "000", atau hapus. Mengabaikan nilai di atas batas. */
fun appendRupiah(current: String, key: String): String {
    if (key == "⌫") return current.dropLast(1)
    if (key.any { it !in '0'..'9' }) return current
    val next = (current + key).trimStart('0')
    return if (next.isEmpty()) "" else if (next.toLongOrNull()?.let { it <= MAX_RUPIAH } == true) next else current
}

/** Papan angka jumlah: koma desimal hanya untuk meter, maksimal 2 desimal. */
fun appendQuantity(current: String, key: String, decimal: Boolean): String {
    if (key == "⌫") return current.dropLast(1)
    if (key == ",") return if (decimal && ',' !in current) (current.ifEmpty { "0" } + ",") else current
    if (key.length != 1 || key[0] !in '0'..'9') return current
    val comma = current.indexOf(',')
    if (comma >= 0) return if (current.length - comma > 2) current else current + key
    val next = (current + key).trimStart('0')
    return if (next.length > 6) current else next
}
