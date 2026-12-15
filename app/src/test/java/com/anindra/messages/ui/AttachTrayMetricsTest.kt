package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The attach tray is a 3x2 grid of rounded tiles, so all six actions — camera,
 * gallery, video, audio, location and contact — fill it without an orphan row.
 */
class AttachTrayMetricsTest {

    private val epsilon = 0.01f

    @Test
    fun theGridIsThreeColumnsByTwoRows() {
        assertEquals(3, AttachTrayMetrics.COLUMNS)
        assertEquals(2, AttachTrayMetrics.ROWS)
    }

    @Test
    fun theTrayIsCompactOnAPhoneWidth() {
        val sizes = AttachTrayMetrics.sizes(396f)

        assertEquals(8f, sizes.gap.value, epsilon)
        assertEquals(8f, sizes.pagePad.value, epsilon)
        assertEquals(8f, sizes.verticalPad.value, epsilon)
        val tile = (396f - 8f * 2) / 3
        assertEquals(tile, sizes.tile.value, epsilon)
        assertEquals(tile * 0.9f, sizes.tileHeight.value, epsilon)
        assertEquals(tile * 0.9f, sizes.rowHeight.value, epsilon)
        // Two rows, one gap between them and the panel padding.
        assertEquals(8f * 2 + tile * 0.9f * 2 + 8f, sizes.height.value, epsilon)
    }

    @Test
    fun theTrayTakesTheKeyboardsSlot() {
        val sizes = AttachTrayMetrics.sizes(396f, targetHeightDp = 283f)
        assertEquals(283f, sizes.height.value, epsilon)
        assertTrue("the panel is taller than one row of tiles", sizes.rowHeight < sizes.height)
        assertTrue(
            "a taller slot grows the tiles",
            AttachTrayMetrics.sizes(396f, targetHeightDp = 320f).tileHeight.value >
                sizes.tileHeight.value
        )
    }

    @Test
    fun aShortKeyboardLeavesTheTilesAlone() {
        val natural = AttachTrayMetrics.sizes(396f)
        val short = AttachTrayMetrics.sizes(396f, targetHeightDp = 120f)
        assertEquals(natural.height.value, short.height.value, epsilon)
    }

    @Test
    fun aTallKeyboardKeepsTilesReadable() {
        val sizes = AttachTrayMetrics.sizes(396f, targetHeightDp = 520f)
        assertEquals(
            AttachTrayMetrics.MAX_TILE_ASPECT,
            sizes.tileHeight.value / sizes.tile.value,
            epsilon
        )
        assertEquals(520f, sizes.height.value, epsilon)
    }

    @Test
    fun aNarrowScreenShrinksTheTilesButKeepsThemTappable() {
        val sizes = AttachTrayMetrics.sizes(280f)
        val column = (280f - 8f * (AttachTrayMetrics.COLUMNS - 1)) / AttachTrayMetrics.COLUMNS
        assertEquals(column, sizes.tile.value, epsilon)
        assertTrue(
            "even a narrow phone keeps a tappable tile",
            sizes.tile.value >= 80f
        )
    }

    @Test
    fun aDegenerateWidthDoesNotProduceNegativeSizes() {
        val sizes = AttachTrayMetrics.sizes(0f)
        assertTrue(sizes.tile.value > 0f)
        assertTrue(sizes.height.value > 0f)
    }
}
