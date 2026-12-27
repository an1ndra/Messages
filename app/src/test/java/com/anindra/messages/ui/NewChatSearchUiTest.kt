package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The new-chat search list and the group picker draw the same way.
 *
 * #613's reporter put it plainly: "new group conversation search is fine, add
 * similar UI changes to new conversation". The chat screen wrapped its results
 * in a card that grew with its contents, so with a long list the card was taller
 * than the space above the keyboard: the last rows were unreachable and the
 * first row slid under the field.
 */
class NewChatSearchUiTest {

    private fun source(relative: String): String {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, relative) }
            .firstOrNull { it.isFile }
            ?: error("$relative not found")
        return file.readText()
    }

    private val chat: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/NewChatScreen.kt")
    }
    private val group: String by lazy {
        source("app/src/main/java/com/anindra/messages/ui/NewGroupScreen.kt")
    }

    @Test
    fun theResultsAreAWeightedListRatherThanACardThatGrows() {
        assertTrue(
            "the new-chat results are not weighted, so a long list has no bounded height",
            chat.contains("LazyColumn(\n                    modifier = Modifier.weight(1f)")
        )
        assertTrue(
            "the list needs its own padding, or its first row sits against the field",
            chat.contains("contentPadding = androidx.compose.foundation.layout.PaddingValues(")
        )
    }

    @Test
    fun bothPickersShareOneRowShape() {
        assertTrue(
            "the chat list does not use the shared row shape",
            chat.contains("shape = startChatRowShape(")
        )
        assertTrue(
            "the group picker re-derives the shape instead of sharing it",
            group.contains("startChatRowShape(index, filtered.size)")
        )
    }

    @Test
    fun theReorderAnimationIsKept() {
        // Reported as expected behaviour: rows fade and slide as the filter
        // narrows. A layout rewrite must not quietly drop it.
        assertTrue("the chat rows stopped animating", chat.contains(".animateListItem("))
        assertTrue("the group rows stopped animating", group.contains(".animateListItem("))
    }
}
