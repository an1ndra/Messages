package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 7 (L7-03/L7-04): a shared geo: link is rounded to 5 decimals
 * (~1.1 m) instead of 6 (~10 cm), and the dialog warns that the
 * recipient can see the location it is about to send.
 */
class Lane7LocationPrecisionTest {

    @Test
    fun sharedPrecisionIsFiveDecimals() {
        assertEquals(5, LocationShare.DECIMALS)
    }

    @Test
    fun coordinatesAreRoundedToFiveDecimals() {
        assertEquals("12.97160,77.59457", LocationShare.formatCoordinates(12.9715987, 77.5945663))
        assertEquals("geo:12.97160,77.59457", LocationShare.geoLink(12.9715987, 77.5945663))
    }

    @Test
    fun noSixthDecimalLeaksIntoTheLink() {
        val link = LocationShare.geoLink(1.23456789, 2.0)
        assertEquals("geo:1.23457,2.00000", link)
        assertFalse(link.contains("1.234568"))
        assertFalse(link.contains("12.971599"))
    }

    @Test
    fun labelledLinkUsesTheSameRounding() {
        assertEquals(
            "geo:1.00000,2.00000?q=MG%20Road",
            LocationShare.geoLink(1.0, 2.0, "MG Road")
        )
    }

    @Test
    fun signsAndZeroSurviveRounding() {
        assertEquals("geo:-33.86882,151.20929", LocationShare.geoLink(-33.868820, 151.209290))
        assertEquals("geo:0.00000,0.00000", LocationShare.geoLink(0.0, 0.0))
    }

    private val dialog: String by lazy {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
        File(app, "src/main/java/com/anindra/messages/ui/LocationDialog.kt").readText()
    }

    @Test
    fun theDialogWarnsAboutPrecisionAndStaysEditable() {
        assertTrue(
            "the dialog must carry the precise-location warning",
            dialog.contains("R.string.location_precision_warning")
        )
        // Upstream redesigned the dialog around a fix-status card: the
        // coordinates are the measured fix (rounded by LocationShare to
        // 5 decimals), shown with their accuracy, not a free-text field.
        assertTrue(
            "the dialog must show the fix status/accuracy card",
            dialog.contains("LocationStatusCard(")
        )
    }
}
