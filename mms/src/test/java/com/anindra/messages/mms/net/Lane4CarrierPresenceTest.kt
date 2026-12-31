package com.anindra.messages.mms.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L4-11: image dimension caps are reported by key *presence* in the
 * platform layer, not by comparing values against the AOSP baseline. A
 * carrier declaring exactly 640x480 has declared it; a carrier declaring
 * nothing has not, whatever the defaults layer answers.
 */
class Lane4CarrierPresenceTest {

    private val appDefaults = MapCarrierValues(emptyMap())

    private fun dims(width: Int?, height: Int?): MapCarrierValues {
        val values = mutableMapOf<String, Any>()
        if (width != null) values[CarrierProfile.KEY_MAX_IMAGE_WIDTH] = width
        if (height != null) values[CarrierProfile.KEY_MAX_IMAGE_HEIGHT] = height
        return MapCarrierValues(values)
    }

    @Test
    fun aDeclaredBaselineCapIsReported() {
        val profile = CarrierProfile(appDefaults, dims(640, 480))
        assertTrue(profile.imageLimitsReported())
        assertEquals(640, profile.maxImageWidth())
        assertEquals(480, profile.maxImageHeight())
    }

    @Test
    fun anAbsentCapIsNotReportedEvenWithDefaultsBehindIt() {
        val withRichDefaults = MapCarrierValues(
            mapOf(
                CarrierProfile.KEY_MAX_IMAGE_WIDTH to 1_080,
                CarrierProfile.KEY_MAX_IMAGE_HEIGHT to 1_080,
            )
        )
        assertFalse(CarrierProfile(withRichDefaults, dims(null, null)).imageLimitsReported())
        assertFalse(CarrierProfile(withRichDefaults, null).imageLimitsReported())
    }

    @Test
    fun halfADeclarationAndADeclaredZeroAreNotCaps() {
        assertFalse(CarrierProfile(appDefaults, dims(1_080, null)).imageLimitsReported())
        assertFalse(CarrierProfile(appDefaults, dims(null, 1_080)).imageLimitsReported())
        assertFalse(CarrierProfile(appDefaults, dims(1_080, 0)).imageLimitsReported())
    }

    @Test
    fun containsKeyIsPresenceInTheMap() {
        val values = dims(640, null)
        assertTrue(values.containsKey(CarrierProfile.KEY_MAX_IMAGE_WIDTH))
        assertFalse(values.containsKey(CarrierProfile.KEY_MAX_IMAGE_HEIGHT))
    }

    @Test
    fun aNullBundleContainsNothing() {
        val values = PersistableBundleCarrierValues(null)
        assertFalse(values.containsKey(CarrierProfile.KEY_MAX_IMAGE_WIDTH))
        assertEquals(0, values.integer(CarrierProfile.KEY_MAX_IMAGE_WIDTH, 0))
    }
}
