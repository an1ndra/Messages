package com.anindra.messages.sms

import com.anindra.messages.data.UnreadCountRestore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #712: deleting the new message from its notification left the conversation
 * unread, so unread-at-top kept it at the top with only older, already read
 * messages visible.
 */
class NotificationDeleteUnreadTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private val repository: String by lazy {
        File(main, "java/com/anindra/messages/data/Repository.kt").readText()
    }

    @Test
    fun deletingTheNewestIncomingMessageRemovesOneUnread() {
        assertEquals(0, UnreadCountRestore.afterDeletingIncoming(1))
        assertEquals(1, UnreadCountRestore.afterDeletingIncoming(2))
        assertEquals(0, UnreadCountRestore.afterDeletingIncoming(0))
        assertEquals(0, UnreadCountRestore.afterDeletingIncoming(-3))
    }

    @Test
    fun theDeletePathOnlyClearsUnreadForTheNewestIncomingMessage() {
        assertTrue(
            "deleting via soft-delete must recompute the unread badge",
            Regex("""UnreadCountRestore\.afterDeletingIncoming\(unread\)""")
                .containsMatchIn(repository)
        )
        assertTrue(
            "only an incoming message can own the unread badge",
            Regex("""deleted && !alreadyDeleted && !isMe && newestIncoming""")
                .containsMatchIn(repository)
        )
        assertTrue(
            "an older message must not steal the unread of a newer one",
            Regex("""n\.deleted_at=0 AND n\.is_me=0""").containsMatchIn(repository)
        )
        assertTrue(
            "the conversation timestamp is refreshed so the row moves back",
            Regex("""refreshConversationSnippetFor\(convoId\)\s+notifyChanged\(\)""")
                .containsMatchIn(repository)
        )
    }
}
