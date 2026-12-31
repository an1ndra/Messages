package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behaviour guard for the Lane 9 null-safety pass over [OtpDetector]: every
 * regex-group access that used to force-unwrap now skips the candidate when
 * the group is absent, so detection results must be unchanged and degenerate
 * inputs must return empty instead of throwing.
 */
class Lane9OtpDetectorTest {

    private fun picked(body: String) = OtpDetector.findRanges(body).map { body.substring(it) }

    @Test
    fun emptyBodyReturnsNoRanges() {
        assertEquals(emptyList<IntRange>(), OtpDetector.findRanges(""))
    }

    @Test
    fun keywordWithoutDigitsReturnsNoRanges() {
        assertEquals(emptyList<String>(), picked("Your OTP is on its way"))
        assertEquals(emptyList<String>(), picked("verification code"))
    }

    @Test
    fun digitsWithoutKeywordReturnNoRanges() {
        assertEquals(emptyList<String>(), picked("Order 482913 shipped today"))
        assertEquals(emptyList<String>(), picked("Call me on 5550100 tomorrow"))
    }

    @Test
    fun strongKeywordBeforeStillDetected() {
        assertEquals(listOf("482913"), picked("Your OTP is 482913"))
    }

    @Test
    fun strongKeywordAfterStillDetected() {
        assertEquals(listOf("482913"), picked("482913 is your verification code"))
    }

    @Test
    fun codeBeforeVerifyWordStillDetected() {
        assertEquals(
            listOf("1234"),
            picked("Use 1234 to verify your mobile number on HDFC Bank.")
        )
    }

    @Test
    fun weakKeywordAfterWithConnectorStillDetected() {
        assertEquals(listOf("1122"), picked("1122 is your PIN"))
    }

    @Test
    fun weakKeywordTightStillDetected() {
        assertEquals(listOf("4829"), picked("PIN: 4829"))
    }

    @Test
    fun groupedDigitsWithStrongKeywordStillDetected() {
        assertEquals(listOf("482 913"), picked("OTP: 482 913"))
    }

    @Test
    fun rangesStayWithinBody() {
        val bodies = listOf(
            "Your OTP is 482913",
            "Use 1234 to verify your mobile number",
            "1122 is your PIN",
            "no code here at all"
        )
        for (body in bodies) {
            for (range in OtpDetector.findRanges(body)) {
                assertTrue(range.first >= 0)
                assertTrue(range.last < body.length)
                assertTrue(body.substring(range).isNotEmpty())
            }
        }
    }
}
