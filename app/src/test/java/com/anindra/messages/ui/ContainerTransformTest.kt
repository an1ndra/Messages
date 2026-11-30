package com.anindra.messages.ui

import com.anindra.messages.ui.theme.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The numbers behind the container push, checked without rendering anything.
 *
 * The shapes that matter: a row starts where it was told to and ends at zero,
 * rows after the first start later, a long list stops spreading apart, and the
 * corner radius only reaches zero once the push is over.
 */
class ContainerTransformTest {

    @Test
    fun theFirstRowIsInPlaceOnceThePushIsOver() {
        assertEquals(0f, ContainerTransform.rowOffsetDp(0, 1f, open = true), 0.01f)
        assertEquals(0f, ContainerTransform.rowOffsetDp(0, 0f, open = false), 0.01f)
    }

    @Test
    fun aRowStartsAtItsFullRise() {
        assertEquals(
            Motion.TRANSFORM_RISE.value,
            ContainerTransform.rowOffsetDp(0, 0f, open = true),
            0.01f
        )
        assertEquals(
            Motion.TRANSFORM_RISE.value,
            ContainerTransform.rowOffsetDp(0, 1f, open = false),
            0.01f
        )
    }

    @Test
    fun laterRowsStartLaterThanTheFirst() {
        val first = ContainerTransform.rowOffsetDp(0, 0.4f, open = true)
        val third = ContainerTransform.rowOffsetDp(2, 0.4f, open = true)
        assertTrue("the third row still has further to go than the first", third > first)
    }

    @Test
    fun aLongListStopsSpreadingApart() {
        assertEquals(
            ContainerTransform.rowOffsetDp(ContainerTransform.ROW_LIMIT, 0.5f, open = true),
            ContainerTransform.rowOffsetDp(ContainerTransform.ROW_LIMIT + 6, 0.5f, open = true),
            0.001f
        )
    }

    @Test
    fun rowsOnlyEverRiseTowardsTheirPlace() {
        var previous = Float.MAX_VALUE
        var progress = 0f
        while (progress <= 1f) {
            val offset = ContainerTransform.rowOffsetDp(1, progress, open = true)
            assertTrue("a row must not travel away from its place", offset <= previous)
            previous = offset
            progress += 0.05f
        }
    }

    @Test
    fun theSheetIsSquareOnlyWhenThePushIsOver() {
        assertEquals(Motion.SHEET_RADIUS, ContainerTransform.radius(0f, Motion.SHEET_RADIUS, true))
        assertEquals(0f, ContainerTransform.radius(1f, Motion.SHEET_RADIUS, true).value, 0.01f)
        assertEquals(Motion.SHEET_RADIUS, ContainerTransform.radius(1f, Motion.SHEET_RADIUS, false))
        assertEquals(0f, ContainerTransform.radius(0f, Motion.SHEET_RADIUS, false).value, 0.01f)
    }

    @Test
    fun theListUnderAChatSpreadsOutFromTheRowItOpened() {
        assertEquals(
            "the row the chat opened on never moves",
            0f,
            ContainerTransform.listRowOffsetDp(3, 0.5f, openedFrom = 3),
            0.001f
        )
        assertTrue(
            "a row below that one is still travelling",
            ContainerTransform.listRowOffsetDp(4, 0.5f, openedFrom = 3) > 0f
        )
        assertEquals(
            "rows land exactly in place",
            0f,
            ContainerTransform.listRowOffsetDp(4, 1f, openedFrom = 3),
            0.001f
        )
    }

    @Test
    fun reduceMotionTakesNoTime() {
        assertEquals(0, ContainerTransform.durationMs(true))
        assertEquals(Motion.DURATION_MEDIUM2, ContainerTransform.durationMs(false))
    }

    @Test
    fun theFadeEndsBeforeThePushDoes() {
        assertTrue(
            "the fade has to finish while the rows are still settling",
            ContainerTransform.FADE_SHARE < 1f
        )
        assertTrue(
            "the rows start after the screen has begun to appear",
            ContainerTransform.ROWS_START < ContainerTransform.FADE_SHARE
        )
    }
}
