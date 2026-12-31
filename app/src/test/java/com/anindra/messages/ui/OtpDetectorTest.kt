package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OtpDetectorTest {

    private fun picked(body: String) = OtpDetector.findRanges(body).map { body.substring(it) }

    @Test
    fun keywordBeforeDigits() {
        assertEquals(listOf("482913"), picked("Your OTP is 482913"))
        assertEquals(listOf("443322"), picked("Your code: 443322."))
        assertEquals(listOf("4829"), picked("PIN: 4829"))
    }

    @Test
    fun keywordAfterDigits() {
        assertEquals(listOf("482913"), picked("482913 is your verification code"))
        assertEquals(listOf("752913"), picked("G-752913 is your Google verification code"))
        assertEquals(listOf("1122"), picked("1122 is your PIN"))
    }

    @Test
    fun aCodeBeforeAConnectorWordIsPicked() {
        // Banks write "Use 1234 to verify ...": the code comes first and the
        // keyword a couple of words later, which the "is/:" forms miss.
        assertEquals(listOf("1234"), picked("Use 1234 to verify your mobile number on HDFC Bank."))
        assertEquals(listOf("556677"), picked("Enter 556677 to verify the login."))
    }

    @Test
    fun ordinaryNumbersNearWordsAreNotCodes() {
        assertEquals(emptyList<String>(), picked("Your order 482913 has shipped"))
        assertEquals(emptyList<String>(), picked("Call me on 5550100 tomorrow"))
    }

    @Test
    fun groupedDigitsWithKeyword() {
        assertEquals(listOf("482 913"), picked("OTP: 482 913"))
        assertEquals(listOf("4433-2211"), picked("Your passcode 4433-2211 expires soon"))
    }

    @Test
    fun bareSixDigitsNeedsStrongKeyword() {
        assertEquals(listOf("482913"), picked("HDFC Bank: OTP for tx of Rs.2500 is 482913."))
        assertEquals(listOf("112233"), picked("Use 112233 to verify your login"))
    }

    @Test
    fun nonOtpNumbersIgnored() {
        assertEquals(emptyList<String>(), picked("Paid ₹12500 to merchant"))
        assertEquals(emptyList<String>(), picked("Order 48291 shipped"))
        assertEquals(emptyList<String>(), picked("Meeting at 1430 hrs"))
        assertEquals(emptyList<String>(), picked("Balance 2500 due Friday"))
        assertEquals(emptyList<String>(), picked("Copyright 2024 code review"))
    }

    @Test
    fun currencyGuardSuppressesMoneyNearKeyword() {
        assertEquals(emptyList<String>(), picked("Refund code ₹4500 processed"))
    }

    @Test
    fun multipleOtpsAllFound() {
        assertEquals(listOf("111222", "333444"), picked("OTP 111222 backup code 333444"))
    }

    @Test
    fun yearKeptWhenDirectlyAfterKeyword() {
        assertEquals(listOf("2024"), picked("Enter PIN 2024 to confirm"))
    }

    @Test
    fun googlePrefixedCodeCopiesDigitsOnly() {
        val google = "G-12345 is your Google verification code"
        assertEquals(listOf("12345"), picked(google))
        assertEquals("12345", OtpTapCopy.codeAt(google, google.indexOf("12345") + 1))
        assertEquals(listOf("12345"), picked("Your Google verification code is G-12345."))
        assertEquals(listOf("752913"), picked("G-752913 is your Google verification code"))
    }

    @Test
    fun gstAlphanumericOtpIsDetected() {
        val body = "Dear Applicant, OTP for authentication using EVC is 341E9E. " +
            "OTP will expire in 10 minutes. On expiry of time, please regenerate the OTP. GSTN"
        assertEquals(listOf("341E9E"), picked(body))
        assertEquals(listOf("AB3D9F"), picked("Your verification code is AB3D9F"))
        assertEquals(listOf("341E9E"), picked("341E9E is your OTP"))
    }

    @Test
    fun keywordlessBodiesSkipDetectionAndRepeatedCallsAgree() {
        val ordinary = "Tracking 1Z999AA10123456784 shipped on 28-12-2026"
        assertEquals(emptyList<String>(), picked(ordinary))
        assertEquals(OtpDetector.findRanges(ordinary), OtpDetector.findRanges(ordinary))
        assertEquals(listOf("482913"), picked("Your OTP is 482913"))
    }
}
