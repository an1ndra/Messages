package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #740: merging duplicate threads left scheduled_messages rows pointing
 * at the deleted conversation id, so pending scheduled bubbles disappeared from
 * the merged chat even though the alarm was still armed.
 */
class MergeScheduledMessageTest {

    private val repository: String by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/data/Repository.kt") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("Repository.kt not found")
    }

    private fun assertScheduledRelinkedBeforeDelete(section: String, label: String) {
        val update = section.indexOf("UPDATE scheduled_messages SET conversation_id=? WHERE conversation_id=?")
        val delete = section.indexOf("DELETE FROM conversations WHERE id=?")
        assertTrue("$label must relink scheduled messages", update >= 0)
        assertTrue("$label must delete the absorbed conversation", delete >= 0)
        assertTrue("$label must relink scheduled messages before deleting it", update < delete)
        assertTrue(
            "$label must not delete scheduled messages",
            !section.contains("DELETE FROM scheduled_messages")
        )
    }

    @Test
    fun mergeSplitConversationsRelinksScheduledMessages() {
        val body = repository.substringAfter("private fun mergeSplitConversations()")
            .substringBefore("private fun migrateParticipants")
        assertScheduledRelinkedBeforeDelete(body, "mergeSplitConversations")
    }

    @Test
    fun participantMigrationRelinksScheduledMessages() {
        val body = repository.substringAfter("private fun runParticipantMigration()")
            .substringBefore("fun writeSentToSystem")
        assertScheduledRelinkedBeforeDelete(body, "participant migration")
    }
}
