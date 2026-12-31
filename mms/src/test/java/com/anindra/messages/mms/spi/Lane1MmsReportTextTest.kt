package com.anindra.messages.mms.spi

import com.anindra.messages.mms.debug.LogcatMmsDiagnostics
import com.anindra.messages.mms.debug.MmsDebugRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 1 (no-internet integrity): what Diagnostics and logcat may say about
 * numbers and fetch URLs. Ports the masking contract from Develop (4e058801)
 * and pins the recorder-boundary scrub for free-text lines.
 */
class Lane1MmsReportTextTest {

    @Test
    fun anAddressKeepsItsCountryMarkerAndLastDigits() {
        assertEquals("+***0000/TYPE=PLMN", MmsReportText.maskedAddress("+15551230000/TYPE=PLMN"))
        assertEquals("+***0000", MmsReportText.maskedAddress("+15551230000"))
        assertEquals("***4567", MmsReportText.maskedAddress("1234567"))
    }

    @Test
    fun aShortcodeLosesAllButTwoDigits() {
        assertEquals("+***55", MmsReportText.maskedAddress("+1555"))
        assertEquals("***34", MmsReportText.maskedAddress("1234"))
    }

    @Test
    fun theInsertAddressTokenIsNotAPerson() {
        assertEquals(
            SendPduFacts.INSERT_ADDRESS_TOKEN,
            MmsReportText.maskedAddress(SendPduFacts.INSERT_ADDRESS_TOKEN)
        )
    }

    @Test
    fun aFetchUrlKeepsItsHostAndLosesWhatNamesTheMessage() {
        assertEquals(
            "http://mmsc.test/***",
            MmsReportText.maskedContentLocation("http://mmsc.test/mms?x=secret")
        )
        assertEquals(
            "https://mmsc.att.net:8443/***",
            MmsReportText.maskedContentLocation("https://mmsc.att.net:8443/servlets/mms?id=abc")
        )
        assertEquals("-", MmsReportText.maskedContentLocation(null))
        assertEquals("smil.xml", MmsReportText.maskedContentLocation("smil.xml"))
    }

    @Test
    fun sendPduFieldsAreMaskedAtTheFactsBoundary() {
        val facts = SendPduFacts(
            pduSize = 1185,
            from = SendPduFacts.INSERT_ADDRESS_TOKEN,
            recipients = listOf("+15551230000/TYPE=PLMN"),
            parts = listOf(
                SendPduPart(
                    contentType = "application/smil",
                    name = "smil.xml",
                    contentId = "smil.xml",
                    contentLocation = "http://mmsc.test/mms?x=secret",
                    bytes = 100,
                )
            ),
            headerCodes = listOf(0x8C, 0x98),
            declaredMessageSize = null,
        )
        val fields = facts.fields()
        assertEquals("+***0000/TYPE=PLMN", fields["to"])
        assertFalse(fields.toString().contains("5551230000"))
        assertFalse(fields.toString().contains("secret"))
        assertTrue(fields.getValue("parts").contains("cl=http://mmsc.test/***"))
    }

    @Test
    fun freeTextScrubMasksNumbersAndUrlsAndIsIdempotent() {
        val line = "MMS download requested for row from http://mmsc.test/mms?id=secret " +
            "to +15551230000/TYPE=PLMN (attempt 1)"
        val scrubbed = MmsReportText.scrubbed(line)
        assertTrue(scrubbed.contains("http://mmsc.test/***"))
        assertTrue(scrubbed.contains("+***0000/TYPE=PLMN"))
        assertFalse(scrubbed.contains("secret"))
        assertFalse(scrubbed.contains("555123"))
        assertEquals(scrubbed, MmsReportText.scrubbed(scrubbed))
    }

    @Test
    fun theLogcatMirrorRecordsOnlyMaskedLocations() {
        val recorder = MmsDebugRecorder()
        val subject = LogcatMmsDiagnostics(recorder)
        subject.apnResolved(1, "http://mmsc.test/mmsc?token=secret", null)
        subject.downloadRequested(42, "http://mmsc.test/mms?x=secret", 2)
        subject.noted("MmsDownload", "i", "fetching http://mmsc.test/a?id=secret for +15551230000")
        val text = recorder.snapshot().joinToString("\n") { it.toString() }
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("5551230000"))
        assertTrue(text.contains("mmsc=http://mmsc.test/***"))
        assertTrue(text.contains("location=http://mmsc.test/***"))
    }
}
