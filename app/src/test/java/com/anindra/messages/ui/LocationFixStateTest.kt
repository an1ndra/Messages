package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the location dialog believes about a fix.
 *
 * A location is only worth sending if the reader can find the door, so the
 * accuracy is a first-class value here rather than something the dialog hopes
 * about. These pin the threshold, the wording and the "keep the old fix while
 * asking again" rule.
 */
class LocationFixStateTest {

    private fun fix(accuracy: Float) = LocationFix(12.9716, 77.5946, accuracy)

    @Test
    fun aFixTheCarrierCallsTightEnoughIsPrecise() {
        assertTrue(LocationFixRules.isPrecise(fix(5f)))
        assertTrue("exactly at the threshold counts", LocationFixRules.isPrecise(fix(20f)))
    }

    @Test
    fun aCoarseFixIsNotPrecise() {
        assertFalse(LocationFixRules.isPrecise(fix(21f)))
        assertFalse(LocationFixRules.isPrecise(fix(1_400f)))
    }

    @Test
    fun aProviderThatReportsNoAccuracyIsNotTrustedAsPerfect() {
        assertFalse(LocationFixRules.isPrecise(fix(0f)))
        assertFalse(LocationFixRules.isPrecise(fix(-1f)))
    }

    @Test
    fun accuracyReadsAsADistanceNotANumber() {
        assertEquals("8 m", LocationFixRules.accuracyLabel(8.4f))
        assertEquals("120 m", LocationFixRules.accuracyLabel(119.6f))
        assertEquals("1.4 km", LocationFixRules.accuracyLabel(1_400f))
        assertEquals("—", LocationFixRules.accuracyLabel(0f))
    }

    @Test
    fun coordinatesKeepSixDecimalsWhateverTheLocale() {
        assertEquals("12.971600", LocationFixRules.formatCoordinate(12.9716))
        assertEquals("-0.000000", LocationFixRules.formatCoordinate(-0.0000001))
    }

    @Test
    fun areloadKeepsTheFixOnScreen() {
        val previous = fix(12f)
        assertEquals(previous, LocationFixRules.fixOf(LocationFixState.Locating(previous)))
        assertEquals(previous, LocationFixRules.fixOf(LocationFixState.Ready(previous)))
        assertNull(LocationFixRules.fixOf(LocationFixState.Locating(null)))
        assertNull(LocationFixRules.fixOf(LocationFixState.Failed))
        assertNull(LocationFixRules.fixOf(LocationFixState.Idle))
    }
}
