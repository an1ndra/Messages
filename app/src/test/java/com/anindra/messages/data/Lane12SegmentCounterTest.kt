package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L12-04: GSM-7 septets (extension characters cost two), the UCS-2 switch
 * on the first character outside the GSM alphabet, and concatenated
 * segment sizes once the header is paid for.
 */
class Lane12SegmentCounterTest {

    @Test
    fun emptyTextIsZeroSegments() {
        val info = SegmentCounter.analyze("")
        assertEquals(SmsEncoding.GSM7, info.encoding)
        assertEquals(0, info.units)
        assertEquals(0, info.segments)
        assertEquals(SegmentCounter.GSM7_SINGLE, info.remainingInSegment)
    }

    @Test
    fun shortAsciiIsOneGsmSegment() {
        val info = SegmentCounter.analyze("Hello")
        assertEquals(SmsEncoding.GSM7, info.encoding)
        assertEquals(5, info.units)
        assertEquals(1, info.segments)
        assertEquals(155, info.remainingInSegment)
    }

    @Test
    fun gsmSingleSegmentBoundary() {
        val atLimit = SegmentCounter.analyze("a".repeat(160))
        assertEquals(1, atLimit.segments)
        assertEquals(0, atLimit.remainingInSegment)

        val over = SegmentCounter.analyze("a".repeat(161))
        assertEquals(2, over.segments)
        assertEquals(SegmentCounter.GSM7_CONCAT, over.perSegmentLimit)
        assertEquals(SegmentCounter.GSM7_CONCAT - 8, over.remainingInSegment)
    }

    @Test
    fun extensionCharactersCostTwoSeptets() {
        assertEquals(160, SegmentCounter.gsmSeptets("{".repeat(80)))
        assertEquals(1, SegmentCounter.analyze("{".repeat(80)).segments)
        val over = SegmentCounter.analyze("€".repeat(81))
        assertEquals(162, over.units)
        assertEquals(2, over.segments)
    }

    @Test
    fun accentedLatinStaysGsm7() {
        assertTrue(SegmentCounter.isGsm7("héllo, Çava? ÄÖÜ ß"))
        assertEquals(SmsEncoding.GSM7, SegmentCounter.encodingFor("héllo"))
    }

    @Test
    fun aCharacterOutsideGsmSwitchesToUcs2() {
        assertFalse(SegmentCounter.isGsm7("✓"))
        assertNull(SegmentCounter.gsmSeptets("✓"))
        assertEquals(SmsEncoding.UCS2, SegmentCounter.encodingFor("✓"))
        assertEquals(SmsEncoding.UCS2, SegmentCounter.encodingFor("abc✓def"))
    }

    @Test
    fun ucs2BoundariesCountCodeUnits() {
        val atLimit = SegmentCounter.analyze("こ".repeat(70))
        assertEquals(SmsEncoding.UCS2, atLimit.encoding)
        assertEquals(1, atLimit.segments)
        assertEquals(0, atLimit.remainingInSegment)

        val over = SegmentCounter.analyze("こ".repeat(71))
        assertEquals(2, over.segments)
        assertEquals(SegmentCounter.UCS2_CONCAT, over.perSegmentLimit)
        assertEquals(SegmentCounter.UCS2_CONCAT - 4, over.remainingInSegment)
    }

    @Test
    fun anEmojiCountsAsTwoUcs2Units() {
        val info = SegmentCounter.analyze("😀")
        assertEquals(SmsEncoding.UCS2, info.encoding)
        assertEquals(2, info.units)
        assertEquals(SegmentCounter.UCS2_SINGLE - 2, info.remainingInSegment)
    }

    @Test
    fun exactConcatFillLeavesAFullSegment() {
        // The generic full-segment case, spelled with the helper below.
        assertSegmentFill(153 + 153, 2, 153)
        assertSegmentFill(67 + 67, 2, 67, ucs2 = true)
    }

    private fun assertSegmentFill(units: Int, segments: Int, remaining: Int, ucs2: Boolean = false) {
        val text = if (ucs2) "こ".repeat(units) else "a".repeat(units)
        val info = SegmentCounter.analyze(text)
        assertEquals(segments, info.segments)
        assertEquals(remaining, info.remainingInSegment)
    }
}
