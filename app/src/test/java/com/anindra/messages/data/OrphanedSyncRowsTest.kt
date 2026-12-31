package com.anindra.messages.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #729: the startup provider prune deleted empty conversations but left
 * `scheduled_messages` (which has no foreign key) and could leave a
 * `conversation_notifications` row behind. The cleanup belongs in the same
 * transaction that removes the emptied conversation.
 *
 * Pinned at the source level because the path needs a live ContentResolver.
 */
class OrphanedSyncRowsTest {

    private fun locate(path: String): String {
        var dir: File? = File(System.getProperty("user.dir")!!).absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.isFile) return candidate.readText()
            dir = dir.parentFile
        }
        error("could not locate $path")
    }

    private val repo: String by lazy {
        locate("app/src/main/java/com/anindra/messages/data/Repository.kt")
    }

    private val prune: String by lazy {
        repo.substringAfter("fun pruneMessagesMissingFromProvider(): Boolean {")
            .substringBefore("\n    /**")
    }

    private val removeEmptied: String by lazy {
        repo.substringAfter("private fun removeEmptiedConversations()")
            .substringBefore("\n    /**")
    }

    @Test
    fun emptiedConversationsAreCleanedInsideThePruneTransaction() {
        assertTrue(
            "the conversation cleanup must run in the same transaction as the message prune",
            Regex(
                """database\.beginTransaction\(\)[\s\S]*?database\.delete\("messages"[\s\S]*?removeEmptiedConversations\(\)[\s\S]*?database\.setTransactionSuccessful\(\)"""
            ).containsMatchIn(prune),
        )
    }

    @Test
    fun conversationCleanupRemovesScheduledMessagesAndNotificationRows() {
        val scheduled = removeEmptied.indexOf("DELETE FROM scheduled_messages")
        val notifications = removeEmptied.indexOf("DELETE FROM conversation_notifications")
        val conversation = removeEmptied.indexOf("DELETE FROM conversations")
        assertTrue(
            "scheduled_messages must be deleted for a removed conversation",
            scheduled >= 0,
        )
        assertTrue(
            "conversation_notifications must be deleted explicitly too",
            notifications >= 0,
        )
        assertTrue(
            "dependents must be deleted before their conversation row",
            scheduled in 0 until conversation && notifications in 0 until conversation,
        )
    }

    @Test
    fun cleanupTargetsOnlyEmptiedNonGroupConversations() {
        assertTrue(
            "the cleanup must keep deliberately empty groups",
            removeEmptied.contains("HAVING count(*)>1"),
        )
        assertTrue(
            "only conversations with no messages should be removed",
            removeEmptied.contains("SELECT DISTINCT conversation_id FROM messages"),
        )
    }

    @Test
    fun survivingSmsAndMmsRowsKeepTheirConversationAndDependents() {
        assertTrue(
            "only provider-backed rows are candidates for the prune",
            prune.contains("SELECT id, transport, sys_id FROM messages WHERE sys_id>0"),
        )
        assertTrue(
            "both SMS and MMS provider sources decide what is still present",
            prune.contains("PROVIDER_MESSAGE_SOURCES"),
        )
        assertTrue(
            "any message row, SMS or MMS, keeps its conversation out of the empty cleanup",
            removeEmptied.contains("NOT IN (SELECT DISTINCT conversation_id FROM messages)")
                || (removeEmptied.contains("NOT IN ") &&
                    removeEmptied.contains("SELECT DISTINCT conversation_id FROM messages")),
        )
        assertTrue(
            "the conversation cleanup must not delete message rows directly",
            !removeEmptied.contains("DELETE FROM messages"),
        )
        assertTrue(
            "local-only messages (sys_id=0) are never considered missing",
            !prune.contains("SELECT id, transport, sys_id FROM messages WHERE sys_id>=0"),
        )
    }
}
