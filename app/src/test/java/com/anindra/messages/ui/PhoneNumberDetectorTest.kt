package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNumberDetectorTest {

    // Stand-in for libphonenumber via PhoneNumberUtils.formatNumberToE164:
    // a plausible national/international number, nothing else.
    private val validator: (String) -> Boolean = { candidate ->
        val digits = candidate.filter { it.isDigit() }
        digits.length in 10..15
    }

    private fun found(body: String): List<String> =
        PhoneNumberDetector.findRanges(body, validator).map { body.substring(it) }

    @Test
    fun internationalWithPlus() {
        assertEquals(listOf("+967 771 234 567"), found("Call me on +967 771 234 567 tomorrow"))
    }

    @Test
    fun parenthesisedAreaCode() {
        assertEquals(listOf("(555) 123-4567"), found("Ring (555) 123-4567 please"))
    }

    @Test
    fun groupedNationalNumber() {
        assertEquals(listOf("555-123-4567"), found("My number is 555-123-4567."))
    }

    @Test
    fun datesTimesAndAmountsAreNotPhones() {
        assertTrue(found("Meeting on 12/05/2026 at 10:30").isEmpty())
        assertTrue(found("Paid ₹1,299.00 today").isEmpty())
        assertTrue(found("It costs 250.50 dollars").isEmpty())
    }

    @Test
    fun cardsAndShortCodesAreNotPhones() {
        assertTrue(found("Card 4111 1111 1111 1111 expires soon").isEmpty())
        assertTrue(found("Your OTP is 482916").isEmpty())
        assertTrue(found("Dial 12345 for help").isEmpty())
    }

    @Test
    fun trackingStyleStringsAreNotPhones() {
        assertTrue(found("Tracking 1Z999AA10123456784 shipped").isEmpty())
    }

    @Test
    fun extensionStaysInRange() {
        assertEquals(listOf("+1 555 123 4567 ext 89"), found("Call +1 555 123 4567 ext 89"))
    }
}
