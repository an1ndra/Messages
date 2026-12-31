package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeDetectorTest {

    private fun found(body: String): List<String> =
        CodeDetector.findRanges(body).map { body.substring(it) }

    @Test
    fun trackingNumbersAreCodes() {
        assertEquals(listOf("1Z999AA10123456784"), found("Tracking 1Z999AA10123456784 shipped"))
        assertEquals(listOf("9400 1000 0000 0000"), found("Ref 9400 1000 0000 0000 thanks"))
    }

    @Test
    fun plainWordsAndShortNumbersAreNotCodes() {
        assertTrue(found("Covid19 cases rose in 2026").isEmpty())
        assertTrue(found("Call me at noon").isEmpty())
        assertTrue(found("Order 42 arrived").isEmpty())
    }

    @Test
    fun datesAndAmountsAreNotCodes() {
        assertTrue(found("Delivery on 2026-12-25 or 25-12-2026").isEmpty())
        assertTrue(found("Total ₹12,499 paid").isEmpty())
    }

    @Test
    fun alnumReferenceWithEnoughDigits() {
        assertEquals(listOf("AB12CD3487"), found("Booking AB12CD3487 confirmed"))
    }

    @Test
    fun emptyShortAndDigitlessBodiesAreIgnored() {
        assertTrue(found("").isEmpty())
        assertTrue(found("12345").isEmpty())
        assertTrue(found("ABCDEF").isEmpty())
        assertTrue(found("Order 42").isEmpty())
    }
}
