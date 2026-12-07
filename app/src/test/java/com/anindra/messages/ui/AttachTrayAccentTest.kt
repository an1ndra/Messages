package com.anindra.messages.ui

import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tray's one accent per tile (#the uncoloured Video and Contact tiles).
 *
 * The cycle used to include `secondary`, which is the scheme's muted role — the
 * third and sixth tiles therefore looked uncoloured beside the rest. These pin
 * that every tile gets a chromatic accent, and that the two alternates really
 * are the two roles claimed.
 */
class AttachTrayAccentTest {

    private val colors = lightColorScheme()

    @Test
    fun everyTileGetsAChromaticAccent() {
        val names = (0..5).map { attachAccentName(it) }
        assertEquals(listOf("primary", "tertiary", "primary", "tertiary", "primary", "tertiary"), names)
        assertTrue(
            "the muted role is what made two tiles look uncoloured",
            names.none { it == "secondary" }
        )
    }

    @Test
    fun theIndexPicksTheRoleTheNameSays() {
        for (index in 0..7) {
            val expected = if (attachAccentName(index) == "primary") colors.primary else colors.tertiary
            assertEquals("index $index", expected, attachAccent(index, colors))
        }
    }

    @Test
    fun adjacentTilesDifferInABoldScheme() {
        // In the seeded schemes primary and tertiary are both blues, so this is
        // about the mapping, not about the eye: the two roles are not the same
        // value, or alternating them would be pointless.
        assertNotEquals(colors.primary, colors.tertiary)
        assertNotEquals(attachAccent(0, colors), attachAccent(1, colors))
        assertEquals(attachAccent(0, colors), attachAccent(2, colors))
    }
}
