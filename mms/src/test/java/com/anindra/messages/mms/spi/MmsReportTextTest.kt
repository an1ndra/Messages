package com.anindra.messages.mms.spi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What Diagnostics and logcat are allowed to say about people and servers.
 *
 * The report is pasted into public issues, so a number or the URL that fetches
 * one message cannot be in it — but the line is there to diagnose a wrongly
 * addressed submission and a carrier's MMSC, so masking has to keep enough to
 * answer both. These pin the line between the two.
 */
class MmsReportTextTest {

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
    fun aSenderWithNoDigitsCannotBeReadBack() {
        assertEquals("***", MmsReportText.maskedAddress("Vodafone"))
        assertEquals("***/TYPE=PLMN", MmsReportText.maskedAddress("Vodafone/TYPE=PLMN"))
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
            MmsReportText.maskedContentLocation("http://mmsc.test/mms?x=1")
        )
        assertEquals(
            "https://mmsc.att.net:8443/***",
            MmsReportText.maskedContentLocation("https://mmsc.att.net:8443/servlets/mms?id=abc")
        )
        assertEquals(
            "http://mmsc.test/***",
            MmsReportText.maskedContentLocation("http://mmsc.test/mms#frag")
        )
    }

    @Test
    fun anEndpointWithNothingToDropIsLeftWhole() {
        assertEquals("http://mmsc.test", MmsReportText.maskedContentLocation("http://mmsc.test"))
    }

    @Test
    fun identifiersInsideThePduAreNotNetworkAddresses() {
        assertEquals("smil.xml", MmsReportText.maskedContentLocation("smil.xml"))
        assertEquals("cid:image", MmsReportText.maskedContentLocation("cid:image"))
        assertEquals("-", MmsReportText.maskedContentLocation(null))
        assertEquals("-", MmsReportText.maskedContentLocation("  "))
    }

    @Test
    fun anUnparseableUrlIsDroppedRatherThanGuessedAt() {
        assertEquals("***", MmsReportText.maskedContentLocation("http://"))
        assertEquals("***", MmsReportText.maskedContentLocation("http:///nohost"))
    }

    @Test
    fun aRecipientListIsMaskedEntryByEntry() {
        assertEquals(
            "+***0000/TYPE=PLMN,+***8888/TYPE=PLMN",
            MmsReportText.maskedRecipients("+15551230000/TYPE=PLMN,+15559998888/TYPE=PLMN")
        )
    }

    @Test
    fun theMaskedTextCarriesNoneOfTheOriginal() {
        val masked = MmsReportText.maskedAddress("+94723889854/TYPE=PLMN")
        assertFalse(masked.contains("94723889854"))
        assertTrue(masked.startsWith("+"))
        assertTrue(masked.endsWith("9854/TYPE=PLMN"))
    }
}
