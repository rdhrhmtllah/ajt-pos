package id.ajtelektronik.pos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class StoreRulesTest {
    @Test
    fun meterAcceptsIndonesianDecimalAndMultipliesPrice() {
        assertEquals(250L, quantity("2,5", UnitOfSale.METER))
        assertEquals(8_750L, lineTotal(250, 3_500))
        assertEquals(1L, lineTotal(50, 1))
    }

    @Test
    fun rejectsFractionalPcsAndPrecisionBeyondTwoPlaces() {
        assertThrows(IllegalArgumentException::class.java) { quantity("2,5", UnitOfSale.PCS) }
        assertThrows(IllegalArgumentException::class.java) { quantity("2,501", UnitOfSale.METER) }
        assertThrows(IllegalArgumentException::class.java) { quantity("0", UnitOfSale.PCS) }
        assertEquals(0L, quantity("0", UnitOfSale.PCS, allowZero = true))
    }

    @Test
    fun convertsTwoFiftyMeterRollsToOneHundredMeters() {
        assertEquals(10_000L, convertedQuantity("2", quantity("50", UnitOfSale.METER)))
        assertThrows(IllegalArgumentException::class.java) { convertedQuantity("0,5", 5_000) }
    }

    @Test
    fun weightedAverageUsesRemainingStockAndTotalPurchaseCost() {
        assertEquals(3_000L, averageCost(1000, 2_000, 2000, 70_000))
        assertEquals(3_000L, averageCost(0, 99_999, 5000, 150_000))
    }

    @Test
    fun discountNeedsReasonAndCannotExceedSubtotal() {
        assertEquals(9_000L, totalAfterDiscount(10_000, 1_000, "Diskon pelanggan"))
        assertThrows(IllegalArgumentException::class.java) { totalAfterDiscount(10_000, 1_000, " ") }
        assertThrows(IllegalArgumentException::class.java) { totalAfterDiscount(10_000, 10_001, "Diskon") }
    }

    @Test
    fun cashSuggestionsExcludeExactAndSmallerDenominations() {
        assertEquals(listOf(50_000L, 100_000L), cashSuggestions(24_000))
        assertEquals(listOf(50_000L, 100_000L), cashSuggestions(20_000))
        assertEquals(emptyList<Long>(), cashSuggestions(100_000))
    }

    @Test
    fun rupiahInputGroupsDigitsWithoutChangingTheirValue() {
        assertEquals("", groupedRupiahDigits(""))
        assertEquals("500", groupedRupiahDigits("500"))
        assertEquals("100.000", groupedRupiahDigits("100000"))
        assertEquals("9.223.372.036.854.775.807", groupedRupiahDigits(Long.MAX_VALUE.toString()))
    }

    @Test
    fun pastedRupiahNeverSilentlyDropsDecimalsOrOverflow() {
        assertEquals("100000", rupiahInputDigits("Rp 100.000"))
        assertEquals("", rupiahInputDigits(""))
        assertNull(rupiahInputDigits("Rp1.000,50"))
        assertNull(rupiahInputDigits("-10000"))
        assertNull(rupiahInputDigits("9223372036854775808"))
    }
}
