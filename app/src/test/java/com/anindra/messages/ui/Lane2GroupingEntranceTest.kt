package com.anindra.messages.ui

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.anindra.messages.data.Message
import com.anindra.messages.ui.theme.Motion
import com.anindra.messages.ui.theme.ShapeTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane 2 (L2-04/L2-05/L2-06/L2-07/L2-14): bubble runs key on sender
 * identity, the entrance mirrors in RTL, page pushes mirror in RTL, and
 * the shape tokens carry the measured radii.
 */
class Lane2GroupingEntranceTest {

    private fun msg(
        id: Long,
        isMe: Boolean,
        address: String = "",
        timestamp: Long = 1_700_000_000_000L + id * 1_000L
    ) = Message(
        id = id,
        conversationId = 1L,
        body = "m$id",
        timestamp = timestamp,
        isMe = isMe,
        status = "SMS",
        address = address
    )

    @Test
    fun differentInboundSendersDoNotShareARun() {
        val alice1 = msg(1, isMe = false, address = "+15550100001")
        val bob = msg(2, isMe = false, address = "+15550100002")
        val alice2 = msg(3, isMe = false, address = "+15550100001")
        val list = listOf(alice1, bob, alice2)
        assertFalse(sameBubbleSender(alice1, bob))
        assertEquals(BubblePosition.SINGLE, bubblePosition(list, 0))
        assertEquals(BubblePosition.SINGLE, bubblePosition(list, 1))
        assertEquals(BubblePosition.SINGLE, bubblePosition(list, 2))
    }

    @Test
    fun sameInboundSenderStillFormsARunThroughFormatting() {
        val a = msg(1, isMe = false, address = "+1 555-0100")
        val b = msg(2, isMe = false, address = "+15550100")
        val list = listOf(a, b)
        assertTrue(sameBubbleSender(a, b))
        assertEquals(BubblePosition.FIRST, bubblePosition(list, 0))
        assertEquals(BubblePosition.LAST, bubblePosition(list, 1))
    }

    @Test
    fun blankInboundAddressJoinsAndOutgoingAlwaysJoins() {
        val blank = msg(1, isMe = false)
        val known = msg(2, isMe = false, address = "+15550100")
        assertTrue(sameBubbleSender(blank, known))
        val mine1 = msg(3, isMe = true)
        val mine2 = msg(4, isMe = true, address = "+15550100")
        assertTrue(sameBubbleSender(mine1, mine2))
        assertFalse(sameBubbleSender(mine1, known))
    }

    @Test
    fun entranceMirrorsInRtl() {
        // LTR: mine from the right, theirs from the left.
        assertEquals(1f, BubbleEntrance.direction(isMe = true), 0f)
        assertEquals(-1f, BubbleEntrance.direction(isMe = false), 0f)
        assertEquals(100f, BubbleEntrance.translationX(0f, true, 100f), 0f)
        assertEquals(-100f, BubbleEntrance.translationX(0f, false, 100f), 0f)
        // RTL: bubbles align by Start/End, so the physical sides swap.
        assertEquals(-1f, BubbleEntrance.direction(true, LayoutDirection.Rtl), 0f)
        assertEquals(1f, BubbleEntrance.direction(false, LayoutDirection.Rtl), 0f)
        assertEquals(-100f, BubbleEntrance.translationX(0f, true, 100f, LayoutDirection.Rtl), 0f)
        assertEquals(100f, BubbleEntrance.translationX(0f, false, 100f, LayoutDirection.Rtl), 0f)
        assertEquals(0f, BubbleEntrance.translationX(1f, true, 100f, LayoutDirection.Rtl), 0f)
    }

    @Test
    fun entrancePivotMirrorsInRtl() {
        assertEquals(1f, BubbleEntrance.pivotFractionX(isMe = true), 0f)
        assertEquals(0f, BubbleEntrance.pivotFractionX(isMe = false), 0f)
        assertEquals(0f, BubbleEntrance.pivotFractionX(true, LayoutDirection.Rtl), 0f)
        assertEquals(1f, BubbleEntrance.pivotFractionX(false, LayoutDirection.Rtl), 0f)
    }

    @Test
    fun pagePushMirrorsInRtl() {
        val push = (1000 * 0.045f).toInt()
        assertEquals(push, ContainerTransform.pageSlidePx(1000, 0.045f, forward = true))
        assertEquals(-push, ContainerTransform.pageSlidePx(1000, 0.045f, forward = false))
        assertEquals(-push, ContainerTransform.pageSlidePx(1000, 0.045f, true, LayoutDirection.Rtl))
        assertEquals(push, ContainerTransform.pageSlidePx(1000, 0.045f, false, LayoutDirection.Rtl))
        // The LTR values are the pre-existing push: fraction of width, sign by direction.
        assertEquals(
            (1000 * ContainerTransform.PAGE_SLIDE_FRACTION).toInt(),
            ContainerTransform.pageSlidePx(1000, ContainerTransform.PAGE_SLIDE_FRACTION, forward = true)
        )
    }

    @Test
    fun shapeTokensCarryTheMeasuredRadii() {
        assertEquals(18.dp, ShapeTokens.bubbleCorner)
        assertEquals(4.dp, ShapeTokens.bubbleTail)
        assertEquals(8.dp, ShapeTokens.bubbleJoined)
        assertEquals(Motion.SHEET_RADIUS, ShapeTokens.sheet)
        assertEquals(28.dp, ShapeTokens.sheet)
        // And bubbleCorners still resolves through the same numbers.
        assertEquals(18f, bubbleCorners(BubblePosition.SINGLE, isMe = true).topStart, 0f)
        assertEquals(4f, bubbleCorners(BubblePosition.SINGLE, isMe = true).bottomEnd, 0f)
        assertEquals(
            BubbleCorners(18f, 8f, 18f, 8f),
            bubbleCorners(BubblePosition.MIDDLE, isMe = true)
        )
    }
}
