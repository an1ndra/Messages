package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tapping an older message shows its time and SIM without changing that row's
 * height.
 *
 * The reveal used to add a line under the bubble; the chat's follow-the-bottom
 * effect read the growth as "the newest row left the screen" and snapped the
 * list to the end, which jumps through rows that have not been laid out yet and
 * reads as a blank screen. Drawing the meta inside the bubble removes the cause
 * instead of damping the effect.
 */
class ChatRevealInBubbleTest {

    private val chat: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/ui/ChatScreen.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("ChatScreen.kt not found")
    }

    @Test
    fun theNewestMessageKeepsItsLineAndAnOlderRevealUsesTheChip() {
        assertTrue(
            "the newest message must still show its line below the bubble",
            chat.contains("showTime = isLastMessage,")
        )
        assertFalse(
            "revealing an older message must not add a line, or the row resizes",
            chat.contains("showTime = isLastMessage || isRevealed")
        )
        assertTrue(
            "an older revealed message draws the meta inside the bubble",
            chat.contains("revealInBubble = isRevealed && !isLastMessage")
        )
    }

    @Test
    fun theChipIsDrawnOverTheBubbleRatherThanUnderIt() {
        val chip = chat.substringAfter("if (revealInBubble) {").substringBefore("if (msg.starred)")
        assertTrue("the chip has to sit inside the bubble", chip.contains("align(Alignment.BottomEnd)"))
        assertTrue(
            "a chip over text needs its own background to stay readable",
            chip.contains(".background(")
        )
        assertTrue("the chip shows the same meta", chip.contains("text = metaLabel"))
    }

    @Test
    fun theMetaIsBuiltOnce() {
        // Two copies of the label builder is how the bubble and the sheet drift
        // apart; the chip and the line must read the same value.
        assertTrue(chat.contains("val metaLabel = if (showTime || revealInBubble)"))
        assertFalse(
            "the below-bubble line rebuilt its own label again",
            chat.contains("val label = if (msg.isMe) {")
        )
    }
}
