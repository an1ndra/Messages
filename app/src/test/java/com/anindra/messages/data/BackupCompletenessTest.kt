package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Backup/restore must not quietly drop data it can carry: attachments,
 * avatars, settings, group rosters/names, stars, sender labels, scheduled
 * messages, filing rules and provider links all survive the round trip.
 */
class BackupCompletenessTest {

    private val repo: String by lazy { source("data/Repository.kt") }
    private val payload: String by lazy { source("data/BackupPayload.kt") }

    private fun source(path: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/com/anindra/messages/$path") }
            .firstOrNull { it.isFile }
            ?.readText()
            ?: error("$path not found")

    private fun bodyOf(text: String, functionName: String): String {
        val start = text.indexOf("fun $functionName(")
        assertTrue("$functionName not found", start >= 0)
        var depth = 0
        var seen = false
        for (i in start until text.length) {
            when (text[i]) {
                '{' -> { depth++; seen = true }
                '}' -> { depth--; if (seen && depth == 0) return text.substring(start, i + 1) }
            }
        }
        error("unterminated $functionName")
    }

    @Test
    fun settingsPayloadRoundTripsEveryPreferenceType() {
        val values = mapOf(
            "theme_mode" to "dark",
            "notifications_enabled" to true,
            "delay_seconds" to 5,
            "last_backup_at" to 1_900_000_000_000L, // device state: excluded
            "a11y_font_scale" to 125,
            "blocked_keywords" to linkedSetOf("OTP", "loan"),
            "app_lock_enabled" to true, // device-bound: excluded
            "backup_tree_uri" to "content://old/tree", // excluded
        )
        val json = BackupPayload.encodeSettings(values)
        val back = BackupPayload.decodeSettings(json)
        assertEquals("dark", back["theme_mode"])
        assertEquals(true, back["notifications_enabled"])
        assertEquals(5, back["delay_seconds"])
        assertEquals(125, back["a11y_font_scale"])
        assertEquals(setOf("OTP", "loan"), back["blocked_keywords"])
        assertFalse("backup destination must not travel", back.containsKey("backup_tree_uri"))
        assertFalse("backup state must not travel", back.containsKey("last_backup_at"))
        assertFalse("device-bound app lock must not travel", back.containsKey("app_lock_enabled"))
    }

    @Test
    fun restoredFileNamesCannotEscapeTheDirectory() {
        assertEquals("photo.jpg", BackupPayload.safeFileName("content://a/b/photo.jpg"))
        assertEquals("evil", BackupPayload.safeFileName("../../evil"))
        assertFalse(BackupPayload.safeFileName("../..").contains('/'))
        assertFalse(BackupPayload.safeFileName("..").contains(".."))
    }

    @Test
    fun theBackupSnapshotCarriesFilesAndSettings() {
        val body = bodyOf(payload, "capture")
        assertTrue("attachments must be collected from media_uri", body.contains("SELECT DISTINCT media_uri"))
        assertTrue("group avatars must be collected", body.contains("SELECT DISTINCT group_avatar"))
        assertTrue("the owner avatar must be collected", body.contains("OWNER_PREFS"))
        assertTrue("settings must be encoded into the snapshot", body.contains("encodeSettings(settings.all)"))
        assertTrue(
            "the snapshot must be self-contained, not rely on a sidecar wal",
            payload.contains("journal_mode=DELETE")
        )
    }

    @Test
    fun restoreExtractsAndRewritesThePayload() {
        val prepare = bodyOf(payload, "prepare")
        assertTrue("files are extracted into app storage", prepare.contains("extractBlob(") && payload.contains("IMPORT_DIR"))
        assertTrue("media and avatars are rewritten by reference", payload.contains("rewriteSwappedDatabase"))
        val mergeBody = bodyOf(repo, "mergeDatabase")
        assertTrue("merged rows point at the restored media", mergeBody.contains("prepared?.mediaUris?.get(rawMedia) ?: rawMedia"))
        assertTrue("merged conversations point at the restored avatar", mergeBody.contains("prepared?.avatarPaths?.get(extras.groupAvatar)"))
        assertTrue("settings/avatar applied after a successful restore", repo.contains("BackupPayload.apply(context, prepared"))
    }

    @Test
    fun theDefaultMergeCopiesEveryChatFieldItUsedToDrop() {
        val body = bodyOf(repo, "mergeDatabase")
        listOf(
            "group_title", "group_title_custom", "group_avatar", "provider_thread_id",
            "category", "deleted_reason",
        ).forEach { field ->
            assertTrue("conversation field $field must be restored", body.contains(field))
        }
        listOf(
            "\"delivered_at\"", "\"blocked_reason\"", "\"starred\"", "\"address\"",
            "MERGE_DELIVERED_AT", "MERGE_BLOCKED_REASON", "MERGE_STARRED", "MERGE_ADDRESS",
        ).forEach { field ->
            assertTrue("message field $field must be restored", body.contains(field))
        }
    }

    @Test
    fun theDefaultMergeRestoresTheTablesItIgnored() {
        val body = bodyOf(repo, "mergeDatabase")
        assertTrue("group members must be restored", body.contains("conversation_recipients"))
        assertTrue("scheduled messages must be restored", body.contains("scheduled_messages"))
        assertTrue("filing rules must be restored", body.contains("category_rules"))
        assertTrue("provider links must be restored", body.contains("message_provider_ids"))
        assertTrue("blocked numbers must be restored", body.contains("blocked_numbers"))
    }

    @Test
    fun albumsDoNotDropTheirExtraPartsOnRestore() {
        val body = bodyOf(repo, "mergeDatabase")
        assertTrue(
            "the provider-id duplicate check must include the media URI, or the second picture of an album is refused",
            body.contains("SELECT 1 FROM messages WHERE transport=? AND sys_id=? AND (media_uri=? OR media_uri=?)")
        )
    }

    @Test
    fun theFullMergeQuerySuppliesMissingLegacyColumnsAsLiterals() {
        val v8 = setOf(
            "id", "conversation_id", "body", "timestamp", "is_me", "status",
            "media_type", "media_uri", "reactions", "sys_id",
        )
        val q = LegacyBackupSchema.messagesMergeQuery(v8)
        assertTrue(q.contains("'sms'"))
        assertTrue("trashed rows are restored too", !q.contains("WHERE deleted_at=0"))
        val cols = q.removePrefix("SELECT ").substringBefore(" FROM").split(",").map { it.trim() }
        assertEquals("''", cols[LegacyBackupSchema.MERGE_ADDRESS])
        assertEquals("0", cols[LegacyBackupSchema.MERGE_STARRED])
        assertEquals("0", cols[LegacyBackupSchema.MERGE_DELETED_AT])

        val extras = LegacyBackupSchema.conversationExtrasQuery(setOf("id", "address"))
        assertTrue(extras.contains("'manual'"))
        assertTrue(extras.contains("''"))
    }

    @Test
    fun theStreamingImporterStoresEveryAttachmentPartAndRepairsItsUri() {
        val store = bodyOf(repo, "storeImportedAttachment")
        assertTrue("the FileProvider URI must be built by FileProvider", store.contains("FileProvider.getUriForFile"))
        assertTrue("the old hand-built /mms/ path did not resolve", !store.contains("fileprovider/mms/"))
        val body = bodyOf(repo, "importStaged")
        assertTrue("all parts of a record are imported", body.contains("parts.forEachIndexed"))
        assertTrue("each part keeps its kind", body.contains("MmsSupport.mediaKind(part.mime)"))
    }
}
