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

    @Test fun extremeAndMalformedValuesDoNotReachCart() {
        assertEquals(8333L, lineTotal(quantity("2,5", UnitOfSale.METER), 3333))
        assertEquals(1L, quantity("0,01", UnitOfSale.METER))
        assertEquals(50L, quantity(" 00,50\t", UnitOfSale.METER))
        listOf("1,", ",5", "1.5.2", "٣", "1e3", "1".repeat(40), "0,005").forEach {
            assertThrows(IllegalArgumentException::class.java) { quantity(it, UnitOfSale.METER) }
        }
        assertEquals(Long.MAX_VALUE, lineTotal(100, Long.MAX_VALUE))
        assertThrows(IllegalArgumentException::class.java) { lineTotal(200, Long.MAX_VALUE) }
        assertEquals(0L, averageCost(0, 0, 100, 0))
        assertEquals(1L, averageCost(100, 1, 100, 0))
    }

    @Test fun pinWaitUsesElapsedTimeWithinBootAndAfterRestart() {
        val deadline = pinDeadline(5, 8, 1000)
        assertEquals(29000L, pinWaitMillis(5, deadline, 8, 2000, Long.MAX_VALUE))
        assertEquals(29000L, pinWaitMillis(5, deadline, 8, 2000, 0))
        assertEquals(29900L, pinWaitMillis(5, deadline, 9, 100, 0))
        assertEquals(0L, pinWaitMillis(5, deadline, 9, 40000, 0))
    }

    @Test fun domainLimitsRejectAbsurdValuesBeforeTheyReachTheCart() {
        assertEquals(MAX_RUPIAH, rupiah("1000000000"))
        assertThrows(IllegalArgumentException::class.java) { rupiah("1000000001") }
        assertThrows(IllegalArgumentException::class.java) { rupiah("9000000000000000") }
        assertEquals(MAX_UNITS, quantity("100000", UnitOfSale.METER))
        assertThrows(IllegalArgumentException::class.java) { quantity("100000,01", UnitOfSale.METER) }
        assertThrows(IllegalArgumentException::class.java) { quantity("100001", UnitOfSale.PCS) }
        assertEquals(MAX_RUPIAH * 100_000, lineTotal(MAX_UNITS, MAX_RUPIAH))
    }

    @Test fun repeatedPinAndSequentialPinsAreRejectedForNewPins() {
        listOf("111111", "123456", "654321", "12345", "1234567890123").forEach {
            assertThrows(IllegalArgumentException::class.java) { requireNewPin(it) }
        }
        requireNewPin("275368")
        assertEquals(true, validExistingPin("1234"))
        assertEquals(false, validExistingPin("12345"))
    }

    @Test
    fun pastedRupiahNeverSilentlyDropsDecimalsOrOverflow() {
        assertEquals("100000", rupiahInputDigits("Rp 100.000"))
        assertEquals("", rupiahInputDigits(""))
        assertNull(rupiahInputDigits("Rp1.000,50"))
        assertNull(rupiahInputDigits("-10000"))
        assertNull(rupiahInputDigits("9223372036854775808"))
    }

    @Test fun numpadBuildsRupiahAndMeterQuantitiesWithoutInvalidStates() {
        assertEquals("", appendRupiah("", "0"))
        assertEquals("1000", appendRupiah("1", "000"))
        assertEquals("1", appendRupiah("10", "⌫"))
        assertEquals("1000000000", appendRupiah("1000000", "000"))
        assertEquals("1000000000", appendRupiah("1000000000", "0"))
        assertEquals("0,", appendQuantity("", ",", decimal = true))
        assertEquals("", appendQuantity("", ",", decimal = false))
        assertEquals("2,5", appendQuantity("2,", "5", true))
        assertEquals("2,55", appendQuantity("2,5", "5", true))
        assertEquals("2,55", appendQuantity("2,55", "7", true))
        assertEquals("2,5", appendQuantity("2,5", ",", true))
        assertEquals("25", appendQuantity("2", "5", false))
        assertEquals("999999", appendQuantity("999999", "1", false))
    }

    @Test fun dashboardMathUsesSnapshotCostAndHandlesNoBaseline() {
        fun line(qty: Long, cost: Long) = SaleLine("l", "s", "p", "Kabel", qty, "METER", 5_000, cost, 0)
        assertEquals(7_500L, grossProfit(20_000, listOf(line(250, 3_000), line(100, 5_000))))
        assertEquals(20_000L, grossProfit(20_000, emptyList()))
        assertEquals(null, deltaPercent(100, 0))
        assertEquals(50, deltaPercent(150, 100))
        assertEquals(-25, deltaPercent(75, 100))
        assertEquals(0, deltaPercent(100, 100))
    }

    @Test fun ticketNumbersAreShortUnambiguousAndUnique() {
        val numbers = (1..500).map { newTicketNumber() }.toSet()
        assertEquals(500, numbers.size)
        numbers.forEach {
            assert(Regex("AJT-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}").matches(it)) { it }
        }
    }

    @Test fun recoveryCodesAreReadableAndNormalizeInput() {
        val code = newRecoveryCode()
        assert(Regex("[2-9A-HJKMNP-Z]{4}(-[2-9A-HJKMNP-Z]{4}){2}").matches(code)) { code }
        assertEquals(12, normalizeRecoveryCode(code.lowercase().replace("-", " ")).length)
        assertEquals(false, validRecoveryCode("AAAA-BBBB"))
        assertEquals(true, validRecoveryCode("abcd efgh jkmn"))
        assertEquals(1000, (1..1000).map { newRecoveryCode() }.toSet().size)
    }

    @Test fun receiptCostCheckFlagsZeroAndLargeDeviations() {
        assertEquals(CostCheck.OWNER, receiptCostCheck(10, 500, 0))
        assertEquals(CostCheck.OK, receiptCostCheck(10, 1000, 100))
        assertEquals(CostCheck.OK, receiptCostCheck(0, 1000, 5000))
        assertEquals(CostCheck.OK, receiptCostCheck(10, 1000, 120))
        assertEquals(CostCheck.CONFIRM, receiptCostCheck(10, 1000, 130))
        assertEquals(CostCheck.CONFIRM, receiptCostCheck(10, 1000, 70))
        assertEquals(CostCheck.OWNER, receiptCostCheck(10, 1000, 151))
        assertEquals(CostCheck.OWNER, receiptCostCheck(10, 1000, 49))
        assertEquals(CostCheck.OWNER, receiptCostCheck(1000, 100, 100_000_000))
    }

    @Test
    fun customUnitsFollowTheirDecimalRule() {
        val box = UnitOfSale.custom("box", false)
        val kg = UnitOfSale.custom("kg", true)
        assertEquals(300L, quantity("3", box))
        assertThrows(IllegalArgumentException::class.java) { quantity("1,5", box) }
        assertEquals(125L, quantity("1,25", kg))
        assertEquals(UnitOfSale.PCS, UnitOfSale.of("PCS"))
        assertEquals(kg, UnitOfSale.of("kg", decimal = true))
    }

    @Test
    fun normalizesMasterNamesAndRejectsBuiltInDuplicates() {
        assertEquals("Kabel LAN", normalizeCategory("  Kabel   LAN "))
        assertEquals("roll", normalizeUnitLabel(" roll "))
        assertThrows(IllegalArgumentException::class.java) { normalizeUnitLabel("PCS") }
        assertThrows(IllegalArgumentException::class.java) { normalizeUnitLabel("meter") }
        assertThrows(IllegalArgumentException::class.java) { normalizeUnitLabel("") }
        assertThrows(IllegalArgumentException::class.java) { normalizeCategory("   ") }
    }
}
