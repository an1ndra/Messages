package com.anindra.messages.ui

import com.anindra.messages.crash.CrashAppInfo
import com.anindra.messages.crash.CrashDeviceInfo
import com.anindra.messages.crash.CrashReportFormatter
import com.anindra.messages.sms.MmsTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 1 (no-internet integrity): the texts the app hands to a browser, a
 * crash dialog or Diagnostics must not carry a raw number or fetch URL, even
 * when one arrived inside a throwable message or a provider row.
 */
class Lane1DiagnosticsScrubTest {

    @Test
    fun mmsTraceScrubsNumbersAndFetchUrls() {
        val scrubbed = MmsTrace.scrubbed(
            "MMS download requested for row from http://mmsc.test/mms?id=secret (attempt 1)"
        )
        assertTrue(scrubbed.contains("http://mmsc.test/***"))
        assertFalse(scrubbed.contains("secret"))
        assertEquals(
            "+***0000",
            MmsTrace.scrubbed("sent to +15551230000 failed").substringAfter("sent to ").substringBefore(" ")
        )
    }

    @Test
    fun theIssueBodyScrubsNumbersAndUrlsButLeavesCleanReportsWhole() {
        val dirty = "Messages diagnostics report\nto=+15551230000/TYPE=PLMN\n" +
            "location=http://mmsc.test/mms?id=secret"
        val body = diagnosticsForIssue(dirty, limit = 4096)
        assertFalse(body.contains("5551230000"))
        assertFalse(body.contains("secret"))
        assertTrue(body.contains("+***0000/TYPE=PLMN"))
        assertTrue(body.contains("http://mmsc.test/***"))

        val clean = "Messages diagnostics report\n--- App ---\nVersion: 1.0.31 (34)"
        assertEquals(clean, diagnosticsForIssue(clean, limit = 4096))
    }

    @Test
    fun aCrashReportScrubsTheThrowableMessageAndStack() {
        val device = CrashDeviceInfo(31, "Pixel 5", "Google", "google", "google/redfin:12/1")
        val text = CrashReportFormatter.format(
            RuntimeException("fetch http://mmsc.test/mms?id=secret for +15551230000 failed"),
            device,
            CrashAppInfo("1.0.31", 34L),
            0L,
        )
        assertTrue(text.contains("java.lang.RuntimeException"))
        assertTrue(text.contains("http://mmsc.test/***"))
        assertTrue(text.contains("+***0000"))
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("5551230000"))
    }

    @Test
    fun aCrashReportStillCarriesAnOrdinaryMessage() {
        val device = CrashDeviceInfo(31, "Pixel 5", "Google", "google", "google/redfin:12/1")
        val text = CrashReportFormatter.format(
            IllegalStateException("kaboom"),
            device,
            CrashAppInfo("1.0.31", 34L),
            0L,
        )
        assertTrue(text.contains("kaboom"))
    }
}
