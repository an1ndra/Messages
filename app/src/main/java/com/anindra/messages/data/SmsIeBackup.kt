package com.anindra.messages.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reader for backups produced by SMS Import / Export (tmo1/sms-ie).
 *
 * Two layouts are supported, matching that app's own history:
 *  - v2 (2.0.0+): a ZIP holding `messages.ndjson` — one JSON message per
 *    line — plus a `data/` directory with the MMS binary part files, which are
 *    referenced from each part's `_data` tag by filename only.
 *  - v1 (<2.0.0): a single pretty-printed JSON array of the same objects.
 *
 * Tags the exporting app adds are prefixed with `__`. Contact names
 * (`__display_name`) are deliberately ignored: this app resolves names from
 * the device contacts, so trusting a stale name would pin the wrong label.
 */
object SmsIeBackup {

    /** One media part from an sms-ie MMS record. */
    data class Attachment(
        val bytes: ByteArray,
        val mime: String,
        val name: String,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Attachment && mime == other.mime && name == other.name &&
                bytes.size == other.bytes.size
        override fun hashCode(): Int =
            ((bytes.size * 31 + mime.hashCode()) * 31 + name.hashCode())
    }

    data class Message(
        val address: String,
        val body: String,
        val timestamp: Long,
        val isMe: Boolean,
        val isMms: Boolean,
        val read: Boolean,
        val status: String,
        val imageBytes: ByteArray? = null,
        val imageMime: String = "",
        val imageName: String = "",
        /** Every media part in the record, in order (image, video, audio, …). */
        val attachments: List<Attachment> = emptyList(),
        /**
         * Everyone on the MMS thread: the sender plus every shipping address,
         * before this device's own numbers are dropped. Empty for SMS.
         */
        val recipients: List<String> = emptyList(),
        /** The exporting phone's thread id, used only to keep a group together. */
        val threadId: Long = 0
    ) {
        override fun equals(other: Any?): Boolean =
            other is Message && address == other.address && body == other.body &&
                timestamp == other.timestamp && isMe == other.isMe && isMms == other.isMms &&
                read == other.read && status == other.status &&
                imageName == other.imageName && imageMime == other.imageMime &&
                (imageBytes?.size ?: -1) == (other.imageBytes?.size ?: -1) &&
                attachments == other.attachments

        override fun hashCode(): Int {
            var result = address.hashCode()
            result = 31 * result + body.hashCode()
            result = 31 * result + timestamp.hashCode()
            result = 31 * result + isMe.hashCode()
            result = 31 * result + isMms.hashCode()
            result = 31 * result + status.hashCode()
            result = 31 * result + imageName.hashCode()
            return result
        }
    }

    data class Parsed(val messages: List<Message>, val version: Int)

    /** SMS `type` values (android.provider.Telephony.Sms.MESSAGE_TYPE_*). */
    fun smsStatus(type: Int): Pair<Boolean, String> = when (type) {
        1 -> false to "received"
        2, 3 -> true to "sent"
        4, 6 -> true to "sending"
        5 -> true to "failed"
        else -> false to "received"
    }

    /** MMS `msg_box` values (android.provider.Telephony.Mms.MESSAGE_BOX_*). */
    fun mmsStatus(box: Int): Pair<Boolean, String> = when (box) {
        1 -> false to "received"
        2 -> true to "sent"
        4 -> true to "sending"
        else -> false to "received"
    }

    /** MMS timestamps are exported in seconds while SMS uses milliseconds. */
    fun normalizeTimestamp(raw: Long, isMms: Boolean): Long {
        if (raw <= 0L) return System.currentTimeMillis()
        return if (isMms && raw < 100_000_000_000L) raw * 1000L else raw
    }

    /** [partBytes] resolves an MMS part's `_data` filename to its content. */
    fun parse(json: String, partBytes: (String) -> ByteArray? = { null }): Parsed {
        val trimmed = json.trim()
        val version: Int
        val records: List<JSONObject> = if (trimmed.startsWith("[")) {
            version = 1
            val array = JSONArray(trimmed)
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        } else {
            version = 2
            trimmed.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") && it.endsWith("}") }
                .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
                .toList()
        }
        val messages = records.mapNotNull { record -> record(record, partBytes) }
        return Parsed(messages, version)
    }

    /**
     * One record, for the streaming importer.
     *
     * Kept separate from [parse] so a 50k backup can be read a record at a time
     * instead of being turned into a list of every message before the first row
     * is written. Returns null for anything unreadable, so one damaged record
     * costs that record rather than the import.
     */
    fun record(json: String, partBytes: (String) -> ByteArray? = { null }): Message? {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return record(obj, partBytes)
    }

    private fun record(record: JSONObject, partBytes: (String) -> ByteArray?): Message? {
        val isMms = record.has("m_type") || record.has("__parts") ||
            record.has("__sender_address")
        return if (isMms) mms(record, partBytes) else sms(record)
    }

    private fun sms(record: JSONObject): Message? {
        val address = record.optString("address").trim()
        if (address.isEmpty()) return null
        val (isMe, status) = smsStatus(record.optInt("type", 1))
        return Message(
            address = address,
            body = record.optString("body"),
            timestamp = normalizeTimestamp(record.optLong("date"), isMms = false),
            isMe = isMe,
            isMms = false,
            read = record.optInt("read", 1) != 0,
            status = status
        )
    }

    private fun mms(record: JSONObject, partBytes: (String) -> ByteArray?): Message? {
        val (isMe, status) = mmsStatus(record.optInt("msg_box", 1))
        val address = mmsPeer(record, isMe)
        if (address.isEmpty()) return null
        val parts = record.optJSONArray("__parts") ?: JSONArray()

        val text = StringBuilder()
        var imageBytes: ByteArray? = null
        var imageMime = ""
        var imageName = ""
        val attachments = ArrayList<Attachment>()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val ct = MmsSupport.mime(part.optString("ct", ""))
            when {
                ct == "text/plain" -> {
                    val inline = part.optString("text")
                    val value = inline.ifBlank {
                        part.optString("_data").substringAfterLast('/')
                            .let { partBytes(it)?.toString(Charsets.UTF_8).orEmpty() }
                    }
                    if (value.isNotBlank()) {
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(value)
                    }
                }
                ct.isEmpty() || ct == "application/smil" || ct == "multipart/related" ||
                    ct == "multipart/alternative" || ct == "multipart/mixed" -> Unit
                else -> {
                    val file = part.optString("_data").substringAfterLast('/')
                    val bytes = partBytes(file) ?: continue
                    if (bytes.isEmpty()) continue
                    val name = file.ifBlank { "part_${attachments.size}.${extensionFor(ct)}" }
                    attachments += Attachment(bytes, ct, name)
                    if (imageBytes == null && MmsSupport.isImage(ct)) {
                        imageBytes = bytes
                        imageMime = ct
                        imageName = name
                    }
                }
            }
        }
        val body = text.toString().ifBlank { record.optString("sub") }
        return Message(
            address = address,
            body = body,
            timestamp = normalizeTimestamp(record.optLong("date"), isMms = true),
            isMe = isMe,
            isMms = true,
            read = record.optInt("read", 1) != 0,
            status = status,
            imageBytes = imageBytes,
            imageMime = imageMime,
            imageName = imageName,
            attachments = attachments,
            recipients = mmsParticipants(record),
            threadId = record.optLong("thread_id", 0)
        )
    }

    /**
     * Every address on an MMS thread, the sender included. A group message is
     * addressed to the same set no matter who sent it, so collecting sender and
     * shipping addresses is what lets the importer rebuild the group instead of
     * filing each member's message in their own 1:1 thread.
     */
    fun mmsParticipants(record: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        record.optJSONObject("__sender_address")
            ?.optString("address")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { out += MmsSupport.phoneAddress(it) ?: it }
        val recipients = record.optJSONArray("__recipient_addresses") ?: JSONArray()
        for (i in 0 until recipients.length()) {
            val addr = recipients.optJSONObject(i)?.optString("address")?.trim().orEmpty()
            if (addr.isNotEmpty()) out += MmsSupport.phoneAddress(addr) ?: addr
        }
        return out.toList()
    }

    /** Sent MMS carry the recipient; inbox MMS carry the sender. */
    fun mmsPeer(record: JSONObject, isMe: Boolean): String {
        val sender = record.optJSONObject("__sender_address")?.optString("address")
        if (!isMe && !sender.isNullOrBlank()) return sender.trim()
        val recipients = record.optJSONArray("__recipient_addresses")
        if (recipients != null) {
            for (i in 0 until recipients.length()) {
                val addr = recipients.optJSONObject(i)?.optString("address")
                if (!addr.isNullOrBlank()) return MmsSupport.phoneAddress(addr) ?: addr.trim()
            }
        }
        if (!sender.isNullOrBlank()) return sender.trim()
        return record.optString("address").trim()
    }

    fun extensionFor(mime: String): String = when (MmsSupport.mime(mime)) {
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/bmp" -> "bmp"
        "image/heic", "image/heif" -> "heic"
        "video/mp4" -> "mp4"
        "video/3gpp" -> "3gp"
        "video/3gpp2" -> "3g2"
        "video/webm" -> "webm"
        "video/quicktime" -> "mov"
        "video/x-matroska" -> "mkv"
        "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/aac" -> "m4a"
        "audio/mpeg" -> "mp3"
        "audio/amr" -> "amr"
        "audio/ogg" -> "ogg"
        "text/x-vcard", "text/vcard" -> "vcf"
        "image/jpeg", "image/jpg" -> "jpg"
        else -> "bin"
    }
}

/** Decides whether an sms-ie import replaces the existing history or adds to it. */
object SmsIeBackupPolicy {
    /** Restore (REPLACE) wipes the current messages first; Merge keeps them. */
    fun clearsExisting(mode: ImportMode): Boolean = mode == ImportMode.REPLACE
}

/**
 * Copes with backups written by an older build, whose `messages` table is
 * missing columns this one expects.
 *
 * A backup is only rejected earlier for not being a SQLite file at all, so a
 * merge has to cope with an old schema rather than refusing the file the user
 * actually has. A real v8 backup fails with "no such column: locked" otherwise.
 */
object LegacyBackupSchema {

    /**
     * Absent in older backups; each falls back to a constant of the same shape.
     *
     * The order matters: the caller reads these positionally and the original
     * query put transport last, so the order here is locked, sub_id, transport.
     */
    private val OPTIONAL = listOf("locked" to "0", "sub_id" to "-1", "transport" to "'sms'")

    /** Always present, in the order the caller reads them. */
    private val REQUIRED =
        listOf("conversation_id", "body", "timestamp", "is_me", "status", "media_type", "media_uri", "reactions", "sys_id")

    /**
     * Builds the SELECT from the columns the file actually has.
     *
     * A missing optional column becomes a literal, so the result set keeps its
     * shape and the caller's positional reads stay correct. Substituting the
     * column *name* instead would shift every index after it and write the wrong
     * values into the wrong fields.
     */
    fun messagesQuery(available: Set<String>): String {
        val select = (REQUIRED + OPTIONAL.map { it.first })
            .joinToString(",") { column ->
                if (column in available) column
                else OPTIONAL.first { it.first == column }.second
            }
        // deleted_at arrived with soft delete; without it nothing is in the trash.
        val where = if ("deleted_at" in available) "WHERE deleted_at=0" else ""
        return "SELECT $select FROM messages $where ORDER BY timestamp"
    }

    /**
     * Absent in backups older than the blocklist. Blocking arrived after soft
     * delete, so a backup can have `deleted_at` and still no `blocked` — the
     * reason the same literal trick is needed for conversations.
     */
    private val OPTIONAL_CONVERSATIONS = listOf("blocked" to "0", "blocked_at" to "0")

    /** Every conversation column the merge reads, before the optional tail. */
    private val REQUIRED_CONVERSATIONS = listOf(
        "id", "address", "name", "snippet", "timestamp", "unread_count",
        "last_is_me", "archived", "pinned", "draft", "draft_date", "deleted_at"
    )

    /**
     * The conversation merge's SELECT, shaped the same way as [messagesQuery]:
     * a missing optional column becomes a constant of the right type so the
     * positional reads stay put.
     */
    fun conversationsQuery(available: Set<String>): String {
        val select = (REQUIRED_CONVERSATIONS + OPTIONAL_CONVERSATIONS.map { it.first })
            .joinToString(",") { column ->
                if (column in available) column
                else OPTIONAL_CONVERSATIONS.first { it.first == column }.second
            }
        return "SELECT $select FROM conversations"
    }

    /**
     * Provider ids are meaningful only on the device that issued them.
     *
     * A backup carries them, so restoring it on the *same* phone keeps working:
     * the rows are already mirrored and must not be inserted into the provider a
     * second time. Restoring on a *different* phone is the dangerous case -- every
     * carried id refers to a row that does not exist here, and a reconcile against
     * the provider then concludes the messages were deleted and removes them.
     *
     * So a carried id is kept only if the local provider actually has it;
     * otherwise it is cleared, which leaves the row local-only until it gets
     * mirrored with a fresh id. Returns the ids to keep.
     */
    fun adoptProviderIds(carried: Collection<Long>, liveProviderIds: Set<Long>): Set<Long> =
        carried.filterTo(HashSet()) { it > 0 && it in liveProviderIds }

    /** Positional indexes of the optional columns, in the order above. */
    const val LOCKED_INDEX = 9
    const val SUB_ID_INDEX = 10
    const val TRANSPORT_INDEX = 11

    /** Same, for [conversationsQuery]. */
    const val BLOCKED_INDEX = 12
    const val BLOCKED_AT_INDEX = 13

    /**
     * The full-fidelity message SELECT used by the restore merge.
     *
     * [messagesQuery] is kept for the streaming/legacy path, but it filters
     * out trashed rows and cannot carry the columns added after it was
     * written. A restore that silently dropped stars, sender labels, delivery
     * times or trashed messages was losing user data on every merge. Absent
     * columns become the same kind of literal fallback so an old backup still
     * imports, and the trailing positions stay stable.
     */
    private val MERGE_MESSAGE_OPTIONAL = listOf(
        "media_type" to "'text'", "media_uri" to "''", "reactions" to "''",
        "sys_id" to "0", "transport" to "'sms'", "delivered_at" to "0",
        "locked" to "0", "sub_id" to "-1", "deleted_at" to "0",
        "blocked_reason" to "''", "starred" to "0", "address" to "''",
    )

    fun messagesMergeQuery(available: Set<String>): String {
        val base = listOf(
            "id", "conversation_id", "body", "timestamp", "is_me", "status",
        )
        val select = (base + MERGE_MESSAGE_OPTIONAL.map { it.first })
            .joinToString(",") { column ->
                if (column in available) column
                else MERGE_MESSAGE_OPTIONAL.firstOrNull { it.first == column }?.second ?: column
            }
        // No deleted_at filter: trashed messages are restored (and lifted out
        // of the trash, matching the direct-swap path) rather than dropped.
        return "SELECT $select FROM messages ORDER BY timestamp"
    }

    const val MERGE_ID = 0
    const val MERGE_CONVERSATION_ID = 1
    const val MERGE_BODY = 2
    const val MERGE_TIMESTAMP = 3
    const val MERGE_IS_ME = 4
    const val MERGE_STATUS = 5
    const val MERGE_MEDIA_TYPE = 6
    const val MERGE_MEDIA_URI = 7
    const val MERGE_REACTIONS = 8
    const val MERGE_SYS_ID = 9
    const val MERGE_TRANSPORT = 10
    const val MERGE_DELIVERED_AT = 11
    const val MERGE_LOCKED = 12
    const val MERGE_SUB_ID = 13
    const val MERGE_DELETED_AT = 14
    const val MERGE_BLOCKED_REASON = 15
    const val MERGE_STARRED = 16
    const val MERGE_ADDRESS = 17

    /**
     * Conversation columns beyond what [conversationsQuery] returns. Kept in
     * their own SELECT so the legacy query's indexes and tests stay intact.
     */
    private val CONVERSATION_EXTRAS = listOf(
        "deleted_reason" to "'manual'", "group_title" to "''",
        "group_title_custom" to "0", "provider_thread_id" to "0",
        "group_avatar" to "''", "category" to "''",
    )

    data class ConversationExtras(
        val deletedReason: String,
        val groupTitle: String,
        val groupTitleCustom: Int,
        val providerThreadId: Long,
        val groupAvatar: String,
        val category: String,
    )

    fun conversationExtrasQuery(available: Set<String>): String {
        val select = (listOf("id") + CONVERSATION_EXTRAS.map { it.first })
            .joinToString(",") { column ->
                if (column in available) column
                else CONVERSATION_EXTRAS.firstOrNull { it.first == column }?.second ?: column
            }
        return "SELECT $select FROM conversations"
    }
}
