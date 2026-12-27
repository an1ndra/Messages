package com.anindra.messages.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastScrollRailTest {

    @Test
    fun onlyAListThatCanScrollGetsARail() {
        assertFalse(FastScrollRailSpec.shouldShow(totalItems = 8, visibleItems = 8))
        assertFalse(FastScrollRailSpec.shouldShow(totalItems = 5, visibleItems = 8))
        assertTrue(FastScrollRailSpec.shouldShow(totalItems = 9, visibleItems = 8))
        assertTrue(FastScrollRailSpec.shouldShow(totalItems = 40, visibleItems = 12))
    }

    @Test
    fun maxStartIndexNeverGoesNegative() {
        assertEquals(0, FastScrollRailSpec.maxStartIndex(totalItems = 5, visibleItems = 8))
        assertEquals(0, FastScrollRailSpec.maxStartIndex(totalItems = 8, visibleItems = 8))
        assertEquals(12, FastScrollRailSpec.maxStartIndex(totalItems = 20, visibleItems = 8))
    }

    @Test
    fun scrollFractionTracksTheFirstVisibleRow() {
        assertEquals(
            0f,
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = 0,
                firstVisibleItemScrollOffset = 0,
                firstVisibleItemSize = 100,
                totalItems = 30,
                visibleItems = 10
            ),
            0.0001f
        )
        assertEquals(
            0.5f,
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = 10,
                firstVisibleItemScrollOffset = 0,
                firstVisibleItemSize = 100,
                totalItems = 30,
                visibleItems = 10
            ),
            0.0001f
        )
        assertEquals(
            0.525f,
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = 10,
                firstVisibleItemScrollOffset = 50,
                firstVisibleItemSize = 100,
                totalItems = 30,
                visibleItems = 10
            ),
            0.0001f
        )
        assertEquals(
            1f,
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = 40,
                firstVisibleItemScrollOffset = 0,
                firstVisibleItemSize = 100,
                totalItems = 30,
                visibleItems = 10
            ),
            0.0001f
        )
    }

    @Test
    fun aZeroHeightRowDoesNotDivideByZero() {
        assertEquals(
            0.25f,
            FastScrollRailSpec.scrollFraction(
                firstVisibleItemIndex = 5,
                firstVisibleItemScrollOffset = 30,
                firstVisibleItemSize = 0,
                totalItems = 30,
                visibleItems = 10
            ),
            0.0001f
        )
    }

    @Test
    fun thumbPositionAndPointerFractionRoundTrip() {
        val trackHeight = 2000f
        val thumbHeight = 100f
        for (fraction in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val top = FastScrollRailSpec.thumbTop(trackHeight, thumbHeight, fraction)
            assertEquals(fraction, FastScrollRailSpec.fractionAt(top + thumbHeight / 2, trackHeight, thumbHeight), 0.0001f)
        }
        assertEquals(0f, FastScrollRailSpec.thumbTop(trackHeight, thumbHeight, -1f), 0.0001f)
        assertEquals(1900f, FastScrollRailSpec.thumbTop(trackHeight, thumbHeight, 2f), 0.0001f)
        assertEquals(0f, FastScrollRailSpec.fractionAt(-500f, trackHeight, thumbHeight), 0.0001f)
        assertEquals(1f, FastScrollRailSpec.fractionAt(3000f, trackHeight, thumbHeight), 0.0001f)
    }

    @Test
    fun pointerFractionMapsToAValidStartRow() {
        assertEquals(0, FastScrollRailSpec.targetIndex(0f, totalItems = 41, visibleItems = 10))
        assertEquals(16, FastScrollRailSpec.targetIndex(0.5f, totalItems = 41, visibleItems = 10))
        assertEquals(31, FastScrollRailSpec.targetIndex(1f, totalItems = 41, visibleItems = 10))
        assertEquals(0, FastScrollRailSpec.targetIndex(-1f, totalItems = 41, visibleItems = 10))
        assertEquals(0, FastScrollRailSpec.targetIndex(1f, totalItems = 3, visibleItems = 8))
    }

    @Test
    fun bothScreensWireTheRailAndChatReleasesBottomFollow() {
        val chat = sourceOf("com/anindra/messages/ui/ChatScreen.kt")
        val inbox = sourceOf("com/anindra/messages/ui/ConversationsScreen.kt")
        assertTrue("chat must render the rail", Regex("FastScrollRail\\(").containsMatchIn(chat))
        assertTrue("inbox must render the rail", Regex("FastScrollRail\\(").containsMatchIn(inbox))
        assertTrue(
            "scrubbing the chat rail must release bottom follow",
            chat.contains("onScrubStart = { userDraggedList = true }")
        )
    }

    @Test
    fun theThumbGrowsByHalfWhenScrolling() {
        assertEquals(1.5f, FastScrollRailSpec.ACTIVE_WIDTH_SCALE, 0.0001f)
        assertEquals(
            FastScrollRailSpec.THUMB_WIDTH_IDLE * 1.5f,
            FastScrollRailSpec.THUMB_WIDTH_ACTIVE
        )
    }

    @Test
    fun thePillAndBubbleMatchFossifyAndHideWhenIdle() {
        assertEquals(8f, FastScrollRailSpec.THUMB_WIDTH_IDLE.value, 0.001f)
        assertEquals(12f, FastScrollRailSpec.THUMB_WIDTH_ACTIVE.value, 0.001f)
        assertEquals(40f, FastScrollRailSpec.THUMB_HEIGHT.value, 0.001f)
        assertEquals(24f, FastScrollRailSpec.THUMB_CORNER.value, 0.001f)
        assertEquals(4f, FastScrollRailSpec.THUMB_END_INSET.value, 0.001f)
        assertEquals(1000L, FastScrollRailSpec.ACTIVE_HOLD_MS)
        val source = sourceOf("com/anindra/messages/ui/FastScrollRail.kt")
        assertTrue(source.contains("animateDpAsState"))
        assertTrue(source.contains("animateFloatAsState"))
        assertTrue(source.contains("AnimatedVisibility"))
        assertTrue(source.contains("motionTween"))
        assertTrue(source.contains("visible = expanded && label.isNotBlank()"))
        assertFalse("no persistent scrollbar track", source.contains("TRACK_WIDTH"))
        assertTrue(source.contains("MaterialTheme.colorScheme.primary"))
        assertTrue(source.contains("MaterialTheme.typography.bodyLarge"))
        assertTrue(source.contains("wrapContentWidth(align = Alignment.End, unbounded = true)"))
        assertTrue(source.contains("contentDescription = description"))
    }

    private fun sourceOf(relativePath: String): String {
        val workingDir = System.getProperty("user.dir") ?: "."
        var dir: File? = File(workingDir).absoluteFile
        while (dir != null) {
            val candidate = File(dir, "app/src/main/java/$relativePath")
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        throw AssertionError("could not locate $relativePath from $workingDir")
    }
}
