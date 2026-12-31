package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #741: deleting a conversation left its scheduled_messages rows and
 * alarms armed, so a queued message could still fire into a new chat.
 */
class ScheduledDeleteCleanupTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private fun source(path: String): String =
        File(root, "app/src/main/java/com/anindra/messages/$path").readText()

    private val repo: String by lazy { source("data/Repository.kt") }
    private val sender: String by lazy { source("sms/ScheduledMessageSender.kt") }

    private fun functionBody(name: String): String =
        repo.substringAfter("fun $name(").substringBefore("\n    }")

    @Test
    fun everyConversationDeletePathClearsScheduledMessages() {
        listOf("trashConversationSuspend", "deleteConversationSuspend", "emptyTrashSuspend").forEach { name ->
            assertTrue(
                "$name must remove scheduled messages for the deleted chat",
                functionBody(name).contains("removeScheduledForConversations(")
            )
        }
        val retention = repo.substringAfter("fun purgeRetainedSuspend(")
            .substringBefore("\n    /**")
        assertTrue(
            "retention buckets deleting conversations must clear scheduled messages too",
            Regex("""removeScheduledForConversationsWhere\(sql, arg\)""")
                .findAll(retention).count() >= 2
        )
        val emptied = repo.substringAfter("private fun removeEmptiedConversations()")
            .substringBefore("\n    /**")
        assertTrue(
            "pruned emptied conversations must cancel their scheduled alarms",
            emptied.contains("cancelScheduledMessages(removedScheduled)")
        )
    }

    @Test
    fun removingScheduledRowsCancelsAlarmsAndCards() {
        val body = repo.substringAfter("private fun removeScheduledForConversations(")
            .substringBefore("private fun removeScheduledForConversationsWhere(")
        assertTrue(body.contains("DELETE FROM scheduled_messages WHERE conversation_id IN"))
        val cancel = repo.substringAfter("private fun cancelScheduledMessages(")
            .substringBefore("private fun removeScheduledForConversations(")
        assertTrue(cancel.contains("ScheduledMessageSender.cancel(context, id)"))
        assertTrue(cancel.contains("ScheduledNotifications.cancel(context, id)"))
    }

    @Test
    fun aStaleAlarmDoesNotSendForAMissingOrTrashedConversation() {
        assertTrue(
            "alarm receiver must check the row's conversation before sending",
            sender.contains("conversationByIdSuspend(row.conversationId) == null")
        )
        assertTrue(
            "stale scheduled rows must be deleted instead of sent",
            sender.contains("repo.deleteScheduledMessage(row.id)") &&
                sender.contains("ScheduledNotifications.cancel(context, id)")
        )
    }

    @Test
    fun theCancelPendingIntentMatchesTheScheduledAlarm() {
        val build = sender.substringAfter("private fun buildPendingIntent(")
            .substringBefore("companion object")
        assertTrue(
            "cancel must build the same package-bearing intent that schedule registered",
            build.contains("setPackage(context.packageName)")
        )
    }
}
