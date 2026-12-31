package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The attach tray is a 3x2 grid of tonal icon badges with labels underneath,
 * so all six actions — camera, gallery, video, audio, location and contact —
 * fill it without an orphan row.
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
        val sizes = AttachTrayMetrics.sizes(380f)

        assertEquals(12f, sizes.columnGap.value, epsilon)
        assertEquals(16f, sizes.rowGap.value, epsilon)
        assertEquals(16f, sizes.pagePad.value, epsilon)
        assertEquals(8f, sizes.verticalPad.value, epsilon)
        assertEquals(56f, sizes.badge.value, epsilon)
        assertEquals(18f, sizes.badgeRadius.value, epsilon)
        assertEquals(26f, sizes.icon.value, epsilon)
        val column = (380f - 12f * 2) / 3
        assertEquals(column, sizes.item.value, epsilon)
        assertEquals(84f, sizes.itemHeight.value, epsilon)
        assertEquals(84f, sizes.rowHeight.value, epsilon)
        // Two rows, one row gap and the panel padding.
        assertEquals(8f * 2 + 84f * 2 + 16f, sizes.height.value, epsilon)
    }

    @Test
    fun theTrayTakesTheKeyboardsSlotAndGrowsBadgesUpToTwentyPercent() {
        val sizes = AttachTrayMetrics.sizes(380f, targetHeightDp = 283f)
        assertEquals(283f, sizes.height.value, epsilon)
        assertEquals("badges grow at most 20 percent", 56f * 1.2f, sizes.badge.value, epsilon)
        assertEquals("icons grow with their badges", 26f * 1.2f, sizes.icon.value, epsilon)
        assertEquals("the badge corner grows with the badge", 18f * 1.2f, sizes.badgeRadius.value, epsilon)
        assertEquals("items make room for the larger badge", 8f + 20f + 56f * 1.2f, sizes.itemHeight.value, epsilon)
        assertTrue(
            "a taller slot still fills the keyboard area",
            AttachTrayMetrics.sizes(380f, targetHeightDp = 320f).height.value >
                sizes.height.value
        )
    }

    @Test
    fun anIntermediateKeyboardHeightScalesProportionally() {
        val sizes = AttachTrayMetrics.sizes(380f, targetHeightDp = 220f)
        assertEquals(220f, sizes.height.value, epsilon)
        assertEquals(56f * 1.1f, sizes.badge.value, epsilon)
        assertEquals(26f * 1.1f, sizes.icon.value, epsilon)
        assertEquals(8f + 20f + 56f * 1.1f, sizes.itemHeight.value, epsilon)
    }

    @Test
    fun aShortKeyboardLeavesTheItemsAlone() {
        val natural = AttachTrayMetrics.sizes(380f)
        val short = AttachTrayMetrics.sizes(380f, targetHeightDp = 120f)
        assertEquals(natural.height.value, short.height.value, epsilon)
        assertEquals(natural.itemHeight.value, short.itemHeight.value, epsilon)
    }

    @Test
    fun aTallKeyboardDoesNotScalePastTwentyPercent() {
        val sizes = AttachTrayMetrics.sizes(380f, targetHeightDp = 520f)
        assertEquals(56f * 1.2f, sizes.badge.value, epsilon)
        assertEquals(26f * 1.2f, sizes.icon.value, epsilon)
        assertEquals(8f + 20f + 56f * 1.2f, sizes.itemHeight.value, epsilon)
        assertEquals(520f, sizes.height.value, epsilon)
    }

    @Test
    fun aNarrowScreenKeepsBadgesInsideTheirCells() {
        val sizes = AttachTrayMetrics.sizes(248f)
        val column = (248f - 12f * (AttachTrayMetrics.COLUMNS - 1)) / AttachTrayMetrics.COLUMNS
        assertEquals(column, sizes.item.value, epsilon)
        assertTrue("the badge still fits its cell", sizes.badge.value <= sizes.item.value)
        assertTrue("even a narrow phone keeps a tappable item", sizes.item.value >= 48f)
        assertTrue(sizes.itemHeight.value >= 48f)
    }

    @Test
    fun aDegenerateWidthDoesNotProduceNegativeSizes() {
        val sizes = AttachTrayMetrics.sizes(0f)
        assertTrue(sizes.item.value > 0f)
        assertTrue(sizes.badge.value > 0f)
        assertTrue(sizes.icon.value > 0f)
        assertTrue(sizes.height.value > 0f)
    }
}
