package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Opening the keyboard shrinks the chat viewport. Chat row placement/fade
 * animations then start from the old, clipped positions and leave the thread
 * blank until the spring finishes.
 */
class KeyboardItemPlacementTest {

    private val chatScreen: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/ui/ChatScreen.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("ChatScreen.kt not found")
    }

    @Test
    fun placementSnapsWhileTheKeyboardOpensAndSettles() {
        assertFalse(ChatScrollFollow.shouldAnimateItemPlacement(imeOpen = true, imeRecentlyOpen = false))
        assertFalse(ChatScrollFollow.shouldAnimateItemPlacement(imeOpen = true, imeRecentlyOpen = true))
        assertFalse(ChatScrollFollow.shouldAnimateItemPlacement(imeOpen = false, imeRecentlyOpen = true))
        assertTrue(ChatScrollFollow.shouldAnimateItemPlacement(imeOpen = false, imeRecentlyOpen = false))
    }

    @Test
    fun chatRowsGatePlacementAndDisableFadeAnimations() {
        val item = chatScreen.substringAfter(".animateItem(").take(500)
        assertTrue("fade-in must be disabled on chat rows", item.contains("fadeInSpec = null"))
        assertTrue("fade-out must be disabled on chat rows", item.contains("fadeOutSpec = null"))
        assertTrue(
            "placement must follow the keyboard-aware gate",
            item.contains("if (animateItemPlacement)")
        )
        assertTrue(
            "chat screen must derive the gate from the shared rule",
            chatScreen.contains("ChatScrollFollow.shouldAnimateItemPlacement(") &&
                chatScreen.contains("imeOpen = imeOpen") &&
                chatScreen.contains("imeRecentlyOpen = imeRecentlyOpen")
        )
    }
}
