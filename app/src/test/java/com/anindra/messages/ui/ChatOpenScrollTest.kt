package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Opening a chat must position the LazyColumn before its first measure. The old
 * code measured at row 0 (oldest messages) and scrolled in a LaunchedEffect,
 * flashing history for 0.5s before jumping to the newest message.
 */
class ChatOpenScrollTest {

    private val chatScreen: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/ui/ChatScreen.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("ChatScreen.kt not found")
    }

    @Test
    fun initialTargetIsNewestOrTheSearchHit() {
        assertEquals(9, ChatScrollFollow.initialScrollTarget(10, null, -1, -1, newestId = 100))
        assertEquals(3, ChatScrollFollow.initialScrollTarget(10, 42, 3, -1, newestId = 100))
        assertEquals(7, ChatScrollFollow.initialScrollTarget(10, null, -1, 7, newestId = 100))
        assertNull("no rows yet", ChatScrollFollow.initialScrollTarget(0, null, -1, -1, newestId = 100))
        assertNull("focused hit is not loaded yet", ChatScrollFollow.initialScrollTarget(10, 42, -1, -1, newestId = 100))
    }

    @Test
    fun chatRequestsTheInitialRowBeforeTheListIsMeasured() {
        val sideEffect = chatScreen.indexOf("listState.requestScrollToItem(initialRow)")
        val list = chatScreen.indexOf("LazyColumn(", sideEffect)
        assertTrue(
            "initial position must be requested with requestScrollToItem",
            sideEffect > 0
        )
        assertTrue(
            "requestScrollToItem must run in a SideEffect before the list draws",
            chatScreen.substringBefore("listState.requestScrollToItem(initialRow)")
                .lastIndexOf("SideEffect {") >= 0
        )
        assertTrue("the chat list must come after the initial request", list > sideEffect)
        assertTrue(
            "initial target must come from the shared rule",
            chatScreen.contains("ChatScrollFollow.initialScrollTarget(") &&
                chatScreen.contains("listState.requestScrollToItem(initialRow)")
        )
    }
}
