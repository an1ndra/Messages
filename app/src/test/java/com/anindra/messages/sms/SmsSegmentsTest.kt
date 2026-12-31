package com.anindra.messages.sms

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsSegmentsTest {

    @Test
    fun anEmptyDraftIsOneEmptyGsmSegment() {
        val count = SmsSegments.count("")
        assertEquals(1, count.segments)
        assertEquals(SmsSegments.GSM_SINGLE, count.remaining)
        assertTrue(count.gsm7Bit)
        assertFalse(SmsSegments.shouldShow(count))
    }

    @Test
    fun aGsmTextFills160Then153PerSegment() {
        assertEquals(1, SmsSegments.count("a".repeat(160)).segments)
        assertEquals(0, SmsSegments.count("a".repeat(160)).remaining)
        assertEquals(2, SmsSegments.count("a".repeat(161)).segments)
        assertEquals(152, SmsSegments.count("a".repeat(161)).remaining)
        assertEquals(2, SmsSegments.count("a".repeat(313)).segments)
        assertEquals(3, SmsSegments.count("a".repeat(314)).segments)
        assertEquals(152, SmsSegments.count("a".repeat(314)).remaining)
    }

    @Test
    fun gsmExtensionCharactersCostTwoSeptets() {
        assertEquals(160, SmsSegments.count("€".repeat(80)).units)
        assertEquals(1, SmsSegments.count("€".repeat(80)).segments)
        assertEquals(2, SmsSegments.count("a".repeat(159) + "€").segments)
        assertEquals(1, SmsSegments.count("a".repeat(158) + "{").segments)
        assertEquals(2, SmsSegments.count("a".repeat(159) + "{").segments)
    }

    @Test
    fun accentedLatinStaysGsm() {
        val count = SmsSegments.count("é".repeat(160))
        assertTrue(count.gsm7Bit)
        assertEquals(1, count.segments)
    }

    @Test
    fun oneNonGsmCharacterPushesTheWholeTextToUcs2() {
        val emoji = SmsSegments.count("😀".repeat(35))
        assertFalse(emoji.gsm7Bit)
        assertEquals(70, emoji.units)
        assertEquals(1, emoji.segments)
        assertEquals(0, emoji.remaining)

        val mixed = SmsSegments.count("a".repeat(100) + "☃")
        assertFalse(mixed.gsm7Bit)
        assertEquals(101, mixed.units)
        assertEquals(2, mixed.segments)
    }

    @Test
    fun ucs2Fills70Then67PerSegment() {
        assertEquals(1, SmsSegments.count("ع".repeat(70)).segments)
        val two = SmsSegments.count("ع".repeat(71))
        assertEquals(2, two.segments)
        assertEquals(66, two.remaining)
        assertEquals(3, SmsSegments.count("ع".repeat(138)).segments)
    }

    @Test
    fun theCountAppearsOnlyNearALimitOrPastOneSegment() {
        assertFalse(SmsSegments.shouldShow(SmsSegments.count("a".repeat(149))))
        assertTrue(SmsSegments.shouldShow(SmsSegments.count("a".repeat(150))))
        assertTrue(SmsSegments.shouldShow(SmsSegments.count("a".repeat(161))))
        assertTrue(SmsSegments.shouldShow(SmsSegments.count("ع".repeat(65))))
        assertFalse(SmsSegments.shouldShow(SmsSegments.count("ع".repeat(54))))
    }

    @Test
    fun yemenMobileUsesItsShorterContinuationSegments() {
        assertEquals(1, SmsSegments.count("a".repeat(160), "42111", "ye").segments)
        val two = SmsSegments.count("a".repeat(161), "42111", "ye")
        assertEquals(2, two.segments)
        assertEquals(145, two.remaining)
        assertEquals(2, SmsSegments.count("a".repeat(306), "42111", "YE").segments)
        assertEquals(3, SmsSegments.count("a".repeat(307), "42111", "ye").segments)
        assertEquals(144, SmsSegments.count("a".repeat(308), "42111", "ye").remaining)

        val arabicTwo = SmsSegments.count("ع".repeat(71), "42111", "ye")
        assertEquals(2, arabicTwo.segments)
        assertEquals(63, arabicTwo.remaining)
        assertEquals(2, SmsSegments.count("ع".repeat(134), "42111", "ye").segments)
        assertEquals(3, SmsSegments.count("ع".repeat(135), "42111", "ye").segments)

        // Other providers, and the same PLMN in another country, keep 153/67.
        assertEquals(152, SmsSegments.count("a".repeat(161), "23415", "gb").remaining)
        assertEquals(66, SmsSegments.count("ع".repeat(71), "23415", "gb").remaining)
        assertEquals(152, SmsSegments.count("a".repeat(161), "42111", "gb").remaining)
        assertEquals(152, SmsSegments.count("a".repeat(161)).remaining)
    }

    @Test
    fun theCountIsScopedToTheRequestedProviderAndCountry() {
        // #646: the reporter's Vodafone UK SIM reports 23415/gb.
        assertTrue(SmsSegments.countEnabledFor("23415", "gb"))
        assertTrue(SmsSegments.countEnabledFor("23415", "GB"))
        // #685/#769: Yemen Mobile reports 42111/ye (+967).
        assertTrue(SmsSegments.countEnabledFor("42111", "ye"))
        assertTrue(SmsSegments.countEnabledFor("42111", "YE"))
        // The same PLMN code in another country is not this product.
        assertFalse(SmsSegments.countEnabledFor("23415", "de"))
        assertFalse(SmsSegments.countEnabledFor("42111", "gb"))
        assertFalse(SmsSegments.countEnabledFor("23415", "ye"))
        // Vodafone under its codes elsewhere, and other UK/Yemen providers.
        assertFalse(SmsSegments.countEnabledFor("26202", "de"))
        assertFalse(SmsSegments.countEnabledFor("26202", "gb"))
        assertFalse(SmsSegments.countEnabledFor("23410", "gb"))
        assertFalse(SmsSegments.countEnabledFor("42110", "ye"))
        assertFalse(SmsSegments.countEnabledFor("310260", "us"))
        assertFalse(SmsSegments.countEnabledFor(null, "gb"))
        assertFalse(SmsSegments.countEnabledFor("23415", null))
        assertFalse(SmsSegments.countEnabledFor("42111", null))
        assertFalse(SmsSegments.countEnabledFor(null, "ye"))
        assertFalse(SmsSegments.countEnabledFor(null, null))
    }

    @Test
    fun theComposerWiresTheCountToSingleRecipientTextOnly() {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { it.isDirectory }
            ?: error("app/src/main not found")
        val chat = File(app, "java/com/anindra/messages/ui/ChatScreen.kt").readText()
        assertTrue(
            chat.contains("showSmsSegmentCount = !isGroupConversation &&") &&
                chat.contains("SmsSegments.countEnabledFor(")
        )
        assertTrue(
            "the composer reads the selected SIM's provider limits",
            Regex("""SmsSegments\.count\(\s*draft,\s*segmentMccMnc,\s*segmentCountryIso\s*\)""")
                .containsMatchIn(chat)
        )
        assertTrue(chat.contains("segmentMccMnc = selectedSim?.mccMnc"))
        assertTrue(chat.contains("segmentCountryIso = selectedSim?.countryIso"))
        assertTrue(chat.contains("R.string.chat_segment_count_desc"))
        assertTrue(
            "the count sits above the pill, aligned with its left edge",
            chat.contains(".padding(start = 12.dp, top = 8.dp, end = 12.dp)")
        )
        assertTrue(
            "with no trailing button the draft also stops past the round edge",
            chat.contains("Spacer(Modifier.width(if (hasTrailingButton) 8.dp else 28.dp))")
        )
    }

    @Test
    fun yemenMobileShowsTheComposerCountThroughTheSelectedSim() {
        val count = SmsSegments.count("a".repeat(155))
        assertTrue(SmsSegments.shouldShow(count))
        assertEquals(1, count.segments)
        assertEquals(5, count.remaining)

        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { it.isDirectory }
            ?: error("app/src/main not found")
        val chat = File(app, "java/com/anindra/messages/ui/ChatScreen.kt").readText()
        assertTrue(
            "the composer gate must read the selected SIM's PLMN and country",
            Regex("""SmsSegments\.countEnabledFor\(\s*selectedSim\?\.mccMnc,\s*selectedSim\?\.countryIso\s*\)""")
                .containsMatchIn(chat)
        )
        assertTrue(chat.contains("R.string.chat_segment_count_desc"))
    }
}
