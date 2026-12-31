package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A launch with saved chats must not flash the "start a new conversation"
 * illustration while the conversations flow is still on its initial empty
 * value. The screen waits for the first real Room emission first.
 */
class InboxLoadStateTest {

    private fun loaded(
        minSkeletonShown: Boolean = true,
        conversationsEmitted: Boolean,
        hasConversations: Boolean,
        readSmsAllowed: Boolean = true,
        syncDone: Boolean = true,
        syncProgress: Float? = null
    ) = InboxLoadState.loaded(
        minSkeletonShown,
        conversationsEmitted,
        hasConversations,
        readSmsAllowed,
        syncDone,
        syncProgress
    )

    @Test
    fun theInitialEmptyFlowValueDoesNotCountAsAnEmptyInbox() {
        assertFalse(
            "the flow's pre-DB empty value must stay on the skeleton",
            loaded(conversationsEmitted = false, hasConversations = false)
        )
        assertFalse(
            loaded(
                conversationsEmitted = false,
                hasConversations = false,
                syncProgress = 0.5f
            )
        )
    }

    @Test
    fun theListShowsOnceTheFlowEmitsConversations() {
        assertTrue(loaded(conversationsEmitted = true, hasConversations = true))
        assertTrue(
            "rows are enough even while the background sync paints progress",
            loaded(
                conversationsEmitted = true,
                hasConversations = true,
                syncDone = false,
                syncProgress = 0.2f
            )
        )
    }

    @Test
    fun aRealEmptyInboxStillShowsItsIllustration() {
        assertTrue(loaded(conversationsEmitted = true, hasConversations = false))
        assertFalse(
            "an empty database while the first import is still running waits",
            loaded(
                conversationsEmitted = true,
                hasConversations = false,
                syncDone = false,
                syncProgress = 0.4f
            )
        )
    }

    @Test
    fun skeletonAndPermissionStatesStillGateTheList() {
        assertFalse(loaded(minSkeletonShown = false, conversationsEmitted = true, hasConversations = true))
        assertTrue(
            "no SMS permission shows the access panel once the flow answered",
            loaded(
                conversationsEmitted = true,
                hasConversations = false,
                readSmsAllowed = false
            )
        )
    }

    @Test
    fun bothConversationListsWaitForTheFirstEmission() {
        val app = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app") }
            .firstOrNull { File(it, "src").isDirectory }
            ?: error("app/src not found")
        listOf(
            "src/main/java/com/anindra/messages/ui/ConversationsScreen.kt",
            "src/main/java/com/anindra/messages/ui/legacy/LegacyConversationsScreen.kt"
        ).forEach { rel ->
            val src = File(app, rel).readText()
            assertTrue("$rel: conversations flow seeds from the warmed cache once the first import is done",
                src.contains("initialValue = if (vm.hasLoadedOnce || vm.settings.firstImportDone) vm.cachedConversations else null"))
            assertTrue("$rel: missing conversationsEmitted",
                src.contains("val conversationsEmitted = conversationsState != null"))
            assertTrue("$rel: loaded does not use the shared gate",
                src.contains("InboxLoadState.loaded("))
        }
    }
}
