package com.anindra.messages.data

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Google Messages is often the default SMS app, so its reaction notices reach
 * this app through the system SMS provider, not through SmsReceiver (#711).
 * The provider importer must apply them instead of storing an extra bubble.
 */
class ProviderReactionTest {

    private val root: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "gradle/libs.versions.toml").isFile }
            ?: error("repo root not found")
    }

    private val repo: String by lazy {
        File(root, "app/src/main/java/com/anindra/messages/data/Repository.kt").readText()
    }

    private val settings: String by lazy {
        File(root, "app/src/main/java/com/anindra/messages/data/SettingsStore.kt").readText()
    }

    @Test
    fun providerSmsImportAppliesReactionNoticesBeforeInserting() {
        val importer = repo.substringAfter("private fun importProviderSmsBlocking(")
            .substringBefore("private fun repairAlphanumericSenders")
        val parse = importer.indexOf("ReactionFallback.parse(body)")
        val apply = importer.indexOf("applyReactionToConversationBlocking(")
        val insert = importer.indexOf("INSERT INTO messages(")
        assertTrue("provider importer must parse inbound reaction notices", parse > 0)
        assertTrue("a parsed notice must be applied to its quoted message", apply > parse)
        assertTrue("the reaction path must run before storing a new bubble", insert > apply)
        assertTrue(
            "the consumed provider row must stay linked so sync does not import it again",
            importer.contains("message_provider_ids(message_id, transport, sys_id)") &&
                importer.contains("arrayOf(targetId.toString(), MmsSupport.TRANSPORT_SMS, m.sysId.toString())")
        )
        assertTrue(
            "staleness detection must keep a reaction row linked to its quoted target",
            importer.contains("ReactionFallback.matchesBody(stored.body, reaction.snippet)")
        )
    }

    @Test
    fun oldReactionBubblesAreRepairedOnceDuringSync() {
        val sync = repo.substringAfter("fun syncFromSystem()")
            .substringBefore("private data class ProviderSms")
        assertTrue(
            "sync must run the one-shot repair for already-stored notices",
            sync.contains("repairReactionNoticesBlocking()")
        )
        val repair = repo.substringAfter("private fun repairReactionNoticesBlocking(")
            .substringBefore("\n    /**")
        assertTrue("the repair must parse stored incoming SMS bodies", repair.contains("ReactionFallback.parse("))
        assertTrue(
            "the notice row's provider linkage must move to the target before deleting it",
            repair.indexOf("UPDATE message_provider_ids SET message_id=?") in
                0 until repair.indexOf("DELETE FROM messages WHERE id=?")
        )
        assertTrue(
            "the repair flag must persist in settings",
            settings.contains("KEY_REACTION_NOTICE_REPAIR_DONE") &&
                settings.contains("reactionNoticeRepairDone")
        )
        assertTrue(
            "group MMS notices need their own one-shot repair pass",
            settings.contains("KEY_REACTION_NOTICE_REPAIR_V2_DONE") &&
                settings.contains("reactionNoticeRepairV2Done") &&
                repair.contains("MmsSupport.TRANSPORT_MMS")
        )
    }

    @Test
    fun providerMmsImportAppliesGroupReactionNoticesBeforeInserting() {
        val importer = repo.substringAfter("internal fun importProviderMmsRange(")
            .substringBefore("fun importDownloadedMms(")
        val parse = importer.indexOf("ReactionFallback.parse(MessageBody.inbound(message.content.body))")
        val apply = importer.indexOf("applyReactionToConversationBlocking(")
        val insert = importer.indexOf("database.insertOrThrow(\"messages\"")
        assertTrue("MMS importer must parse text-only reaction notices", parse > 0)
        assertTrue("a parsed MMS notice must be applied to its quoted message", apply > parse)
        assertTrue("the MMS reaction path must run before storing a new bubble", insert > apply)
        assertTrue(
            "the consumed MMS provider row must stay linked so sync does not apply it twice",
            importer.contains("MmsSupport.TRANSPORT_MMS") &&
                importer.contains("message.id.toString()")
        )
        assertTrue(
            "consumed MMS reaction rows must be treated as complete on later syncs",
            importer.contains("message_provider_ids p") &&
                importer.contains("storedParts.getOrPut(cursor.getLong(0))")
        )
    }
}
