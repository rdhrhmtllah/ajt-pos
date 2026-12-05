package id.ajtelektronik.pos

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

const val CASH_METHOD = "Tunai"

enum class UnitOfSale(val label: String) {
    PCS("pcs"), METER("m")
}

fun quantity(text: String, unit: UnitOfSale, allowZero: Boolean = false): Long {
    val value = text.trim().replace(',', '.')
    val pattern = if (unit == UnitOfSale.PCS) "\\d+" else "\\d+(\\.\\d{1,2})?"
    require(value.length <= 20 && value.matches(Regex(pattern))) {
        if (unit == UnitOfSale.PCS) "Jumlah pcs harus bilangan bulat."
        else "Jumlah meter boleh memakai sampai 2 angka desimal."
    }
    val scaled = value.toBigDecimal().movePointRight(2)
    require(scaled <= BigDecimal.valueOf(Long.MAX_VALUE)) { "Jumlah terlalu besar." }
    return scaled.longValueExact().also {
        require(allowZero || it > 0) { "Jumlah harus lebih dari nol." }
    }
}

fun convertedQuantity(packages: String, saleUnitsPerPackage: Long): Long =
    Math.multiplyExact(quantity(packages, UnitOfSale.PCS) / 100, saleUnitsPerPackage)

fun rupiah(text: String): Long {
    val value = text.trim().toLongOrNull()
    require(value != null && value >= 0) { "Masukkan nominal rupiah bulat, tanpa titik atau koma." }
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

fun totalAfterDiscount(subtotal: Long, discount: Long, reason: String): Long {
    require(discount in 0..subtotal) { "Potongan tidak boleh melebihi subtotal." }
    require(discount == 0L || reason.isNotBlank()) { "Isi alasan potongan." }
    return subtotal - discount
}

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
