package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A chat's toolbar must show the real conversation on its first frame.
 *
 * Opening a group from the list painted a placeholder silhouette and no title,
 * then swapped to the group's avatar and name once the by-id flow answered.
 * The list has already read those rows, so the chat seeds its state from that
 * copy and the flow then keeps it current.
 */
class ChatHeaderSeedTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private val chat by lazy {
        File(root, "app/src/main/java/com/anindra/messages/ui/ChatScreen.kt").readText()
    }
    private val repository by lazy {
        File(root, "app/src/main/java/com/anindra/messages/data/Repository.kt").readText()
    }

    @Test
    fun theHeaderStartsFromTheListsCopy() {
        assertTrue(
            "the chat must seed its conversation from the list's copy",
            chat.contains("vm.cachedConversation(conversationId)") &&
                chat.contains("collectAsStateWithLifecycle(convoSeed)")
        )
        assertFalse(
            "the header must not start at null and wait for the flow",
            chat.contains("vm.conversationById(conversationId) }.collectAsState(initial = null)")
        )
    }

    @Test
    fun theListRemembersWhatItRead() {
        assertTrue(
            "the repository must keep the conversations it read",
            repository.contains("fun cachedConversation(id: Long): Conversation?")
        )
        assertTrue(
            "the list query must fill that cache",
            Regex("""rememberConversations\((?:out|rows)\)""").containsMatchIn(repository)
        )
        assertTrue(
            "the by-id flow must keep the cached copy current",
            Regex("""out\?\.let \{ rememberConversations\(listOf\(it\)\) \}""")
                .containsMatchIn(repository)
        )
    }

    @Test
    fun theSeedIsObservable() {
        assertTrue(
            "the regression script reads whether the first frame had the conversation",
            chat.contains("\"ChatHeader\"") && chat.contains("seeded=")
        )
    }
}
