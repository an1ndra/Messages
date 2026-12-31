package com.anindra.messages.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import com.anindra.messages.sms.MmsTrace
import com.anindra.messages.sms.ScheduledMessageSender
import com.anindra.messages.sms.ScheduledNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.RandomAccessFile
import com.anindra.messages.sms.NotificationHelper
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal const val DB_NAME = "messages.db"
private const val PRE_IMPORT_BACKUP_NAME = "pre_import_backup.db"
private const val IMPORT_TEMP_NAME = "import_temp.db"
private const val RESTORE_PENDING_NAME = "restore_pending"
private const val REPLACE_PENDING_NAME = "replace_pending"

/** How long a backup snapshot may sit in the cache before it is swept. */
private const val SNAPSHOT_TTL_MS = 60L * 60L * 1000L

/** Format label for an export, which always writes the PIN container. */
private const val PIN_FORMAT = "PIN"
private const val EXPORT_MODE = "none"

/** Format label for an SMS Import / Export archive, which has no BackupFormat. */
private const val SMS_IE_FORMAT = "sms-ie"

/**
 * How a backup file is encoded.
 *
 * [RAW] is a plain SQLite database, which is what an unencrypted backup is, and
 * what most of them are. It has to be told apart from [LEGACY] before any
 * decryption is attempted, because feeding a plaintext database to the keystore
 * cipher produces garbage rather than a clean failure.
 */
enum class BackupFormat { PIN, LEGACY, RAW }
enum class ImportMode { REPLACE, MERGE }

/** Rows written per transaction while streaming a large backup. */
private const val TAG_IMPORT = "BackupImport"

/** Rows written per transaction while streaming a large backup. */
private const val IMPORT_BATCH = 500

/** How often the importer reports progress, in records. */
private const val IMPORT_PROGRESS_EVERY = 250

/** Tag for the MMS provider-import trace; see com.anindra.messages.sms.MmsTrace. */
private const val TRACE = "MmsImport"

internal const val DB_VERSION = 35

/** Unread counts are per thread, so folding two spellings of one contact sums them. */
internal fun mergedUnreadCount(primary: Int, absorbed: Int): Int =
    primary.coerceAtLeast(0) + absorbed.coerceAtLeast(0)

/** A muted duplicate survives so its Android channel (and mute) stays attached. */
internal fun preferredMergeSurvivor(
    ids: List<Long>,
    mutedIds: Set<Long>,
    defaultPrimary: Long? = null
): Long {
    val muted = ids.filter { it in mutedIds }
    if (muted.isNotEmpty()) return muted.min()
    return defaultPrimary?.takeIf { it in ids } ?: ids.min()
}

class Repository(private val context: Context) {

    private var db = Db(context)
    val settings = SettingsStore(context)
    private val dbExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val ioDispatcher = kotlinx.coroutines.Dispatchers.IO

    /** Runs the block on a single dedicated IO thread; the result is returned
     *  synchronously to the caller. Used by receiver/UI paths that need DB
     *  access but cannot suspend. The shared executor serializes writes so we
     *  never collide with concurrent [notifyChanged] listeners. */
    private val inRunOnIo = ThreadLocal<Boolean>()

    private fun <T> runOnIo(block: () -> T): T {
        // Already on the db thread (a nested call from inside a runOnIo task,
        // e.g. the MMS import's blocked-sender check): queueing behind
        // ourselves on a single-thread executor deadlocks, so run inline.
        if (inRunOnIo.get() == true) return block()
        val future = java.util.concurrent.CompletableFuture<T>()
        dbExecutor.execute {
            inRunOnIo.set(true)
            try { future.complete(block()) } catch (t: Throwable) { future.completeExceptionally(t) }
            finally { inRunOnIo.remove() }
        }
        return future.get()
    }

    @Volatile var viewedConversationId: Long = 0L

    /** Same as [runOnIo] but coroutine-friendly: suspends on the same single
     *  executor. Preferred over [runOnIo] from `viewModelScope`/composables. */
    private suspend inline fun <T> runOnIoAsync(crossinline block: () -> T): T =
        kotlinx.coroutines.withContext(ioDispatcher) {
            kotlinx.coroutines.suspendCancellableCoroutine<T> { cont ->
                dbExecutor.execute {
                    if (cont.isActive) {
                        inRunOnIo.set(true)
                        try { cont.resumeWith(kotlin.runCatching { block() }) }
                        catch (t: Throwable) { cont.resumeWith(kotlin.Result.failure(t)) }
                        finally { inRunOnIo.remove() }
                    }
                }
            }
        }

    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    private val _initialSyncDone = MutableStateFlow(settings.firstImportDone)

    /** True when the UI may skip the loading state. */
    val initialSyncDone: StateFlow<Boolean> = _initialSyncDone.asStateFlow()

    private val _initialSyncProgress = MutableStateFlow<Float?>(null)

    /** Null = idle; 0..1 = fraction imported this pass. */
    val initialSyncProgress: StateFlow<Float?> = _initialSyncProgress.asStateFlow()

    // One IO thread — overlapping onResume calls can't double-import
    private val syncExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val notifyThread = HandlerThread("repo-notify").apply { start() }
    private val notifyHandler = Handler(notifyThread.looper)
    private val notifyRunnable = Runnable {
        listeners.forEach { it() }
        onChanged?.invoke()
    }

    /**
     * Runs after the listeners whenever the data changed. The app sets this to
     * refresh the home-screen widgets, which cannot hold a flow of their own.
     */
    @Volatile
    var onChanged: (() -> Unit)? = null

    fun notifyChanged() {
        notifyHandler.removeCallbacks(notifyRunnable)
        notifyHandler.postDelayed(notifyRunnable, 100)
    }

    private fun <T> observe(block: () -> T): Flow<T> = callbackFlow {
        val update: () -> Unit = { trySend(block()) }
        listeners += update
        trySend(block())
        awaitClose { listeners.remove(update) }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

    /**
     * A group's recipients in insertion order — the order `ensureGroupTitle`
     * joined them into the generated name — so the composite avatar pairs each
     * picture with the right initial. The unit separator cannot occur in an
     * address.
     */
    private val MEMBERS_SQL =
        "COALESCE((SELECT group_concat(address, char(31)) FROM " +
            "(SELECT address FROM conversation_recipients r WHERE r.conversation_id=c.id " +
            "ORDER BY rowid)), '')"

    private fun memberList(value: String?): List<String> =
        value.orEmpty().split('\u001F').filter { it.isNotBlank() }

    /**
     * The conversations the list has already read. A screen opened from it can
     * then paint its header on the first frame: the by-id flow answers on the
     * IO dispatcher, and until it did, the chat bar showed a placeholder
     * silhouette and an empty title before swapping to the real conversation.
     */
    private val knownConversations = java.util.concurrent.ConcurrentHashMap<Long, Conversation>()

    @Volatile
    private var conversationSnapshot: List<Conversation> = emptyList()

    fun cachedConversation(id: Long): Conversation? = knownConversations[id]

    /** Last read of the inbox, used to paint saved chats on the first frame after a cold start. */
    fun cachedConversations(): List<Conversation> = conversationSnapshot

    private fun rememberConversations(rows: List<Conversation>) {
        rows.forEach { knownConversations[it.id] = it }
        conversationSnapshot = rows
    }

    /** Reads the inbox once before the first Activity composes, so a relaunch never flashes the skeleton. */
    fun warmConversationCache() {
        try {
            rememberConversations(readConversations())
        } catch (e: Exception) {
            android.util.Log.w("RepoSync", "warmConversationCache failed: ${e.message}", e)
        }
    }

    private fun readConversations(): List<Conversation> {
        val out = mutableListOf<Conversation>()
        db.readableDatabase.rawQuery(
            """SELECT c.id,c.address,c.name,c.snippet,c.timestamp,c.unread_count,c.last_is_me,
               c.archived,c.blocked,c.pinned,c.draft,c.draft_date,c.deleted_at,
               COALESCE(p.display_destination, c.address), c.group_title, c.group_avatar,
               c.category, $MEMBERS_SQL
               FROM conversations c
               LEFT JOIN participants p ON p.normalized_destination = c.address
               WHERE c.deleted_at=0 ORDER BY c.pinned DESC, c.timestamp DESC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Conversation(
                        id = c.getLong(0),
                        address = c.getString(1),
                        name = c.getString(2),
                        snippet = c.getString(3),
                        timestamp = c.getLong(4),
                        unreadCount = c.getInt(5),
                        isMe = c.getInt(6) == 1,
                        archived = c.getInt(7) == 1,
                        blocked = c.getInt(8) == 1,
                        pinned = c.getInt(9) == 1,
                        draft = c.getString(10),
                        draftDate = c.getLong(11),
                        deletedAt = c.getLong(12),
                        display = c.getString(13),
                        groupTitle = c.getString(14).orEmpty(),
                        groupAvatar = c.getString(15).orEmpty(),
                        category = c.getString(16).orEmpty(),
                        members = memberList(c.getString(17))
                    )
                )
            }
        }
        return out
    }

    fun conversations(): Flow<List<Conversation>> = observe {
        val rows = readConversations()
        rememberConversations(rows)
        rows
    }

    fun conversationByIdFlow(id: Long): Flow<Conversation?> = observe {
        var out: Conversation? = null
        db.readableDatabase.rawQuery(
            """SELECT c.id,c.address,c.name,c.snippet,c.timestamp,c.unread_count,c.last_is_me,
               c.archived,c.pinned,c.draft,c.draft_date,c.deleted_at,
               COALESCE(p.display_destination, c.address), c.group_title, c.group_avatar,
               $MEMBERS_SQL
               FROM conversations c
               LEFT JOIN participants p ON p.normalized_destination = c.address
               WHERE c.id=? AND c.deleted_at=0""",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                out = Conversation(
                    id = c.getLong(0),
                    address = c.getString(1),
                    name = c.getString(2),
                    snippet = c.getString(3),
                    timestamp = c.getLong(4),
                    unreadCount = c.getInt(5),
                    isMe = c.getInt(6) == 1,
                    archived = c.getInt(7) == 1,
                    pinned = c.getInt(8) == 1,
                    draft = c.getString(9),
                    draftDate = c.getLong(10),
                    deletedAt = c.getLong(11),
                    display = c.getString(12),
                    groupTitle = c.getString(13).orEmpty(),
                    groupAvatar = c.getString(14).orEmpty(),
                    members = memberList(c.getString(15))
                )
            }
        }
        out?.let { rememberConversations(listOf(it)) }
        out
    }

    fun trashedConversations(): Flow<List<Conversation>> = observe {
        val out = mutableListOf<Conversation>()
        db.readableDatabase.rawQuery(
            """SELECT c.id,c.address,c.name,c.snippet,c.timestamp,c.unread_count,c.last_is_me,
               c.archived,c.pinned,c.draft,c.draft_date,c.deleted_at,
               COALESCE(p.display_destination, c.address),c.deleted_reason
               FROM conversations c
               LEFT JOIN participants p ON p.normalized_destination = c.address
               WHERE c.deleted_at>0 ORDER BY c.deleted_at DESC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Conversation(
                        id = c.getLong(0),
                        address = c.getString(1),
                        name = c.getString(2),
                        snippet = c.getString(3),
                        timestamp = c.getLong(4),
                        unreadCount = c.getInt(5),
                        isMe = c.getInt(6) == 1,
                        archived = c.getInt(7) == 1,
                        pinned = c.getInt(8) == 1,
                        draft = c.getString(9),
                        draftDate = c.getLong(10),
                        deletedAt = c.getLong(11),
                        display = c.getString(12),
                        deletedReason = c.getString(13) ?: TrashReason.MANUAL
                    )
                )
            }
        }
        out
    }

    fun messages(conversationId: Long, limit: Int = Int.MAX_VALUE, offset: Int = 0): Flow<List<Message>> = observe {
        val t0 = android.os.SystemClock.uptimeMillis()
        val out = mutableListOf<Message>()
        db.readableDatabase.rawQuery(
            """SELECT id,body,timestamp,is_me,status,media_type,media_uri,reactions,locked,sub_id,
               transport,delivered_at,address,starred,sys_id FROM messages
               WHERE conversation_id=? AND deleted_at=0 ORDER BY timestamp DESC, id DESC LIMIT ? OFFSET ?""",
            arrayOf(conversationId.toString(), limit.toString(), offset.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Message(
                        id = c.getLong(0),
                        conversationId = conversationId,
                        body = c.getString(1),
                        timestamp = c.getLong(2),
                        isMe = c.getInt(3) == 1,
                        status = c.getString(4),
                        mediaType = c.getString(5),
                        mediaUri = c.getString(6),
                        reactions = parseReactions(c.getString(7)),
                        locked = c.getInt(8) == 1,
                        subId = c.getInt(9),
                        transport = c.getString(10),
                        deliveredAt = c.getLong(11),
                        address = c.getString(12).orEmpty(),
                        starred = c.getInt(13) == 1,
                        sysId = c.getLong(14)
                    )
                )
            }
        }
        android.util.Log.d(
            "ChatLoad",
            "query conv=$conversationId limit=$limit rows=${out.size} took=${android.os.SystemClock.uptimeMillis() - t0}ms"
        )
        out.reversed()
    }

    /** Media attachments exchanged in a chat, newest first (#669). */
    fun conversationAttachments(conversationId: Long): Flow<List<ConversationAttachment>> = observe {
        val out = mutableListOf<ConversationAttachment>()
        db.readableDatabase.rawQuery(
            """SELECT id,media_type,media_uri,timestamp,is_me,body FROM messages
               WHERE conversation_id=? AND deleted_at=0 AND locked=0 AND media_uri != ''
                 AND media_type IN ('image','video','audio')
               ORDER BY timestamp DESC, id DESC""",
            arrayOf(conversationId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ConversationAttachment(
                        messageId = c.getLong(0),
                        mediaType = c.getString(1),
                        mediaUri = c.getString(2),
                        timestamp = c.getLong(3),
                        isMe = c.getInt(4) == 1,
                        caption = c.getString(5).orEmpty()
                    )
                )
            }
        }
        out
    }

    /** Bookmarks or clears [ids] (#394). Returns the number of rows changed. */
    fun setStarred(ids: Collection<Long>, starred: Boolean): Int {
        if (ids.isEmpty()) return 0
        val list = ids.joinToString(",") { it.toString() }
        val changed = db.writableDatabase.compileStatement(
            "UPDATE messages SET starred=? WHERE id IN ($list) AND deleted_at=0"
        ).use { st ->
            st.bindLong(1, if (starred) 1 else 0)
            st.executeUpdateDelete()
        }
        if (changed > 0) notifyChanged()
        return changed
    }

    /**
     * Every bookmarked message, newest first, optionally narrowed to [query].
     *
     * The match rule is [MessageSearch.matchesVisible], the same one the home
     * list uses, so a locked body never surfaces and Hide links cannot be
     * bypassed here (#394).
     */
    fun starredMessages(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null,
        includeArchived: Boolean = true
    ): Flow<List<StarredMessage>> = observe {
        val out = mutableListOf<StarredMessage>()
        val like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val clauses = mutableListOf("m.starred=1", "m.deleted_at=0", "c.deleted_at=0")
        val args = mutableListOf<String>()
        if (query.isNotBlank()) {
            clauses += "m.body LIKE ? ESCAPE '\\'"
            args += like
        }
        filters?.let {
            if (it.hasAttachment) clauses += "m.media_uri != ''"
            it.beforeEndMillis?.let { end -> clauses += "m.timestamp <= ?"; args += end.toString() }
            it.afterStartMillis?.let { start -> clauses += "m.timestamp >= ?"; args += start.toString() }
        }
        db.readableDatabase.rawQuery(
            """SELECT m.id,m.conversation_id,m.body,m.timestamp,m.is_me,
               COALESCE(c.name,c.address),c.address,m.locked,c.archived
               FROM messages m JOIN conversations c ON c.id=m.conversation_id
               WHERE ${clauses.joinToString(" AND ")}
               ORDER BY m.timestamp DESC""",
            args.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                val locked = c.getInt(7) == 1
                val archived = c.getInt(8) == 1
                val body = c.getString(2)
                if ((includeArchived || !archived) &&
                    (query.isBlank() ||
                        MessageSearch.matchesVisible(body, query, locked, hideLinks))
                ) {
                    out.add(
                        StarredMessage(
                            messageId = c.getLong(0),
                            conversationId = c.getLong(1),
                            body = body,
                            timestamp = c.getLong(3),
                            isMe = c.getInt(4) == 1,
                            chatName = c.getString(5).orEmpty(),
                            address = c.getString(6).orEmpty(),
                            locked = locked,
                            archived = archived
                        )
                    )
                }
            }
        }
        out
    }

    /**
     * Conversations with at least one non-deleted message whose body contains
     * [query], case-insensitively — the home list's global message search, so a
     * word buried in an old message still surfaces its thread. Returns an empty
     * set for a blank query with no message filters.
     */
    fun conversationIdsMatchingMessage(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null
    ): Flow<Set<Long>> = observe {
        queryConversationMessageMatches(query, hideLinks, filters).keys
    }

    /**
     * Per conversation, the newest message that satisfied the home search.
     * Keys include filter-only matches whose body is locked (value null), so
     * the thread still appears but its preview falls back to the masked
     * conversation snippet instead of leaking the locked text.
     */
    fun conversationMessageMatches(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters? = null
    ): Flow<Map<Long, ConversationSearchMatch?>> = observe {
        queryConversationMessageMatches(query, hideLinks, filters)
    }

    private fun queryConversationMessageMatches(
        query: String,
        hideLinks: Boolean,
        filters: MessageSearchFilters?
    ): Map<Long, ConversationSearchMatch?> {
        val out = LinkedHashMap<Long, ConversationSearchMatch?>()
        val filtersPresent = filters?.isPresent == true
        if (query.isNotBlank() || filtersPresent) {
            val clauses = mutableListOf("deleted_at=0")
            val args = mutableListOf<String>()
            if (query.isNotBlank()) {
                // The LIKE is only a cheap prefilter: the visibility rule (a
                // locked body never surfaces, hidden links match only
                // redacted text) lives in MessageSearch, so SQL cannot
                // quietly disagree with it.
                clauses += "body LIKE ? ESCAPE '\\'"
                args += MessageSearch.likePattern(query)
            }
            filters?.let {
                if (it.hasAttachment) clauses += "media_uri != ''"
                it.beforeEndMillis?.let { end -> clauses += "timestamp <= ?"; args += end.toString() }
                it.afterStartMillis?.let { start -> clauses += "timestamp >= ?"; args += start.toString() }
            }
            db.readableDatabase.rawQuery(
                """SELECT conversation_id, id, body, is_me, locked, media_type
                   FROM messages WHERE ${clauses.joinToString(" AND ")}
                   ORDER BY id ASC""",
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val conversationId = c.getLong(0)
                    val body = c.getString(2).orEmpty()
                    val locked = c.getInt(4) == 1
                    if (query.isBlank()) {
                        if (locked) {
                            if (conversationId !in out) out[conversationId] = null
                        } else {
                            out[conversationId] = ConversationSearchMatch(
                                messageId = c.getLong(1),
                                body = previewBody(body, c.getString(5).orEmpty()),
                                isMe = c.getInt(3) == 1
                            )
                        }
                    } else if (MessageSearch.matchesVisible(body, query, locked, hideLinks)) {
                        out[conversationId] = ConversationSearchMatch(
                            messageId = c.getLong(1),
                            body = previewBody(body, c.getString(5).orEmpty()),
                            isMe = c.getInt(3) == 1
                        )
                    }
                }
            }
        }
        return out
    }

    private fun previewBody(body: String, mediaType: String): String = when {
        body.isNotEmpty() -> body
        mediaType == "image" -> "Photo"
        mediaType == "video" -> "Video"
        mediaType == "audio" -> "Voice message"
        mediaType != "text" -> "Attachment"
        else -> body
    }

    /** Ids of [conversationId]'s messages whose *visible* body matches, oldest
     *  first. An in-chat search has to reach a hit older than the loaded
     *  window — the home list surfaces the thread, so the chat must be able to
     *  reach the message. Blank query matches nothing. */
    fun messageIdsMatching(conversationId: Long, query: String, hideLinks: Boolean): Flow<List<Long>> = observe {
        val out = mutableListOf<Long>()
        if (query.isNotBlank()) {
            val like = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            db.readableDatabase.rawQuery(
                "SELECT id, body, locked FROM messages WHERE conversation_id=? AND deleted_at=0 " +
                    "AND body LIKE ? ESCAPE '\\' ORDER BY id ASC",
                arrayOf(conversationId.toString(), like)
            ).use { c ->
                while (c.moveToNext()) {
                    if (MessageSearch.matchesVisible(
                            c.getString(1).orEmpty(), query, c.getInt(2) == 1, hideLinks
                        )
                    ) out += c.getLong(0)
                }
            }
        }
        out
    }

    /**
     * How many messages sort after (are newer than) [messageId] within its
     * thread — the number of rows a pager must load to reach it. Uses the same
     * ordering as [messages] (timestamp, then id), so it matches the window the
     * chat builds.
     */
    suspend fun messageCountNewerThan(conversationId: Long, messageId: Long): Int =
        runOnIoAsync {
            var count = 0
            db.readableDatabase.rawQuery(
                """SELECT COUNT(*) FROM messages m
                   WHERE m.conversation_id=? AND m.deleted_at=0
                     AND (m.timestamp > (SELECT timestamp FROM messages WHERE id=?)
                          OR (m.timestamp = (SELECT timestamp FROM messages WHERE id=?)
                              AND m.id > ?))""",
                arrayOf(
                    conversationId.toString(),
                    messageId.toString(),
                    messageId.toString(),
                    messageId.toString()
                )
            ).use { if (it.moveToFirst()) count = it.getInt(0) }
            count
        }

    fun messageCount(conversationId: Long): Int = runOnIo {        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE conversation_id=? AND deleted_at=0",
            arrayOf(conversationId.toString())
        ).use { if (it.moveToFirst()) count = it.getInt(0) }
        count
    }

    fun totalConversationCount(): Int = runOnIo {
        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM conversations WHERE deleted_at=0", null
        ).use { if (it.moveToFirst()) count = it.getInt(0) }
        count
    }

    fun totalMessageCount(): Int = runOnIo {
        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE deleted_at=0", null
        ).use { if (it.moveToFirst()) count = it.getInt(0) }
        count
    }

    fun messageCountFlow(conversationId: Long): Flow<Int> = observe {
        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE conversation_id=? AND deleted_at=0",
            arrayOf(conversationId.toString())
        ).use { if (it.moveToFirst()) count = it.getInt(0) }
        count
    }

    /** True when two stored addresses identify the same person despite formatting
     *  differences (e.g. "+15551234567" vs "15551234567", the issue #183 case).
     *  Delegates to [AddressIdentity.samePerson]: digit-run comparison for
     *  numbers, exact (case-insensitive) match for alphanumeric sender IDs. */
    private fun samePerson(a: String, b: String): Boolean = AddressIdentity.samePerson(a, b)

    private fun matchConversationId(database: SQLiteDatabase, address: String, activeOnly: Boolean = false): Long? {
        if (address.isBlank()) return null
        val where = if (activeOnly) "WHERE deleted_at=0" else ""
        database.rawQuery("SELECT id, address FROM conversations $where", null).use { c ->
            while (c.moveToNext()) {
                if (samePerson(c.getString(1), address)) return c.getLong(0)
            }
        }
        return null
    }

    private fun findConversationForAddress(address: String, activeOnly: Boolean = false): Long? =
        matchConversationId(db.readableDatabase, address, activeOnly = activeOnly)

    /** Canonical identity for same-person checks: E.164 when the address is a
     *  valid phone number, else the address unchanged (alphanumeric sender IDs
     *  such as "A1 SRB" must never be reduced to their digits — issue #207). */
    private fun canonical(address: String): String =
        AddressIdentity.canonical(address, PhoneNumberUtils.region())

    /** Inserts/refreshes the participant row (display form, country, SIM) for a
     *  canonical address. No-op for non-phone addresses (alphanumeric senders). */
    private fun upsertParticipant(database: SQLiteDatabase, address: String, subId: Int = -1) {
        if (!PhoneNumberUtils.isLikelyPhoneNumber(address)) return
        val region = PhoneNumberUtils.region()
        val e164 = PhoneNumberUtils.toE164(address, region) ?: return
        val display = PhoneNumberUtils.displayFor(e164, region)
        val country = PhoneNumberUtils.regionFor(e164)
        // UPDATE, then INSERT when nothing matched — not `INSERT … ON CONFLICT
        // DO UPDATE`. Upsert needs SQLite 3.24 and Android 10 ships 3.22, where
        // that statement is a syntax error: the migration runs on a background
        // thread at startup, so the mistake took the whole process down on the
        // first launch of any installation that had message history.
        val refreshed = ContentValues().apply {
            put("send_destination", e164)
            put("display_destination", display)
            put("country_code", country)
            put("sub_id", subId)
        }
        if (database.update("participants", refreshed, "normalized_destination=?", arrayOf(e164)) > 0) {
            return
        }
        val inserted = ContentValues().apply {
            put("normalized_destination", e164)
            put("send_destination", e164)
            put("display_destination", display)
            put("comparable_destination", e164.lowercase())
            put("country_code", country)
            put("sub_id", subId)
        }
        try {
            database.insertOrThrow("participants", null, inserted)
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            // Another writer inserted the row between the two statements; the
            // row that exists now is the one to refresh.
            database.update("participants", refreshed, "normalized_destination=?", arrayOf(e164))
        }
    }

    /**
     * The conversation for [address], creating a private one if there is none.
     *
     * Used by the new-chat picker: picking a person means messaging *them*, so
     * a group that happens to carry their address is never the answer.
     */
    fun getOrCreateConversation(address: String, displayName: String? = null): Long =
        getOrCreateConversationBlocking(address, displayName, privateOnly = true)

    fun getOrCreateConversationBlocking(
        address: String,
        displayName: String? = null,
        subId: Int = -1,
        kind: InboundKind = InboundKind.NORMAL,
        privateOnly: Boolean = false
    ): Long = runOnIo {
        // Store one canonical spelling per person: every incoming spelling
        // (E.164, national, formatted) maps to the same conversation row.
        val target = canonical(address).ifEmpty { address }
        var convoId = -1L
        // A 1:1 wins outright: a group started from this chat carries the same
        // address, and the private thread is the older, intended destination.
        //
        // `privateOnly` additionally forbids settling for a group. It is what
        // the new-chat picker needs: someone who only appears inside "Roadtrip"
        // has no private thread to find, and without this the query below still
        // returned that group -- ORDER BY puts groups last, but LIMIT 1 takes
        // one when there is nothing better. Inbound keeps the looser rule,
        // where a text from a group member with no 1:1 of their own belongs in
        // the group.
        val singleRecipient =
            "(SELECT count(*) FROM conversation_recipients r WHERE r.conversation_id=c.id)=1"
        db.writableDatabase.rawQuery(
            """SELECT c.id FROM conversations c
               WHERE c.address=? AND c.deleted_at=0
                 ${if (privateOnly) "AND $singleRecipient " else ""}
               ORDER BY $singleRecipient DESC, c.id ASC
               LIMIT 1""",
            arrayOf(target)
        ).use { c -> if (c.moveToFirst()) convoId = c.getLong(0) }
        if (convoId == -1L) {
            // A person whose thread is in Trash must start a fresh chat on their
            // next message. Only blocked traffic may land in the trashed row.
            val mayReuseTrashed =
                !privateOnly && InboundIngest.mayReuseTrashedConversation(kind)
            val alt = findConversationForAddress(target, activeOnly = !mayReuseTrashed)
            if (alt != null && (!privateOnly || recipientCountBlocking(alt) <= 1)) convoId = alt
        }

        if (convoId == -1L) {
            val cv = ContentValues().apply {
                put("address", target)
                put("name", displayName ?: contactNameFor(target) ?: target)
            }
            convoId = db.writableDatabase.insert("conversations", null, cv)
            upsertParticipant(db.writableDatabase, target, subId)
            // Every conversation needs its own address as a recipient, or adding
            // a second person would build a group that drops the original.
            if (convoId > 0) {
                db.writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                    arrayOf<Any>(convoId, target)
                )
            }
            notifyChanged()
        }
        convoId
    }

    /**
     * Starts a **new** group thread with [addresses], rather than turning the
     * conversation they were added from into one.
     *
     * Adding people used to mutate the conversation in place, which silently
     * moved the whole private history with Sarah into the group — so a group
     * created from a 1:1 began as that conversation, history and all. A group
     * is a new thread that starts empty; the 1:1 stays exactly as it was.
     *
     * Both rows carry the same `conversations.address`, which is safe because
     * inbound attribution already resolves a 1:1 with the sender ahead of any
     * group (see [conversationForInbound]).
     *
     * Returns the new conversation id, or -1 if it could not be created.
     */
    /**
     * Creates a group from the New group picker: no 1:1 conversation exists
     * yet, so the first address becomes the thread's primary and everyone else
     * a recipient. A 1:1 with the first person is left untouched.
     */
    fun createGroup(addresses: List<String>): Long = runOnIo {
        val wanted = addresses.map { canonical(it).ifEmpty { it.trim() } }
            .filter { it.isNotEmpty() }
            .distinct()
        if (wanted.size < 2) return@runOnIo -1L
        val primary = wanted.first()
        val cv = ContentValues().apply {
            put("address", primary)
            put("name", "")
            put("snippet", "")
            put("timestamp", System.currentTimeMillis())
            put("last_is_me", 0)
        }
        val newId = db.writableDatabase.insert("conversations", null, cv)
        if (newId <= 0) return@runOnIo -1L
        for (a in wanted) {
            upsertParticipant(db.writableDatabase, a)
            db.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                arrayOf<Any>(newId, a)
            )
        }
        ensureGroupTitle(newId)
        notifyChanged()
        newId
    }

    fun createGroupFrom(conversationId: Long, addresses: List<String>): Long = runOnIo {
        val primaryRow = db.readableDatabase.rawQuery(
            "SELECT address, name FROM conversations WHERE id=?", arrayOf(conversationId.toString())
        ).use { c ->
            if (c.moveToFirst()) (c.getString(0) ?: "") to (c.getString(1) ?: "") else null
        } ?: return@runOnIo -1L
        val primary = primaryRow.first
        val wanted = addresses.map { it.trim() }
            .filter { it.isNotEmpty() && it != primary }
            .distinct()
        if (wanted.isEmpty()) return@runOnIo -1L

        val target = canonical(primary).ifEmpty { primary }
        val cv = ContentValues().apply {
            put("address", target)
            put("name", primaryRow.second)
            put("snippet", "")
            put("timestamp", System.currentTimeMillis())
            put("last_is_me", 0)
        }
        val newId = db.writableDatabase.insert("conversations", null, cv)
        if (newId <= 0) return@runOnIo -1L
        upsertParticipant(db.writableDatabase, target)
        db.writableDatabase.execSQL(
            "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
            arrayOf<Any>(newId, target)
        )
        for (a in wanted) {
            val t = canonical(a).ifEmpty { a }
            upsertParticipant(db.writableDatabase, t)
            db.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                arrayOf<Any>(newId, t)
            )
        }
        ensureGroupTitle(newId)
        notifyChanged()
        newId
    }

    suspend fun conversationByIdSuspend(id: Long): Conversation? = runOnIoAsync {
        var found: Conversation? = null
        db.readableDatabase.rawQuery(
            """SELECT c.id,c.address,c.name,c.snippet,c.timestamp,c.unread_count,c.last_is_me,
               c.archived,c.pinned,c.draft,c.draft_date,
               COALESCE(p.display_destination, c.address), c.group_title, c.group_avatar,
               $MEMBERS_SQL
               FROM conversations c
               LEFT JOIN participants p ON p.normalized_destination = c.address
               WHERE c.id=? AND c.deleted_at=0""",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) found = Conversation(
                id = c.getLong(0),
                address = c.getString(1),
                name = c.getString(2),
                snippet = c.getString(3),
                timestamp = c.getLong(4),
                unreadCount = c.getInt(5),
                isMe = c.getInt(6) == 1,
                archived = c.getInt(7) == 1,
                pinned = c.getInt(8) == 1,
                draft = c.getString(9),
                draftDate = c.getLong(10),
                display = c.getString(11),
                groupTitle = c.getString(12).orEmpty(),
                groupAvatar = c.getString(13).orEmpty(),
                members = memberList(c.getString(14))
            )
        }
        found?.let { rememberConversations(listOf(it)) }
        found
    }

    /**
     * Who a conversation goes to, primary recipient first. Falls back to the
     * conversation's own `address` so a conversation with no rows here (a
     * brand-new one, or one predating the migration) still sends somewhere.
     */
    suspend fun conversationRecipients(conversationId: Long): List<String> =
        runOnIoAsync { recipientsBlocking(conversationId) }

    /** True once a conversation has more than one recipient. */
    suspend fun isGroup(conversationId: Long): Boolean =
        runOnIoAsync { recipientsBlocking(conversationId).size > 1 }

    private fun recipientsBlocking(conversationId: Long): List<String> {
        val out = mutableListOf<String>()
        db.readableDatabase.rawQuery(
            "SELECT address FROM conversation_recipients WHERE conversation_id=? ORDER BY rowid",
            arrayOf(conversationId.toString())
        ).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        if (out.isEmpty()) {
            db.readableDatabase.rawQuery(
                "SELECT address FROM conversations WHERE id=?", arrayOf(conversationId.toString())
            ).use { c -> if (c.moveToFirst()) out += c.getString(0) }
        }
        return out.filter { it.isNotBlank() }.distinct()
    }

    /**
     * Adds [addresses] to the conversation, keeping its primary recipient.
     * Returns the addresses that were not already on the conversation.
     */
    suspend fun addParticipants(conversationId: Long, addresses: List<String>): List<String> =
        runOnIoAsync {
            val existing = recipientsBlocking(conversationId).toMutableSet()
            val added = mutableListOf<String>()
            for (raw in addresses) {
                val address = raw.trim()
                if (address.isEmpty()) continue
                upsertParticipant(db.writableDatabase, address)
                if (!existing.add(address)) continue
                added += address
                db.writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                    arrayOf<Any>(conversationId, address)
                )
            }
            // A conversation that somehow lost its own recipient row would
            // otherwise become a group that no longer sends to its original
            // address, so put it back before anything else.
            val primary = db.readableDatabase.rawQuery(
                "SELECT address FROM conversations WHERE id=?", arrayOf(conversationId.toString())
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (primary != null && primary !in existing && added.isNotEmpty()) {
                db.writableDatabase.execSQL(
                    "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                    arrayOf<Any>(conversationId, primary)
                )
            }
            if (added.isNotEmpty()) {
                ensureGroupTitle(conversationId)
                notifyChanged()
            }
            added
        }

    /**
     * Gives a group its default name from its members. A name the user typed is
     * left alone; an automatic one is recomputed so it grows when someone is
     * added. A 1:1 conversation keeps its contact name.
     */
    private fun ensureGroupTitle(conversationId: Long) {
        val members = recipientsBlocking(conversationId)
        if (members.size <= 1) return
        val custom = db.readableDatabase.rawQuery(
            "SELECT group_title_custom FROM conversations WHERE id=?", arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) c.getInt(0) == 1 else false }
        if (custom) return
        // AOSP's own format: every member's name, joined with ", " (no "+N"
        // and no "+" separator, which read as part of the next phone number).
        val title = members.joinToString(", ") { contactNameFor(it) ?: it }
        db.writableDatabase.update(
            "conversations",
            ContentValues().apply { put("group_title", title) },
            "id=?", arrayOf(conversationId.toString())
        )
    }

    /**
     * Where an inbound SMS from [address] belongs, or null when the caller
     * should create a 1:1 thread.
     *
     * A 1:1 with this sender always wins: if the user has a private thread with
     * them, a text from them almost certainly means that thread, not a group.
     * Failing that, the message goes to their group, but only when exactly one
     * group is possible -- an SMS names a sender, never a conversation, so this
     * refuses to guess between two.
     */
    suspend fun conversationForInbound(address: String): Long? =
        runOnIoAsync { conversationForInboundBlocking(address) }

    fun conversationForInboundBlocking(address: String): Long? =
        conversationIdForAddressBlocking(address) ?: soleGroupBlocking(address)

    /**
     * The conversation a provider MMS thread belongs to, creating it when the
     * thread is new (#448).
     *
     * A group MMS is not addressed to one person, so routing it by its sender —
     * which is all an SMS can offer — filed it in that sender's private chat and
     * fused every group they were in. The provider already carries the answer:
     * `TelephonyMmsStore` groups a send and a receive alike on the participant
     * set, so the thread is the conversation. Same rule as QKSMS, Fossify and
     * AOSP; see [ThreadRouting].
     *
     * [participants] and [sender] are the provider's own spellings; both are
     * canonicalised here so a formatting difference cannot create a second
     * group. Returns the live conversation, never -1.
     */
    fun conversationForProviderThreadBlocking(
        threadId: Long,
        participants: List<String>,
        sender: String,
        subId: Int = -1
    ): Long {
        val members = participants.map { canonical(it).ifEmpty { it.trim() } }
            .filter { it.isNotBlank() }
            // A thread another app created may list this device among its
            // members; sending to ourselves would be a message to ourselves.
            .filterNot { member -> ownNumbersBlocking().any { AddressIdentity.samePerson(it, member) } }
            .distinct()
        val primary = canonical(sender).ifEmpty { sender.trim() }
        // One member is a private MMS; it keeps the existing rules, including
        // the 1:1-wins tie-break and the trash restore.
        if (members.size <= 1) {
            return conversationForInboundBlocking(primary)
                ?: createConversationBlocking(primary, subId, listOf(primary), 0)
        }
        if (threadId > 0) {
            conversationIdForProviderThreadBlocking(threadId)?.let { existing ->
                // A new message from a thread the user deleted brings it back,
                // exactly as an inbound SMS does (InboundIngest).
                restoreConversationBlocking(existing)
                adoptThreadBlocking(existing, threadId, missingMembers(members, existing))
                return existing
            }
        }
        val candidates = threadCandidatesBlocking()
        return when (val route = ThreadRouting.route(threadId, members, candidates)) {
            is ThreadRouting.Route.Adopt -> {
                adoptThreadBlocking(route.conversationId, threadId, route.missing)
                route.conversationId
            }
            is ThreadRouting.Route.Create ->
                createConversationBlocking(primary, subId, members, threadId)
        }
    }

    /** This device's own numbers, so a provider thread that lists us is read as
     *  the people in it rather than as a group that includes ourselves. */
    private fun ownNumbersBlocking(): List<String> = runCatching {
        SimCards.load(context).mapNotNull { it.number?.takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList())

    /** Every live conversation as something [ThreadRouting] can match against. */
    private fun threadCandidatesBlocking(): List<ThreadRouting.Candidate> {
        val recipients = mutableMapOf<Long, MutableList<String>>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, address FROM conversation_recipients", null
        ).use { c ->
            val idIdx = c.getColumnIndex("conversation_id")
            val addrIdx = c.getColumnIndex("address")
            while (c.moveToNext()) {
                recipients.getOrPut(c.getLong(idIdx)) { mutableListOf() } += c.getString(addrIdx)
            }
        }
        val out = mutableListOf<ThreadRouting.Candidate>()
        db.readableDatabase.rawQuery(
            "SELECT id, provider_thread_id FROM conversations WHERE deleted_at=0", null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += ThreadRouting.Candidate(
                    conversationId = id,
                    providerThreadId = c.getLong(1),
                    recipients = recipients[id].orEmpty()
                )
            }
        }
        return out
    }

    /** The conversation stamped with [threadId], deleted ones included: a trashed
     *  thread is restored rather than duplicated, and the unique index would not
     *  let a second row hold the id anyway. */
    private fun conversationIdForProviderThreadBlocking(threadId: Long): Long? {
        if (threadId <= 0) return null
        var found: Long? = null
        db.readableDatabase.rawQuery(
            "SELECT id FROM conversations WHERE provider_thread_id=? LIMIT 1",
            arrayOf(threadId.toString())
        ).use { c -> if (c.moveToFirst()) found = c.getLong(0) }
        return found
    }

    private fun restoreConversationBlocking(conversationId: Long) {
        val restored = db.writableDatabase.update(
            "conversations",
            ContentValues().apply {
                put("deleted_at", 0)
                put("archived", 0)
            },
            "id=? AND deleted_at>0",
            arrayOf(conversationId.toString())
        )
        if (restored > 0) notifyChanged()
    }

    /** Stamps [threadId] on a conversation that earned it, and adds members the
     *  thread has and the conversation does not. */
    private fun adoptThreadBlocking(conversationId: Long, threadId: Long, missing: List<String>) {
        if (threadId > 0) {
            db.writableDatabase.execSQL(
                "UPDATE conversations SET provider_thread_id=? WHERE id=? AND provider_thread_id=0",
                arrayOf(threadId, conversationId)
            )
        }
        if (missing.isEmpty()) return
        val added = mutableListOf<String>()
        for (address in missing) {
            val clean = address.trim()
            if (clean.isEmpty()) continue
            upsertParticipant(db.writableDatabase, clean)
            db.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                arrayOf<Any>(conversationId, clean)
            )
            added += clean
        }
        if (added.isNotEmpty()) {
            ensureGroupTitle(conversationId)
            notifyChanged()
        }
    }

    private fun missingMembers(members: List<String>, conversationId: Long): List<String> {
        val held = recipientsBlocking(conversationId).map { canonical(it).ifEmpty { it } }.toSet()
        return members.filter { it !in held }
    }

    /**
     * A conversation for a provider thread that has none yet. [members] includes
     * the primary address, and the primary is written first so the chat's own
     * address still names the thread it was found by.
     */
    private fun createConversationBlocking(
        primary: String,
        subId: Int,
        members: List<String>,
        threadId: Long
    ): Long {
        val cv = ContentValues().apply {
            put("address", primary)
            put("name", contactNameFor(primary) ?: primary)
            if (threadId > 0) put("provider_thread_id", threadId)
        }
        val id = db.writableDatabase.insertOrThrow("conversations", null, cv)
        upsertParticipant(db.writableDatabase, primary, subId)
        val ordered = listOf(primary) + members.filter { it != primary }
        for (address in ordered.distinct()) {
            upsertParticipant(db.writableDatabase, address, subId)
            db.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                arrayOf<Any>(id, address)
            )
        }
        ensureGroupTitle(id)
        notifyChanged()
        return id
    }

    /** How many groups exist, and the newest one's thread — for Diagnostics. */
    suspend fun groupFacts(): GroupFacts = runOnIoAsync { groupFactsBlocking() }

    /** [avatar] is true when the newest group has a picture of its own. */
    data class GroupFacts(val chats: Int, val thread: Long, val members: Int, val avatar: Boolean)

    fun groupFactsBlocking(): GroupFacts {
        var total = 0
        var thread = 0L
        var members = 0
        var avatar = false
        db.readableDatabase.rawQuery(
            """SELECT c.id, c.provider_thread_id,
                      (SELECT COUNT(*) FROM conversation_recipients r WHERE r.conversation_id=c.id),
                      c.group_avatar
               FROM conversations c
               WHERE c.deleted_at=0
                 AND (SELECT COUNT(*) FROM conversation_recipients r WHERE r.conversation_id=c.id)>1
               ORDER BY c.timestamp DESC LIMIT 1""",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                thread = c.getLong(1)
                members = c.getInt(2)
                avatar = c.getString(3).orEmpty().isNotBlank()
            }
        }
        db.readableDatabase.rawQuery(
            """SELECT COUNT(*) FROM conversations c WHERE c.deleted_at=0
               AND (SELECT COUNT(*) FROM conversation_recipients r WHERE r.conversation_id=c.id)>1""",
            null
        ).use { c -> if (c.moveToFirst()) total = c.getInt(0) }
        return GroupFacts(total, thread, members, avatar)
    }

    /**
     * The address a conversation row is keyed on. A published bubble shortcut
     * is identified only by its conversation id, so this is how a contact edit
     * finds the picture it has to redraw (#441).
     */
    fun addressForConversationBlocking(conversationId: Long): String? {
        var address: String? = null
        db.readableDatabase.rawQuery(
            "SELECT address FROM conversations WHERE id=?", arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) address = c.getString(0) }
        return address
    }

    /**
     * The conversation [address] names, or null when there is none.
     *
     * A group started from a 1:1 shares its primary contact's address, so this
     * may match more than one row. The single-recipient thread wins: it is the
     * private chat that predates the group, and a bare SMS from that person
     * means it rather than the group.
     */
    private fun conversationIdForAddressBlocking(address: String): Long? {
        var id: Long? = null
        db.readableDatabase.rawQuery(
            """SELECT c.id FROM conversations c
               WHERE c.address=? AND c.deleted_at=0
               ORDER BY (SELECT count(*) FROM conversation_recipients r
                          WHERE r.conversation_id=c.id)=1 DESC, c.id ASC
               LIMIT 1""",
            arrayOf(address)
        ).use { c -> if (c.moveToFirst()) id = c.getLong(0) }
        return id ?: matchConversationId(db.readableDatabase, address, activeOnly = true)
    }

    /**
     * The one group conversation [address] belongs to, or null if ambiguous.
     *
     * Compared by canonical identity rather than by string: the network can
     * deliver an address with or without a leading '+', and an exact match would
     * silently fail to attribute those messages.
     */
    fun soleGroupBlocking(address: String): Long? {
        val groups = mutableMapOf<Long, MutableList<String>>()
        db.readableDatabase.rawQuery(
            """SELECT r.conversation_id, r.address FROM conversation_recipients r
               JOIN conversations c ON c.id = r.conversation_id
               WHERE c.deleted_at = 0""",
            null
        ).use { c ->
            val idIdx = c.getColumnIndex("conversation_id")
            val addrIdx = c.getColumnIndex("address")
            while (c.moveToNext()) {
                groups.getOrPut(c.getLong(idIdx)) { mutableListOf() } += c.getString(addrIdx)
            }
        }
        return groups
            .filter { (_, members) -> members.size > 1 }
            .filter { (_, members) -> members.any { samePerson(it, address) } }
            .keys
            .singleOrNull()
    }

    /** How many people are in [conversationId]; 1 means it is a private chat. */
    fun recipientCountBlocking(conversationId: Long): Int =
        db.readableDatabase.rawQuery(
            "SELECT count(*) FROM conversation_recipients WHERE conversation_id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** A group's own name, or blank when the conversation is 1:1. */
    fun groupTitleBlocking(conversationId: Long): String =
        db.readableDatabase.rawQuery(
            "SELECT group_title FROM conversations WHERE id=?", arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }

    /** The picture a group chose, as a path in this app's files dir, or blank. */
    fun groupAvatarBlocking(conversationId: Long): String =
        db.readableDatabase.rawQuery(
            "SELECT group_avatar FROM conversations WHERE id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }

    /** Stores or clears the group's picture. */
    suspend fun setGroupAvatar(conversationId: Long, path: String) = runOnIoAsync {
        db.writableDatabase.update(
            "conversations",
            ContentValues().apply { put("group_avatar", path) },
            "id=?", arrayOf(conversationId.toString())
        )
        notifyChanged()
    }

    /** Renames a group. Blank input clears it, restoring the default. */
    suspend fun setGroupTitle(conversationId: Long, title: String) = runOnIoAsync {
        val clean = title.trim()
        db.writableDatabase.update(
            "conversations",
            ContentValues().apply {
                put("group_title", clean)
                // A typed name must survive a later add; a blank one hands the
                // name back to the members.
                put("group_title_custom", if (clean.isEmpty()) 0 else 1)
            },
            "id=?", arrayOf(conversationId.toString())
        )
        if (clean.isEmpty()) ensureGroupTitle(conversationId)
        notifyChanged()
    }

    /**
     * Drops [address] from the conversation. The last remaining recipient
     * cannot be removed, so a conversation always has somewhere to send.
     * Returns true when a row was actually deleted.
     */
    suspend fun removeParticipant(conversationId: Long, address: String): Boolean =
        runOnIoAsync {
            if (recipientsBlocking(conversationId).size <= 1) return@runOnIoAsync false
            val removed = db.writableDatabase.delete(
                "conversation_recipients", "conversation_id=? AND address=?",
                arrayOf(conversationId.toString(), address)
            )
            if (removed > 0) notifyChanged()
            removed > 0
        }

    /** Stores a text message as 'sending'; SmsStatusReceiver confirms the final state. */
    fun sendText(conversationId: Long, body: String, subId: Int = -1): Message? {
        val now = System.currentTimeMillis()
        val clean = MessageBody.normalize(body)
        val cv = ContentValues().apply {
            put("conversation_id", conversationId)
            put("body", clean)
            put("timestamp", now)
            put("is_me", 1)
            put("status", "sending")
            put("media_type", "text")
            put("transport", MmsSupport.TRANSPORT_SMS)
            put("sub_id", subId)
        }
        val id = db.writableDatabase.insertOrThrow("messages", null, cv)
        touchConversation(conversationId, clean, now, isMe = true)
        return Message(id, conversationId, clean, now, true, "sending", subId = subId)
    }

    /**
     * Stores a text message that will leave as an MMS.
     *
     * A group text has to be one message to the whole group, or the recipients
     * never see a group and their replies come back private (#448). The row is
     * stored as MMS up front so [linkMmsRow], the status receiver and the
     * provider import all treat it as the one message it will be; [sendText]
     * stays the SMS path.
     */
    fun sendTextAsMms(conversationId: Long, body: String, subId: Int = -1): Message? {
        val now = System.currentTimeMillis()
        val clean = MessageBody.normalize(body)
        val cv = ContentValues().apply {
            put("conversation_id", conversationId)
            put("body", clean)
            put("timestamp", now)
            put("is_me", 1)
            put("status", "sending")
            put("media_type", "text")
            put("media_uri", "")
            put("transport", MmsSupport.TRANSPORT_MMS)
            put("sub_id", subId)
        }
        val id = db.writableDatabase.insertOrThrow("messages", null, cv)
        touchConversation(conversationId, clean, now, isMe = true)
        return Message(id, conversationId, clean, now, true, "sending", subId = subId)
    }

    fun sendMedia(conversationId: Long, mediaType: String, uri: String, caption: String = ""): Message? =
        sendMediaAlbum(conversationId, listOf(mediaType), listOf(uri), caption).firstOrNull()

    /**
     * Stores one message per attachment under a single conversation entry.
     *
     * They are one message to the user: the send path links every row to the
     * same provider MMS, and [com.anindra.messages.ui.ChatRow.foldAlbums] draws
     * them as one bubble (#364). Only the first row carries the caption, which
     * is where the album reads it from.
     */
    fun sendMediaAlbum(
        conversationId: Long,
        mediaTypes: List<String>,
        uris: List<String>,
        caption: String = ""
    ): List<Message> {
        if (uris.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        val clean = MessageBody.normalize(caption)
        val out = ArrayList<Message>(uris.size)
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            uris.forEachIndexed { index, uri ->
                val kind = mediaTypes.getOrNull(index) ?: "image"
                val body = if (index == 0) clean else ""
                val cv = ContentValues().apply {
                    put("conversation_id", conversationId)
                    put("body", body)
                    put("timestamp", now)
                    put("is_me", 1)
                    put("status", "sending")
                    put("media_type", kind)
                    put("media_uri", uri)
                    put("transport", MmsSupport.TRANSPORT_SMS)
                }
                val id = database.insertOrThrow("messages", null, cv)
                out.add(Message(id, conversationId, body, now, true, "sending", kind, uri))
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        val firstKind = mediaTypes.firstOrNull() ?: "image"
        touchConversation(conversationId, MmsSupport.previewFor(firstKind), now, isMe = true)
        return out
    }

    /**
     * Points a sent attachment at the copy the provider holds for it.
     *
     * [sendMedia] stores the URI the picker (or the recorder) returned. That
     * grant lasts only as long as the app's process — a camera/voice file in
     * `cacheDir` is not even readable through the picker URI after a restart —
     * so after the app is closed and reopened the bubble has nothing to read and
     * shows an empty box. The provider's own copy of the attachment (the part of
     * the outbox row) is readable by the default SMS app for as long as the
     * message exists, and it is the same place a received or imported MMS
     * picture is read from.
     */
    /**
     * Points every row of an outgoing album — pictures or a voice note — at its
     * own part of the outbox row.
     *
     * Order, not media type, is what matches a row to a part: every picture of a
     * three-picture MMS has `ct=image/...`, so picking the first image for each
     * row left all three bubbles showing the same picture (#364). The builder
     * writes the parts in the order the rows were staged, and the provider
     * returns them in `seq` order.
     */
    fun adoptProviderMediaRows(outboxRowId: Long, messageIds: List<Long>) {
        if (outboxRowId <= 0 || messageIds.isEmpty()) return
        val partIds = runCatching {
            context.contentResolver.query(
                android.net.Uri.parse("content://mms/$outboxRowId/part"),
                arrayOf("_id", "ct"), null, null, "seq ASC, _id ASC"
            )?.use { c ->
                val ids = mutableListOf<Long>()
                while (c.moveToNext()) {
                    val mime = c.getString(1).orEmpty()
                    if (MmsSupport.isMediaPart(mime)) { // image/video/audio/vCard all adopt; a filtered list misaligns mixed albums by index
                        ids.add(c.getLong(0))
                    }
                }
                ids
            }
        }.getOrNull().orEmpty()
        if (partIds.isEmpty()) return
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            messageIds.forEachIndexed { index, messageId ->
                val partId = partIds.getOrNull(index) ?: return@forEachIndexed
                database.execSQL(
                    "UPDATE messages SET media_uri=? WHERE id=?",
                    arrayOf<Any?>(MmsSupport.partUri(partId), messageId)
                )
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    /**
     * Links an app message to the provider row it is being sent as.
     *
     * [sendMedia] stores the message with no `sys_id`, and a sent MMS reaches
     * the provider's sent box, where [importProviderMms] would import it as a
     * second message (the same picture twice in the chat). Recording the
     * provider row here makes the next sync recognise it as already present.
     *
     * The mapping table is written too, not just the column: this app reads it
     * for chat deletion and for import dedupe, so a link that only filled the
     * column would fix the duplicate on screen and then leak the provider row
     * back as a fresh 1:1 after the chat was deleted.
     */
    fun linkMmsRow(messageId: Long, sysId: Long) {
        if (messageId <= 0 || sysId <= 0) return
        db.writableDatabase.execSQL(
            "UPDATE messages SET sys_id=?, transport=? WHERE id=?",
            arrayOf<Any?>(sysId, MmsSupport.TRANSPORT_MMS, messageId)
        )
        runCatching {
            db.writableDatabase.execSQL(
                """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                   VALUES(?,?,?)""",
                arrayOf<Any?>(messageId, MmsSupport.TRANSPORT_MMS, sysId)
            )
        }.onFailure {
            MmsTrace.w(TRACE, "could not record provider row $sysId for message $messageId", it)
        }
        notifyChanged()
    }

    /**
     * Undoes [linkMmsRow] when the platform refused the hand-off.
     *
     * The stack deletes the outbox row after a refusal, so leaving the app
     * message pointing at it would make Retry read a dead part URI and could
     * hide a later provider row that reused the id (#364).
     */
    fun unlinkMmsRow(messageId: Long, sysId: Long) {
        if (messageId <= 0 || sysId <= 0) return
        db.writableDatabase.execSQL(
            "UPDATE messages SET sys_id=0 WHERE id=? AND sys_id=?",
            arrayOf<Any?>(messageId, sysId)
        )
        runCatching {
            db.writableDatabase.execSQL(
                "DELETE FROM message_provider_ids WHERE message_id=? AND transport=? AND sys_id=?",
                arrayOf<Any?>(messageId, MmsSupport.TRANSPORT_MMS, sysId)
            )
        }.onFailure {
            MmsTrace.w(TRACE, "could not drop provider row $sysId for message $messageId", it)
        }
        notifyChanged()
    }

    private fun touchConversation(conversationId: Long, snippet: String, ts: Long, isMe: Boolean) {
        db.writableDatabase.execSQL(
            "UPDATE conversations SET snippet=?,timestamp=?,unread_count=0,last_is_me=?,deleted_at=0 WHERE id=?",
            arrayOf<Any?>(snippet, ts, if (isMe) 1 else 0, conversationId)
        )
        notifyChanged()
    }

    /** Store an incoming SMS. Returns conversation id. [sysId] links the row to
     *  its system-provider copy so the next sync skips it instead of duplicating.
     *  [subId] is the SIM subscription id for dual-SIM display. */
    fun receiveMessage(
        address: String,
        body: String,
        sysId: Long = 0L,
        subId: Int = -1,
        markUnread: Boolean = true
    ): Long {
        val now = System.currentTimeMillis()
        val clean = MessageBody.inbound(body)
        val convoId = conversationForInboundBlocking(address)
            ?: getOrCreateConversationBlocking(address, null, subId)

        db.writableDatabase.execSQL(
            """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,sys_id,transport,sub_id,address)
               VALUES(?,?,?,?,?,?,?,?,?)""",
            arrayOf<Any?>(
                convoId, clean, now, 0, "received", sysId, MmsSupport.TRANSPORT_SMS,
                subId, address
            )
        )
        unarchiveForInbound(convoId)
        db.writableDatabase.execSQL(
            """UPDATE conversations SET snippet=?,timestamp=?,last_is_me=0,
               unread_count=unread_count+? WHERE id=?""",
            arrayOf<Any?>(clean, now, if (markUnread && convoId != viewedConversationId) 1 else 0, convoId)
        )
        notifyChanged()
        return convoId
    }

    /**
     * Moves a thread whose newest message is a code into the OTP tab.
     *
     * A thread is filed once, when the list first sees it, so a bank thread that
     * began with a debit stayed under Transactions and its OTPs were filed there
     * too. A code moves the thread unless the user's own rule files it.
     */
    fun promoteToOtpCategory(conversationId: Long, address: String, body: String) {
        if (conversationId <= 0) return
        val current = db.readableDatabase.rawQuery(
            "SELECT category FROM conversations WHERE id=?", arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else return }
        val ruleMatched = InboxCategoryRules.applyRules(address, body, categoryRulesBlocking()) != null
        val next = InboxCategoryRules.afterOtp(current, ruleMatched) ?: return
        db.writableDatabase.execSQL(
            "UPDATE conversations SET category=? WHERE id=?",
            arrayOf<Any>(next, conversationId)
        )
        notifyChanged()
    }

    /**
     * A new message brings an archived conversation back to the inbox (#468).
     *
     * Archiving is a filing decision, and Google Messages — which this app
     * follows elsewhere — undoes it as soon as the chat speaks again. Blocked and
     * spam threads never reach this: a sender the user filtered must not be able
     * to pull a conversation out of the archive.
     */
    private fun unarchiveForInbound(conversationId: Long) {
        if (settings.keepArchivedOnInbound) return
        db.writableDatabase.execSQL(
            "UPDATE conversations SET archived=0 WHERE id=? AND archived=1",
            arrayOf(conversationId.toString())
        )
    }

    /** Stores a keyword-blocked message soft-deleted, so it is listed under
     *  Spam & blocked → Messages rather than the conversation. No notification
     *  and no unread badge, and a trashed conversation stays trashed. */
    fun receiveBlockedMessage(address: String, body: String, sysId: Long = 0L, subId: Int = -1): Long {
        val now = System.currentTimeMillis()
        val clean = MessageBody.inbound(body)
        val convoId =
            getOrCreateConversationBlocking(address, null, subId, InboundKind.BLOCKED_KEYWORD)
        db.writableDatabase.execSQL(
            """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,sys_id,transport,sub_id,
               deleted_at,blocked_reason) VALUES(?,?,?,?,?,?,?,?,?,?)""",
            arrayOf<Any?>(
                convoId, clean, now, 0, "received", sysId, MmsSupport.TRANSPORT_SMS, subId,
                now, TrashReason.BLOCKED_KEYWORD
            )
        )
        refreshConversationSnippetFor(convoId)
        notifyChanged()
        return convoId
    }

    /** Keyword-blocked messages shown under Spam & blocked → Messages. */
    fun blockedMessages(): Flow<List<BlockedMessage>> = observe {
        val out = mutableListOf<BlockedMessage>()
        db.readableDatabase.rawQuery(FolderRows.BLOCKED_SELECT, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FolderRows.blockedMessage(
                        id = c.getLong(FolderRows.COL_ID),
                        conversationId = c.getLong(FolderRows.COL_CONVERSATION_ID),
                        address = c.getString(FolderRows.COL_ADDRESS),
                        name = c.getString(FolderRows.COL_NAME),
                        body = c.getString(FolderRows.COL_BODY),
                        timestamp = c.getLong(FolderRows.COL_TIMESTAMP),
                        blockedReason = c.getString(FolderRows.COL_BLOCKED_REASON)
                    )
                )
            }
        }
        out
    }

    /** Re-insert a blocked message the user undid a delete on. The row has to come
     *  back soft-deleted with its original reason, or it would surface in the
     *  normal conversation instead of the blocked folder. */
    fun restoreBlockedMessage(
        conversationId: Long,
        body: String,
        timestamp: Long,
        blockedReason: String
    ) {
        db.writableDatabase.execSQL(
            """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,deleted_at,blocked_reason)
               VALUES(?,?,?,0,'received',?,?)""",
            arrayOf<Any>(conversationId, body, timestamp, System.currentTimeMillis(), blockedReason)
        )
        notifyChanged()
    }

    /** Delete a blocked conversation and the blocked messages in it, and drop the
     *  block so later mail from that sender is no longer diverted. */
    fun deleteBlockedConversation(conversationId: Long, address: String) {
        db.writableDatabase.execSQL(
            "DELETE FROM messages WHERE conversation_id=? AND blocked_reason!=''",
            arrayOf(conversationId)
        )
        db.writableDatabase.execSQL(
            "UPDATE conversations SET blocked=0,blocked_at=0,unread_count=0 WHERE id=?",
            arrayOf(conversationId)
        )
        if (isNumberBlocked(address)) unblockNumber(address)
        notifyChanged()
    }

    /** Put a caught message back into its conversation. Clearing blocked_reason is
     *  what makes it visible again, since the folder lists only rows that still
     *  carry one. */
    fun returnBlockedMessageToChat(messageId: Long) {
        db.writableDatabase.execSQL(
            "UPDATE messages SET deleted_at=0,blocked_reason='' WHERE id=? AND blocked_reason!=''",
            arrayOf(messageId)
        )
        notifyChanged()
    }

    fun deleteAllBlockedMessages() {
        db.writableDatabase.execSQL("DELETE FROM messages WHERE blocked_reason!=''")
        notifyChanged()
    }

    /** Drop every blocked sender, emptying the Conversations tab. */
    fun unblockAllNumbers() {
        db.writableDatabase.execSQL(
            "UPDATE conversations SET blocked=0,blocked_at=0,unread_count=0 WHERE blocked=1"
        )
        db.writableDatabase.execSQL("DELETE FROM blocked_numbers")
        notifyChanged()
    }

    fun deleteBlockedMessage(messageId: Long) {
        db.writableDatabase.execSQL(
            "DELETE FROM messages WHERE id=? AND blocked_reason!=''",
            arrayOf(messageId)
        )
        notifyChanged()
    }

    /** Manually deleted messages kept in Trash → Messages. Keyword-blocked rows
     *  are excluded: they live in Spam & blocked → Messages instead. */
    fun trashedMessages(): Flow<List<TrashedMessage>> = observe {
        val out = mutableListOf<TrashedMessage>()
        db.readableDatabase.rawQuery(FolderRows.TRASHED_SELECT, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FolderRows.trashedMessage(
                        id = c.getLong(FolderRows.COL_ID),
                        conversationId = c.getLong(FolderRows.COL_CONVERSATION_ID),
                        address = c.getString(FolderRows.COL_ADDRESS),
                        name = c.getString(FolderRows.COL_NAME),
                        body = c.getString(FolderRows.COL_BODY),
                        timestamp = c.getLong(FolderRows.COL_TIMESTAMP),
                        deletedAt = c.getLong(FolderRows.COL_DELETED_AT)
                    )
                )
            }
        }
        out
    }

    /** Permanently removes a trashed message. */
    fun deleteMessageForeverSuspend(messageId: Long) = runOnIo {
        db.writableDatabase.execSQL("DELETE FROM messages WHERE id=?", arrayOf(messageId))
        notifyChanged()
    }

    /** Permanently removes every message-level trash entry. */
    fun emptyMessageTrashSuspend() = runOnIo {
        db.writableDatabase.execSQL("DELETE FROM messages WHERE deleted_at>0 AND blocked_reason=''")
        notifyChanged()
    }

    /** Stores an SMS from a blocked number in the "Spam & blocked" folder:
     *  the conversation is flagged blocked, unread stays 0 and no notification
     *  is posted. Unblocking returns the conversation to the inbox. A trashed
     *  conversation stays trashed, as for a blocked keyword. */
    fun receiveSpamMessage(address: String, body: String, sysId: Long = 0L, subId: Int = -1): Long {
        val now = System.currentTimeMillis()
        val clean = MessageBody.inbound(body)
        val convoId = getOrCreateConversationBlocking(address, null, subId, InboundKind.BLOCKED_NUMBER)
        db.writableDatabase.execSQL(
            """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,sys_id,transport,sub_id)
               VALUES(?,?,?,?,?,?,?,?)""",
            arrayOf<Any?>(convoId, clean, now, 0, "received", sysId, MmsSupport.TRANSPORT_SMS, subId)
        )
        db.writableDatabase.execSQL(
            """UPDATE conversations SET snippet=?,timestamp=?,last_is_me=0,
               unread_count=0,blocked=1,
               blocked_at=CASE WHEN blocked_at>0 THEN blocked_at ELSE ? END WHERE id=?""",
            arrayOf<Any?>(clean, now, now, convoId)
        )
        notifyChanged()
        return convoId
    }

    fun markReadSuspend(conversationId: Long) {
        setReadSuspend(conversationId, read = true)
    }

    /** [read] false restores the unread badge, which a swipe undo needs. */
    // Count remembered at mark-read time so an undo of mark-read restores
    // the original badge instead of collapsing it to 1. In-memory only: a
    // process death falls back to 1, as before.
    private val unreadBeforeRead = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    fun setReadSuspend(conversationId: Long, read: Boolean) {
        val dbw = db.writableDatabase
        if (read) {
            dbw.rawQuery(
                "SELECT unread_count FROM conversations WHERE id=?",
                arrayOf(conversationId.toString())
            ).use { c -> if (c.moveToFirst() && c.getInt(0) > 0) unreadBeforeRead[conversationId] = c.getInt(0) }
            dbw.execSQL("UPDATE conversations SET unread_count=0 WHERE id=?", arrayOf(conversationId))
        } else {
            val restored = UnreadCountRestore.restoredCount(unreadBeforeRead.remove(conversationId) ?: 0)
            dbw.execSQL("UPDATE conversations SET unread_count=? WHERE id=?", arrayOf<Any>(restored, conversationId))
        }
        notifyChanged()
    }

    fun setLockedSuspend(messageId: Long, locked: Boolean) {
        db.writableDatabase.execSQL(
            "UPDATE messages SET locked=? WHERE id=?",
            arrayOf(if (locked) 1 else 0, messageId)
        )
        refreshSnippetForLockToggle(messageId)
        notifyChanged()
    }

    /** Recomputes a conversation's snippet/timestamp/last_is_me from its newest
     *  non-deleted message, honouring the "@Lock" masking for a locked latest
     *  message. Falls back to an empty snippet when nothing is left. */
    private fun refreshConversationSnippetFor(conversationId: Long) {
        var body = ""
        var mediaType = "text"
        var locked = false
        var isMe = false
        var ts = 0L
        var found = false
        db.readableDatabase.rawQuery(
            """SELECT body,media_type,locked,is_me,timestamp FROM messages
               WHERE conversation_id=? AND deleted_at=0
               ORDER BY timestamp DESC, id DESC LIMIT 1""",
            arrayOf(conversationId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                body = c.getString(0)
                mediaType = c.getString(1)
                locked = c.getInt(2) == 1
                isMe = c.getInt(3) == 1
                ts = c.getLong(4)
                found = true
            }
        }
        val snippet = when {
            !found -> ""
            locked -> "@Lock"
            mediaType == "text" -> body
            mediaType == "image" -> "Photo"
            mediaType == "video" -> "Video"
            mediaType == "audio" -> "Voice message"
            else -> "Attachment"
        }
        db.writableDatabase.execSQL(
            "UPDATE conversations SET snippet=?, timestamp=?, last_is_me=? WHERE id=?",
            arrayOf<Any?>(snippet, if (found) ts else 0L, if (isMe) 1 else 0, conversationId.toString())
        )
    }

    /** Hides ([deleted]=true) or restores a single message. Soft delete keeps the
     *  row so the home-list preview can be recomputed and so a later system sync
     *  does not re-import it (sync dedupes on sys_id, which stays present). */
    private fun setMessageDeleted(messageId: Long, deleted: Boolean) {
        var convoId = -1L
        var isMe = false
        var alreadyDeleted = false
        var newestIncoming = false
        db.readableDatabase.rawQuery(
            """SELECT m.conversation_id, m.is_me, m.deleted_at,
                      CASE WHEN NOT EXISTS (
                          SELECT 1 FROM messages n
                          WHERE n.conversation_id=m.conversation_id
                            AND n.deleted_at=0 AND n.is_me=0
                            AND (n.timestamp>m.timestamp
                                 OR (n.timestamp=m.timestamp AND n.id>m.id))
                      ) THEN 1 ELSE 0 END
               FROM messages m WHERE m.id=?""",
            arrayOf(messageId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                convoId = c.getLong(0)
                isMe = c.getInt(1) == 1
                alreadyDeleted = c.getLong(2) != 0L
                newestIncoming = c.getInt(3) == 1
            }
        }
        if (convoId == -1L) return
        db.writableDatabase.execSQL(
            "UPDATE messages SET deleted_at=? WHERE id=?",
            arrayOf(if (deleted) System.currentTimeMillis() else 0L, messageId)
        )
        // Trashing the newest incoming message from its notification removes
        // the unread it added (#712). Leave the badge alone if the thread was
        // already read or older unread messages remain.
        if (deleted && !alreadyDeleted && !isMe && newestIncoming) {
            val unread = db.readableDatabase.rawQuery(
                "SELECT unread_count FROM conversations WHERE id=?",
                arrayOf(convoId.toString())
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            if (unread > 0) {
                db.writableDatabase.execSQL(
                    "UPDATE conversations SET unread_count=? WHERE id=?",
                    arrayOf<Any>(UnreadCountRestore.afterDeletingIncoming(unread), convoId.toString())
                )
            }
        }
        refreshConversationSnippetFor(convoId)
        notifyChanged()
    }

    fun deleteMessageSuspend(messageId: Long) = runOnIo { setMessageDeleted(messageId, true) }

    fun restoreMessageSuspend(messageId: Long) = runOnIo { setMessageDeleted(messageId, false) }

    /** If [messageId] is the newest message in its conversation, rewrite that
     *  row's snippet so a locked latest message doesn't leak on the home list
     *  (lock → "@Lock", unlock → the message content). */
    private fun refreshSnippetForLockToggle(messageId: Long) {
        var convoId = -1L
        db.readableDatabase.rawQuery(
            "SELECT conversation_id FROM messages WHERE id=?",
            arrayOf(messageId.toString())
        ).use { c -> if (c.moveToFirst()) convoId = c.getLong(0) }
        if (convoId == -1L) return
        val newestId = db.readableDatabase.rawQuery(
            """SELECT id FROM messages WHERE conversation_id=? AND deleted_at=0
               ORDER BY timestamp DESC, id DESC LIMIT 1""",
            arrayOf(convoId.toString())
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
        if (newestId != messageId) return
        refreshConversationSnippetFor(convoId)
    }

    fun setArchivedSuspend(conversationId: Long, archived: Boolean) {
        db.writableDatabase.execSQL(
            "UPDATE conversations SET archived=? WHERE id=?",
            arrayOf(if (archived) 1 else 0, conversationId)
        )
        notifyChanged()
    }

    fun markAllReadSuspend() {
        db.writableDatabase.execSQL("UPDATE conversations SET unread_count=0")
        notifyChanged()
    }

    /** Moves a conversation to trash (soft delete); messages are kept for restore. */
    fun trashConversationSuspend(conversationId: Long) {
        removeScheduledForConversations(listOf(conversationId))
        db.writableDatabase.execSQL(
            "UPDATE conversations SET deleted_at=?,deleted_reason=? WHERE id=?",
            arrayOf(System.currentTimeMillis().toString(), TrashReason.MANUAL, conversationId.toString())
        )
        notifyChanged()
    }

    /** Moves a conversation to trash once it has nothing left to show: no
     *  non-deleted messages and no draft worth keeping. Otherwise a no-op, so it
     *  is safe to call on every exit from a chat. A group is never trash this
     *  way — it is a thread the user built deliberately. */
    fun trashConversationIfEmptySuspend(conversationId: Long) {
        trashIfEmptyBlocking(conversationId)
    }

    /**
     * The blocking form, for callers already on the sync executor — the group
     * thread repair empties the chats it moves messages out of and must not
     * leave them behind as nameless rows (#448).
     */
    private fun trashIfEmptyBlocking(conversationId: Long) {
        // Return the values from the query lambda instead of capturing mutable
        // locals: the capture hides the assignment from static analysis (CodeQL
        // saw `remaining` as always 0 -> java/constant-comparison).
        data class Liveness(
            val remaining: Int,
            val pending: Int,
            val draft: String,
            val recipients: Int
        )
        val liveness = db.readableDatabase.rawQuery(
            """SELECT (SELECT COUNT(*) FROM messages WHERE conversation_id=? AND deleted_at=0),
                      (SELECT COUNT(*) FROM scheduled_messages WHERE conversation_id=?),
                      draft,
                      (SELECT COUNT(*) FROM conversation_recipients WHERE conversation_id=?)
               FROM conversations WHERE id=? AND deleted_at=0""",
            arrayOf(
                conversationId.toString(), conversationId.toString(),
                conversationId.toString(), conversationId.toString()
            )
        ).use { c ->
            if (!c.moveToFirst()) return
            Liveness(c.getInt(0), c.getInt(1), c.getString(2) ?: "", c.getInt(3))
        }
        // A draft only keeps the chat around while drafts are actually surfaced;
        // a leftover column value from when the feature was on must not.
        // A queued message is content the user is waiting on. It lives in its own
        // table, so without counting it the chat looks empty the moment the draft
        // is cleared on scheduling and the conversation vanishes from the list.
        // A group with members stays too: it was created on purpose and has not
        // been written to yet, so an empty group must not vanish on the way out.
        if (ConversationLiveness.keepAlive(
                liveness.remaining, liveness.pending, liveness.draft, liveness.recipients
            )
        ) return
        db.writableDatabase.execSQL(
            "UPDATE conversations SET deleted_at=?,deleted_reason=? WHERE id=?",
            arrayOf(System.currentTimeMillis().toString(), TrashReason.MANUAL, conversationId.toString())
        )
        notifyChanged()
    }

    fun restoreFromTrashSuspend(conversationId: Long) {
        // Restoring must also leave the Archive: a chat that was archived and
        // then trashed would otherwise come back to Archived, where the Inbox
        // (and its search) never shows it — #405.
        db.writableDatabase.execSQL(
            "UPDATE conversations SET deleted_at=0,archived=0 WHERE id=?",
            arrayOf(conversationId.toString())
        )
        notifyChanged()
    }

    fun emptyTrashSuspend() {
        val trashed = mutableListOf<Long>()
        db.readableDatabase.rawQuery("SELECT id FROM conversations WHERE deleted_at>0", null)
            .use { c -> while (c.moveToNext()) trashed.add(c.getLong(0)) }
        removeScheduledForConversations(trashed)
        purgeProviderMessages(trashed)
        db.writableDatabase.execSQL(
            "DELETE FROM message_provider_ids WHERE message_id IN " +
                "(SELECT id FROM messages WHERE conversation_id IN " +
                "(SELECT id FROM conversations WHERE deleted_at>0))"
        )
        db.writableDatabase.execSQL(
            "DELETE FROM messages WHERE conversation_id IN (SELECT id FROM conversations WHERE deleted_at>0)"
        )
        db.writableDatabase.execSQL("DELETE FROM conversations WHERE deleted_at>0")
        notifyChanged()
    }

    /** Best-effort removal of permanently-deleted messages from the system
     *  SMS/MMS provider, so the periodic [syncFromSystem] doesn't resurrect them.
     *  Needs default-SMS-app (or WRITE_SMS); skipped silently otherwise. */
    private fun purgeProviderMessages(conversationIds: List<Long>) {
        try {
            if (conversationIds.isEmpty()) return
            val ph = conversationIds.joinToString(",") { "?" }
            data class Purge(val transport: String, val sysId: Long)
            val ids = mutableSetOf<Purge>()
            // Every provider row the conversation owns, not just the one in
            // messages.sys_id: a group message writes one per recipient, and
            // deleting the chat must not leave the rest in the Sent box to be
            // re-imported as a new 1:1.
            db.readableDatabase.rawQuery(
                """SELECT p.transport, p.sys_id FROM message_provider_ids p
                   JOIN messages m ON m.id = p.message_id
                   WHERE m.conversation_id IN ($ph)""",
                conversationIds.map { it.toString() }.toTypedArray()
            ).use { c -> while (c.moveToNext()) ids.add(Purge(c.getString(0), c.getLong(1))) }
            // Plus the primary row recorded on the message itself: a row this
            // build stored before the linkage table knew about it would
            // otherwise survive the purge and be re-imported on the next sync.
            db.readableDatabase.rawQuery(
                """SELECT transport, sys_id FROM messages
                   WHERE conversation_id IN ($ph) AND sys_id>0""",
                conversationIds.map { it.toString() }.toTypedArray()
            ).use { c -> while (c.moveToNext()) ids.add(Purge(c.getString(0), c.getLong(1))) }
            ids.groupBy { it.transport }.forEach { (transport, messages) ->
                val uri = MmsSupport.providerUri(transport)?.let(android.net.Uri::parse) ?: return@forEach
                messages.map { it.sysId }.chunked(200).forEach { chunk ->
                    val placeholders = chunk.joinToString(",") { "?" }
                    context.contentResolver.delete(
                        uri,
                        "_id IN ($placeholders)",
                        chunk.map { it.toString() }.toTypedArray()
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("RepoSync", "Provider purge skipped: ${e.message}")
        }
    }
    /** Hard-deletes the selected [buckets] once they are older than their own
     *  window. Blocked senders and deleted chats are the only buckets that
     *  remove a conversation row; a keyword-blocked message is removed on its
     *  own, so a chat the user is not looking at is never taken away by the
     *  cleanup. */
    fun purgeRetainedSuspend(
        buckets: Set<RetentionBucket>,
        trashDays: Int,
        spamDays: Int
    ) {
        if (buckets.isEmpty()) return
        val now = System.currentTimeMillis()
        val stale = mutableListOf<Long>()

        // Collect every stale id first, and purge the provider rows BEFORE
        // deleting the local ones: purgeProviderMessages joins messages /
        // message_provider_ids, so purging after the DELETEs found nothing
        // and the provider rows re-imported as new messages.
        fun collectStale(bucket: RetentionBucket) {
            val arg = argFor(bucket, now, trashDays, spamDays)
            val sql = RetentionPolicy.sql(bucket)
            db.readableDatabase.rawQuery(
                "SELECT id FROM conversations WHERE $sql", arg
            ).use { c -> while (c.moveToNext()) stale.add(c.getLong(0)) }
        }
        if (RetentionBucket.TRASH in buckets) collectStale(RetentionBucket.TRASH)
        if (RetentionBucket.BLOCKED_SENDERS in buckets) collectStale(RetentionBucket.BLOCKED_SENDERS)

        // Keyword-bucket messages live in conversations that survive, so
        // their provider ids are collected directly before the delete.
        val keywordProviderIds = mutableListOf<Pair<String, Long>>()
        if (RetentionBucket.KEYWORD_MESSAGES in buckets) {
            runCatching {
                db.readableDatabase.rawQuery(
                    "SELECT transport, sys_id FROM messages WHERE ${RetentionPolicy.KEYWORD_BLOCKED_SQL}",
                    argFor(RetentionBucket.KEYWORD_MESSAGES, now, trashDays, spamDays)
                ).use { c ->
                    while (c.moveToNext()) {
                        val sysId = c.getLong(1)
                        if (sysId > 0) keywordProviderIds.add(c.getString(0) to sysId)
                    }
                }
            }
        }

        purgeProviderMessages(stale)
        if (keywordProviderIds.isNotEmpty()) {
            runCatching {
                keywordProviderIds.groupBy { it.first }.forEach { (transport, pairs) ->
                    val uri = MmsSupport.providerUri(transport)?.let(android.net.Uri::parse)
                        ?: return@forEach
                    pairs.map { it.second }.chunked(200).forEach { chunk ->
                        val placeholders = chunk.joinToString(",") { "?" }
                        context.contentResolver.delete(
                            uri, "_id IN ($placeholders)",
                            chunk.map { it.toString() }.toTypedArray()
                        )
                    }
                }
            }
        }

        if (RetentionBucket.TRASH in buckets) {
            val arg = argFor(RetentionBucket.TRASH, now, trashDays, spamDays)
            val sql = RetentionPolicy.sql(RetentionBucket.TRASH)
            removeScheduledForConversationsWhere(sql, arg)
            db.writableDatabase.execSQL(
                "DELETE FROM messages WHERE conversation_id IN " +
                    "(SELECT id FROM conversations WHERE $sql)",
                arg
            )
            db.writableDatabase.execSQL("DELETE FROM conversations WHERE $sql", arg)
        }
        if (RetentionBucket.BLOCKED_SENDERS in buckets) {
            val arg = argFor(RetentionBucket.BLOCKED_SENDERS, now, trashDays, spamDays)
            val sql = RetentionPolicy.sql(RetentionBucket.BLOCKED_SENDERS)
            removeScheduledForConversationsWhere(sql, arg)
            db.writableDatabase.execSQL(
                "DELETE FROM messages WHERE conversation_id IN " +
                    "(SELECT id FROM conversations WHERE $sql)",
                arg
            )
            db.writableDatabase.execSQL("DELETE FROM conversations WHERE $sql", arg)
        }
        if (RetentionBucket.KEYWORD_MESSAGES in buckets) {
            db.writableDatabase.execSQL(
                "DELETE FROM messages WHERE ${RetentionPolicy.KEYWORD_BLOCKED_SQL}",
                argFor(RetentionBucket.KEYWORD_MESSAGES, now, trashDays, spamDays)
            )
        }
    }

    /** The lines a grouped notification should carry: only what the other person
     *  has sent and only what is still unread. A plain blocking read, because the
     *  notification is built on a receiver thread, not from a Flow. */
    fun notificationHistory(
        conversationId: Long,
        maxLines: Int
    ): List<com.anindra.messages.sms.NotificationLine> = runOnIo {
        var unread = 0
        db.readableDatabase.rawQuery(
            "SELECT unread_count FROM conversations WHERE id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) unread = c.getInt(0) }
        val out = mutableListOf<com.anindra.messages.sms.NotificationLine>()
        db.readableDatabase.rawQuery(
            "SELECT body,timestamp,media_type,media_uri FROM messages WHERE conversation_id=? AND deleted_at=0" +
                " AND is_me=0 AND locked=0 ORDER BY timestamp DESC, id DESC LIMIT ?",
            arrayOf(
                conversationId.toString(),
                com.anindra.messages.sms.NotificationHistory
                    .takeCount(unread, maxLines).toString()
            )
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    com.anindra.messages.sms.NotificationLine(
                        text = c.getString(0) ?: "",
                        timestamp = c.getLong(1),
                        fromMe = false,
                        isImage = c.getString(2) == "image",
                        imageUri = c.getString(3)?.takeIf { it.isNotEmpty() },
                        isAudio = c.getString(2) == "audio"
                    )
                )
            }
        }
        out.reversed()
    }

    private fun argFor(
        bucket: RetentionBucket,
        now: Long,
        trashDays: Int,
        spamDays: Int
    ): Array<String> =
        arrayOf(RetentionPolicy.cutoffFor(bucket, now, trashDays, spamDays).toString())

    /** Permanently deletes a conversation and its messages. */
    fun deleteConversationSuspend(conversationId: Long) {
        removeScheduledForConversations(listOf(conversationId))
        purgeProviderMessages(listOf(conversationId))
        db.writableDatabase.execSQL(
            "DELETE FROM message_provider_ids WHERE message_id IN " +
                "(SELECT id FROM messages WHERE conversation_id=?)",
            arrayOf(conversationId)
        )
        db.writableDatabase.execSQL(
            "DELETE FROM messages WHERE conversation_id=?", arrayOf(conversationId)
        )
        db.writableDatabase.execSQL(
            "DELETE FROM conversations WHERE id=?", arrayOf(conversationId)
        )
        notifyChanged()
    }

    fun setReactionsSuspend(messageId: Long, reactions: Map<String, Int>) {
        db.writableDatabase.execSQL(
            "UPDATE messages SET reactions=? WHERE id=?",
            arrayOf<Any?>(serializeReactions(reactions), messageId)
        )
        notifyChanged()
    }

    /**
     * Applies a reaction that arrived as text from another of our devices
     * (#188). Finds the newest message in the conversation whose body matches
     * the quoted snippet and toggles the emoji on it. Returns false when nothing
     * matches, so the caller stores the text as an ordinary message instead.
     */
    suspend fun applyIncomingReaction(
        address: String,
        emoji: String,
        snippet: String,
        added: Boolean
    ): Boolean = runOnIoAsync {
        val convoId = conversationIdForAddressBlocking(address) ?: return@runOnIoAsync false
        val targetId = applyReactionToConversationBlocking(convoId, emoji, snippet, added)
        if (targetId < 0L) return@runOnIoAsync false
        notifyChanged()
        true
    }

    /**
     * Applies [emoji] to the newest message in [convoId] matching [snippet],
     * excluding [excludeId] itself when repairing a stored notice. Returns the
     * target message id, or -1 when nothing in the thread matches.
     */
    private fun applyReactionToConversationBlocking(
        convoId: Long,
        emoji: String,
        snippet: String,
        added: Boolean,
        excludeId: Long = -1L
    ): Long {
        // Normalised snippet + pure matcher: a curly-quoted iOS tapback must
        // match the body it quotes, newest first.
        val wanted = ReactionFallback.normalizedSnippet(snippet)
        if (wanted.isBlank()) return -1L
        val like = MessageSearch.likeEscape(wanted) + "%"
        var targetId = -1L
        var current = ""
        db.readableDatabase.rawQuery(
            "SELECT id,body,reactions FROM messages WHERE conversation_id=? AND deleted_at=0 " +
                "AND id<>? AND body LIKE ? ESCAPE '\\' ORDER BY timestamp DESC, id DESC",
            arrayOf(convoId.toString(), excludeId.toString(), like)
        ).use { c ->
            while (c.moveToNext()) {
                val candidate = c.getString(1).orEmpty()
                if (ReactionFallback.parse(candidate) == null &&
                    ReactionFallback.matchesBody(candidate, wanted)
                ) {
                    targetId = c.getLong(0)
                    current = c.getString(2)
                    break
                }
            }
        }
        if (targetId < 0L) return -1L
        val map = parseReactions(current).toMutableMap()
        if (added) map[emoji] = (map[emoji] ?: 0) + 1 else map.remove(emoji)
        db.writableDatabase.execSQL(
            "UPDATE messages SET reactions=? WHERE id=?",
            arrayOf<Any?>(serializeReactions(map), targetId)
        )
        return targetId
    }

    fun markMessageStatusSuspend(messageId: Long, status: String) {
        // An album is several rows behind one provider MMS, and the status
        // broadcast names the one row that was remembered. Updating every row
        // that shares its sys_id keeps the bubble's status line truthful.
        val idsClause = "id=? OR (sys_id>0 AND sys_id=(SELECT sys_id FROM messages WHERE id=?))"
        if (status == "delivered") {
            db.writableDatabase.execSQL(
                "UPDATE messages SET status=?, delivered_at=? WHERE $idsClause",
                arrayOf<Any?>(status, System.currentTimeMillis(), messageId, messageId)
            )
        } else {
            db.writableDatabase.execSQL(
                "UPDATE messages SET status=? WHERE $idsClause",
                arrayOf<Any?>(status, messageId, messageId)
            )
        }
        notifyChanged()
    }

    fun pinnedConversations(): Flow<List<Conversation>> = observe {
        val out = mutableListOf<Conversation>()
        db.readableDatabase.rawQuery(
            """SELECT c.id,c.address,c.name,c.snippet,c.timestamp,c.unread_count,c.last_is_me,
               c.archived,c.pinned,c.draft,c.draft_date,
               COALESCE(p.display_destination, c.address)
               FROM conversations c
               LEFT JOIN participants p ON p.normalized_destination = c.address
               WHERE c.pinned=1 ORDER BY c.timestamp DESC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Conversation(
                        id = c.getLong(0),
                        address = c.getString(1),
                        name = c.getString(2),
                        snippet = c.getString(3),
                        timestamp = c.getLong(4),
                        unreadCount = c.getInt(5),
                        isMe = c.getInt(6) == 1,
                        archived = c.getInt(7) == 1,
                        pinned = c.getInt(8) == 1,
                        draft = c.getString(9),
                        draftDate = c.getLong(10),
                        display = c.getString(11)
                    )
                )
            }
        }
        out
    }

    fun setPinnedSuspend(id: Long, pinned: Boolean) {
        db.writableDatabase.execSQL(
            "UPDATE conversations SET pinned=? WHERE id=?",
            arrayOf(if (pinned) 1 else 0, id)
        )
        notifyChanged()
    }

    /** The user's filing rules, oldest first — the order they are applied in. */
    fun categoryRulesBlocking(): List<CategoryRule> {
        val out = mutableListOf<CategoryRule>()
        db.readableDatabase.rawQuery(
            "SELECT id,kind,pattern,category FROM category_rules ORDER BY id ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                val kind = RuleKind.fromKey(c.getString(1)) ?: continue
                val category = InboxCategory.fromKey(c.getString(3)) ?: continue
                out.add(CategoryRule(c.getLong(0), kind, c.getString(2), category))
            }
        }
        return out
    }

    fun categoryRules(): Flow<List<CategoryRule>> = observe { categoryRulesBlocking() }

    fun addCategoryRule(kind: RuleKind, pattern: String, category: InboxCategory) {
        val clean = pattern.trim()
        if (clean.isEmpty()) return
        db.writableDatabase.execSQL(
            "INSERT INTO category_rules(kind,pattern,category) VALUES(?,?,?)",
            arrayOf(kind.key, clean, category.key)
        )
        refileEveryConversation()
    }

    fun deleteCategoryRule(id: Long) {
        db.writableDatabase.execSQL("DELETE FROM category_rules WHERE id=?", arrayOf(id))
        refileEveryConversation()
    }

    /**
     * Clears every stored tab so the inbox classifies the threads again with the
     * rules as they are now. A rule the user just added would otherwise look
     * broken on every thread they already have.
     */
    private fun refileEveryConversation() {
        db.writableDatabase.execSQL("UPDATE conversations SET category=''")
        notifyChanged()
    }

    /** Writes the inbox tab of each threaded, in one transaction and one
     *  notification. Only rows that have no category yet are touched, so a reply
     *  cannot move a conversation between tabs. */
    fun setConversationCategories(assignments: Map<Long, String>) {
        if (assignments.isEmpty()) return
        val dbw = db.writableDatabase
        dbw.beginTransaction()
        try {
            assignments.forEach { (id, category) ->
                dbw.execSQL(
                    "UPDATE conversations SET category=? WHERE id=? AND category=''",
                    arrayOf<Any>(category, id)
                )
            }
            dbw.setTransactionSuccessful()
        } finally {
            dbw.endTransaction()
        }
        notifyChanged()
    }

    fun unpinAll() {
        db.writableDatabase.execSQL("UPDATE conversations SET pinned=0 WHERE pinned=1")
        notifyChanged()
    }

    fun saveDraft(conversationId: Long, draft: String) {
        val now = System.currentTimeMillis()
        db.writableDatabase.execSQL(
            "UPDATE conversations SET draft=?,draft_date=? WHERE id=?",
            arrayOf<Any?>(draft, now, conversationId)
        )
        notifyChanged()
    }

    private val blockedCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun isNumberBlocked(number: String): Boolean {
        blockedCache[number]?.let { return it }
        val blocked = runOnIo {
            var b = false
            db.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM blocked_numbers WHERE number=?",
                arrayOf(number)
            ).use { c ->
                if (c.moveToFirst()) b = c.getInt(0) > 0
            }
            b
        }
        blockedCache[number] = blocked
        return blocked
    }

    /** Invalidates the in-process block cache; call after [blockNumber]/[unblockNumber]. */
    private fun invalidateBlockCache(number: String) { blockedCache.remove(number) }

    /** True when [address] is on the blocklist, matching canonical spellings. */
    fun isAddressBlocked(address: String): Boolean {
        if (isNumberBlocked(address)) return true
        val canon = canonical(address).ifEmpty { address }
        return canon != address && isNumberBlocked(canon)
    }

    /**
     * The conversation [address] means, for the notification and every other
     * caller that only has a number to go on.
     *
     * It delegates instead of running its own query: a chat can share its
     * address with a group started from it, and this used to take whichever
     * row came first, so a private text posted the group's notification
     * (#524). [conversationIdForAddressBlocking] already settles that tie in
     * favour of the private chat, and one rule means the notification and the
     * message it announces can never disagree.
     */
    fun conversationIdForAddress(address: String): Long? = runOnIo {
        conversationIdForAddressBlocking(address)
    }

    /** Whether a conversation is filed under Archived, read synchronously for
     *  the notification redaction (#792). False when the row is gone. */
    fun isArchivedBlocking(conversationId: Long): Boolean {
        var archived = false
        db.readableDatabase.rawQuery(
            "SELECT archived FROM conversations WHERE id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) archived = c.getInt(0) == 1 }
        return archived
    }

    /** Unread messages in one conversation, read synchronously for the
     *  notification badge. Zero when the row is gone. */
    fun unreadCountFor(conversationId: Long?): Int {
        if (conversationId == null) return 0
        var count = 0
        db.readableDatabase.rawQuery(
            "SELECT unread_count FROM conversations WHERE id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) count = c.getInt(0) }
        return count
    }

    /** Address and preview body of every conversation the shade should be
     *  showing after a boot or an app update wiped it (#345). Same rows the
     *  live receive path posts for — not blocked, not deleted, still unread —
     *  with the snippet the list itself shows, so a locked thread previews
     *  '@Lock' and a picture 'Photo' exactly as everywhere else. */
    fun unreadForRepostBlocking(): List<UnreadForRepost> = runOnIo {
        val out = mutableListOf<UnreadForRepost>()
        db.readableDatabase.rawQuery(
            """SELECT address, snippet, id, timestamp, unread_count FROM conversations
               WHERE deleted_at=0 AND blocked=0 AND unread_count>0 AND snippet!=''
               ORDER BY timestamp DESC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    UnreadForRepost(
                        address = c.getString(0),
                        snippet = c.getString(1) ?: "",
                        conversationId = c.getLong(2),
                        newest = c.getLong(3),
                        unread = c.getInt(4)
                    )
                )
            }
        }
        out
    }

    /** One conversation worth re-posting after a boot, an update or a restore. */
    data class UnreadForRepost(
        val address: String,
        val snippet: String,
        val conversationId: Long,
        val newest: Long,
        val unread: Int
    )

    // A chat's notifications live in one place: whether it owns a channel of its
    // own (chat details → Notifications) and that channel's settings in Android
    // (off / silent / sound). The app keeps no mute of its own — a second switch
    // could only ever disagree with the channel (#339).
    //
    // The `conversation_notifications` columns stay for restores: older backups
    // carry `notifications_enabled` and `sound`, and dropping them would cost a
    // migration for values nothing reads any more.

    /**
     * One conversation's notification-channel inputs, or null when the row is
     * gone or trashed.
     */
    fun conversationChannelTargetBlocking(conversationId: Long): ConversationChannelTarget? {
        var out: ConversationChannelTarget? = null
        db.readableDatabase.rawQuery(
            "$CHANNEL_TARGET_SELECT WHERE c.deleted_at=0 AND c.id=?",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) out = readChannelTarget(c) }
        return out
    }

    /** Conversations that still exist, so channels of deleted ones can be pruned. */
    fun liveConversationIdsBlocking(): Set<Long> {
        val out = mutableSetOf<Long>()
        db.readableDatabase.rawQuery(
            "SELECT id FROM conversations WHERE deleted_at=0", null
        ).use { c -> while (c.moveToNext()) out.add(c.getLong(0)) }
        return out
    }

    private fun readChannelTarget(c: android.database.Cursor): ConversationChannelTarget =
        ConversationChannelTarget(
            conversationId = c.getLong(0),
            address = c.getString(1),
            name = c.getString(2),
            display = c.getString(3),
            groupTitle = c.getString(4).orEmpty(),
            recipients = c.getInt(5)
        )

    fun blockedNumbers(): Flow<List<BlockedNumber>> = observe {
        val out = mutableListOf<BlockedNumber>()
        db.readableDatabase.rawQuery(
            "SELECT id,number,timestamp FROM blocked_numbers ORDER BY timestamp DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    BlockedNumber(
                        id = c.getLong(0),
                        number = c.getString(1),
                        timestamp = c.getLong(2)
                    )
                )
            }
        }
        out
    }

    fun blockNumber(number: String) {
        val cv = ContentValues().apply {
            put("number", number)
            put("timestamp", System.currentTimeMillis())
        }
        db.writableDatabase.insertWithOnConflict("blocked_numbers", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        invalidateBlockCache(number)
        setConversationBlockedForAddress(number, blocked = true)
        notifyChanged()
        // The launcher badge sums the numbers of the app's live notifications,
        // and a thread that moves to Spam & blocked keeps its unread number
        // forever otherwise: the messages it counted stay unread there, and
        // the ones that follow are never posted. Cancelling at block time is
        // the only place the count can drop (#345).
        NotificationHelper.clearBlockedConversationNotifications(
            context, blockedConversationIds(number), number
        )
    }

    fun unblockNumber(number: String) {
        db.writableDatabase.execSQL("DELETE FROM blocked_numbers WHERE number=?", arrayOf(number))
        invalidateBlockCache(number)
        setConversationBlockedForAddress(number, blocked = false)
        notifyChanged()
    }

    private fun setConversationBlockedForAddress(number: String, blocked: Boolean) {
        val flag = if (blocked) 1 else 0
        // Ageing a blocked sender from when it was blocked, not from its last
        // message, is what lets auto-delete ever reach a sender that keeps texting.
        val blockedAt = if (blocked) System.currentTimeMillis() else 0
        db.writableDatabase.execSQL(
            "UPDATE conversations SET blocked=?,blocked_at=? WHERE address=?",
            arrayOf<Any?>(flag, blockedAt, canonical(number).ifEmpty { number })
        )
        db.writableDatabase.execSQL(
            "UPDATE conversations SET blocked=?,blocked_at=? WHERE address=?",
            arrayOf<Any?>(flag, blockedAt, number)
        )
    }

    /** Conversation ids matching [number] in either spelling — the same two the
     *  block flag above covers, so notification and flag never disagree. */
    private fun blockedConversationIds(number: String): List<Long> {
        val out = mutableListOf<Long>()
        for (address in LinkedHashSet(listOf(canonical(number).ifEmpty { number }, number))) {
            db.readableDatabase.rawQuery("SELECT id FROM conversations WHERE address=?", arrayOf(address)).use { c ->
                while (c.moveToNext()) out.add(c.getLong(0))
            }
        }
        return out.distinct()
    }

    fun scheduledMessages(): Flow<List<ScheduledMessage>> = observe { readScheduledMessages() }

    /** The same rows outside a flow: the shade reconciles at boot and at app
     *  start, where nothing is collecting. */
    fun scheduledMessagesBlocking(): List<ScheduledMessage> = readScheduledMessages()

    private fun readScheduledMessages(): List<ScheduledMessage> {
        val out = mutableListOf<ScheduledMessage>()
        db.readableDatabase.rawQuery(
            "SELECT id,address,body,timestamp,conversation_id,sub_id FROM scheduled_messages ORDER BY timestamp ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ScheduledMessage(
                        id = c.getLong(0),
                        address = c.getString(1),
                        body = c.getString(2),
                        timestamp = c.getLong(3),
                        conversationId = c.getLong(4),
                        subId = c.getInt(5)
                    )
                )
            }
        }
        return out
    }

    fun addScheduledMessage(address: String, body: String, timestamp: Long, conversationId: Long, subId: Int): Long {
        require(address.isNotBlank()) { "Address must not be blank" }
        require(body.isNotBlank()) { "Message body must not be blank" }
        require(body.length <= 1600) { "Message body exceeds 1600 characters" }
        require(timestamp > System.currentTimeMillis()) { "Scheduled time must be in the future" }
        val cv = ContentValues().apply {
            put("address", address)
            put("body", body)
            put("timestamp", timestamp)
            put("conversation_id", conversationId)
            put("sub_id", subId)
        }
        val id = db.writableDatabase.insertOrThrow("scheduled_messages", null, cv)
        notifyChanged()
        return id
    }

    fun deleteScheduledMessage(id: Long) {
        db.writableDatabase.execSQL("DELETE FROM scheduled_messages WHERE id=?", arrayOf(id))
        notifyChanged()
    }

    suspend fun scheduledMessageById(id: Long): ScheduledMessage? = runOnIoAsync {
        db.readableDatabase.rawQuery(
            "SELECT id,address,body,timestamp,conversation_id,sub_id FROM scheduled_messages WHERE id=?",
            arrayOf(id.toString())
        ).use { c ->
            if (!c.moveToFirst()) return@use null
            ScheduledMessage(
                id = c.getLong(0),
                address = c.getString(1),
                body = c.getString(2),
                timestamp = c.getLong(3),
                conversationId = c.getLong(4),
                subId = c.getInt(5)
            )
        }
    }

    fun updateScheduledMessage(id: Long, timestamp: Long, body: String? = null) {
        require(timestamp > System.currentTimeMillis()) { "Scheduled time must be in the future" }
        require(body == null || body.isNotBlank()) { "Message body must not be blank" }
        require(body == null || body.length <= 1600) { "Message body exceeds 1600 characters" }
        val updated = db.writableDatabase.update(
            "scheduled_messages",
            ContentValues().apply {
                put("timestamp", timestamp)
                if (body != null) put("body", body)
            },
            "id=?",
            arrayOf(id.toString())
        )
        require(updated > 0) { "No scheduled message with id $id" }
        notifyChanged()
    }

    private fun cancelScheduledMessages(ids: List<Long>) {
        for (id in ids) {
            ScheduledMessageSender.cancel(context, id)
            ScheduledNotifications.cancel(context, id)
        }
    }

    private fun removeScheduledForConversations(conversationIds: Collection<Long>) {
        if (conversationIds.isEmpty()) return
        val scheduledIds = ArrayList<Long>()
        conversationIds.toList().chunked(500).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            db.readableDatabase.rawQuery(
                "SELECT id FROM scheduled_messages WHERE conversation_id IN ($placeholders)",
                args
            ).use { c -> while (c.moveToNext()) scheduledIds.add(c.getLong(0)) }
            db.writableDatabase.execSQL(
                "DELETE FROM scheduled_messages WHERE conversation_id IN ($placeholders)",
                args
            )
        }
        cancelScheduledMessages(scheduledIds)
    }

    private fun removeScheduledForConversationsWhere(whereSql: String, args: Array<String>) {
        val ids = ArrayList<Long>()
        db.readableDatabase.rawQuery(
            "SELECT id FROM conversations WHERE $whereSql", args
        ).use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
        removeScheduledForConversations(ids)
    }

    fun peekBackupFormat(context: Context, sourceUri: android.net.Uri): BackupFormat {
        return try {
            context.contentResolver.openInputStream(sourceUri)?.use { inp ->
                val magic = ByteArray(16)
                val read = inp.read(magic)
                when {
                    read >= 4 && BackupCrypto.isPinMagic(magic.copyOf(4)) -> BackupFormat.PIN
                    // A SQLite database names itself in its first 16 bytes, so an
                    // unencrypted backup is recognisable without trying to
                    // decrypt it.
                    read == 16 && String(magic).startsWith("SQLite format 3") ->
                        BackupFormat.RAW
                    else -> BackupFormat.LEGACY
                }
            } ?: BackupFormat.LEGACY
        } catch (_: Exception) {
            BackupFormat.LEGACY
        }
    }

    /**
     * Writes an encrypted copy of the database to the configured location.
     *
     * Every `return false` used to be the same `false`, so a revoked SD-card
     * permission and a rejected PIN both reached the user as one generic
     * failure. Each early exit now carries the reason it took.
     */
    sealed interface ExportResult {
        data class Success(
            val fileName: String,
            val bytes: Long,
            /** Attempts made; >1 means a retry produced this file. */
            val attempts: Int = 1
        ) : ExportResult

        data class Error(
            val message: String,
            val attempts: Int = 1,
            /** Whether another attempt could plausibly have helped. */
            val transient: Boolean = false
        ) : ExportResult
    }

    fun backupDatabase(context: Context, pin: String): ExportResult {
        if (!BackupPolicy.isBackupAllowed(settings.privacyModeEnabled)) {
            return exportFailed("Backups are turned off while privacy mode is on", PIN_FORMAT)
        }
        if (!BackupCrypto.isValidPin(pin)) return exportFailed("PIN must be at least 6 digits", PIN_FORMAT)
        return writeBackup(context, PIN_FORMAT, ".enc") { snapshot, out ->
            snapshot.inputStream().use { inp -> BackupCrypto.encryptWithPin(inp, out, pin) }
        }
    }

    /**
     * Plaintext SQLite copy, readable outside the app (issue #292). The caller
     * must have warned the user first: this file is not encrypted.
     */
    fun backupDatabaseUnencrypted(context: Context): ExportResult {
        if (!BackupPolicy.isBackupAllowed(settings.privacyModeEnabled)) {
            return exportFailed("Backups are turned off while privacy mode is on", BackupFormat.RAW.name)
        }
        val result = writeBackup(context, BackupFormat.RAW.name, ".db") { snapshot, out ->
            snapshot.inputStream().use { inp -> inp.copyTo(out) }
        }
        if (result is ExportResult.Success) prunePeriodicBackups(context)
        return result
    }

    /**
     * Best-effort rotation of plaintext periodic copies (newest
     * [PeriodicBackupRotation.KEEP] kept). PIN-encrypted `.enc` exports are
     * the user's archive and are never pruned. Failure to list the
     * destination only means the next run tries again.
     */
    private fun prunePeriodicBackups(context: Context) {
        runCatching {
            val resolver = context.contentResolver
            val custom = settings.backupTreeUri.takeIf { it.isNotEmpty() }
            if (custom != null) {
                val treeUri = android.net.Uri.parse(custom)
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                    treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                )
                val byName = mutableMapOf<String, android.net.Uri>()
                resolver.query(children, arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val docId = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        byName[name] = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    }
                }
                PeriodicBackupRotation.filesToPrune(byName.keys).forEach { name ->
                    byName[name]?.let { runCatching { android.provider.DocumentsContract.deleteDocument(resolver, it) } }
                }
            } else {
                val byName = mutableMapOf<String, android.net.Uri>()
                resolver.query(
                    MediaStore.Files.getContentUri("external"),
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING}=0",
                    arrayOf(Environment.DIRECTORY_DOCUMENTS + "/Messages%"),
                    null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0); val name = c.getString(1) ?: continue
                        byName[name] = android.content.ContentUris.withAppendedId(
                            MediaStore.Files.getContentUri("external"), id
                        )
                    }
                }
                PeriodicBackupRotation.filesToPrune(byName.keys).forEach { name ->
                    byName[name]?.let { runCatching { resolver.delete(it, null, null) } }
                }
            }
        }
    }

    /**
     * Writes a verified snapshot to the configured location, retrying the
     * destination write with backoff.
     *
     * The live database is snapshotted once and the retries re-stream that
     * stable file, so a transient failure re-reads neither the moving database
     * nor (for an encrypted export) the cipher. Only a complete, non-empty write
     * is recorded as success; a partial destination file is deleted.
     */
    private fun writeBackup(
        context: Context,
        format: String,
        extension: String,
        writeBody: (java.io.File, java.io.OutputStream) -> Long
    ): ExportResult {
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists()) return exportFailed("No message database to back up yet", format)
        val snapshot = createSnapshot(dbFile)
            ?: return exportFailed("Could not snapshot the message database", format)
        try {
            if (!isValidSqliteFile(snapshot) || !isHealthySqliteFile(snapshot)) {
                return exportFailed("Backup snapshot is not a valid database", format)
            }
            // Carry attachments, avatars and portable settings inside the
            // snapshot so a restore does not leave broken media behind (#717
            // follow-up). Older backups without these tables still import.
            runCatching { BackupPayload.capture(context, snapshot) }.onFailure {
                Log.w(TAG_IMPORT, "could not package backup payload", it)
                return exportFailed("Could not package attachments into the backup", format)
            }
            val stamp = System.currentTimeMillis()
            val name = "messages_backup_${stamp}$extension"
            // For a SAF tree write a hidden-in-name .partial and rename after;
            // for MediaStore write the final name with IS_PENDING=1 so a kill
            // mid-write leaves an invisible pending row, published only once
            // complete (MediaStore refuses a pending display-name rename on 10).
            val customTree = settings.backupTreeUri.isNotEmpty()
            val tempName = "messages_backup_${stamp}.partial"
            val target = createBackupTarget(
                context, if (customTree) tempName else name
            ) ?: return exportFailed(
                if (customTree) "Cannot write to the chosen backup folder"
                else "Cannot write to Documents/Messages",
                format
            )
            val outcome = TransferRetry.run {
                // Debug-only: the regression script forces the first N attempts
                // to fail so the backoff path can be observed on a device.
                if (TransferRetry.consumeInjectedFailure()) {
                    throw IOException("injected backup failure on attempt $it")
                }
                context.contentResolver.openOutputStream(target)?.use { out ->
                    writeBody(snapshot, out)
                } ?: throw IOException("cannot open the backup file for writing")
            }
            return when (outcome) {
                is TransferRetry.Result.Success -> {
                    val written = outcome.value
                    if (written <= 0L) {
                        context.contentResolver.delete(target, null, null)
                        exportFailed("Backup file was written empty", format, outcome.attempts)
                    } else if (!finalizeBackupTarget(context, target, if (customTree) name else null)) {
                        context.contentResolver.delete(target, null, null)
                        exportFailed("Could not finalize the backup file", format, outcome.attempts)
                    } else {
                        recordTransfer(
                            TransferOperation.EXPORT, format, EXPORT_MODE, true,
                            "Saved $name", attempts = outcome.attempts
                        )
                        ExportResult.Success(name, written, outcome.attempts)
                    }
                }
                is TransferRetry.Result.Failure -> {
                    // A half-written file must not masquerade as a backup.
                    context.contentResolver.delete(target, null, null)
                    exportFailed(
                        outcome.error.message ?: outcome.error.javaClass.simpleName,
                        format, outcome.attempts, outcome.transient
                    )
                }
            }
        } finally {
            snapshot.delete()
        }
    }

    /**
     * A stable copy of the live database to stream from, or null if it cannot be
     * made. Folds the journal into the main file first, matching the pre-prune
     * snapshot, so the copy is one coherent database rather than a file caught
     * mid-write.
     */
    private fun createSnapshot(dbFile: File): File? {
        val dir = File(context.cacheDir, "backup-snapshots")
        return try {
            dir.mkdirs()
            // Unique per run: a manual backup can overlap the periodic worker,
            // and two runs must never delete or stream each other's snapshot.
            val target = File.createTempFile("snapshot-", ".db", dir)
            // Sweep only snapshots old enough to be a previous crash's leftovers.
            val staleBefore = System.currentTimeMillis() - SNAPSHOT_TTL_MS
            dir.listFiles()?.forEach { if (it != target && it.lastModified() < staleBefore) it.delete() }
            runCatching { db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).close() }
            // Hold a transaction while copying so a concurrent message write
            // cannot land in the file mid-copy and leave a torn or stale
            // snapshot behind; no writes happen on this connection meanwhile.
            val database = db.writableDatabase
            database.beginTransaction()
            try {
                dbFile.copyTo(target, overwrite = true)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    /** Opens the destination document in the configured location. */
    private fun createBackupTarget(context: Context, name: String): android.net.Uri? {
        val resolver = context.contentResolver
        val custom = settings.backupTreeUri.takeIf { it.isNotEmpty() }
        // A user-chosen location must never silently fall back to internal
        // storage: fail instead, so they know the backup did not go where
        // they asked (e.g. revoked SD-card access).
        return if (custom != null) {
            val treeUri = android.net.Uri.parse(custom)
            android.provider.DocumentsContract.createDocument(
                resolver,
                android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                ),
                "application/octet-stream",
                name
            )
        } else {
            resolver.insert(
                MediaStore.Files.getContentUri("external"),
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/Messages")
                    runCatching { put(MediaStore.MediaColumns.IS_PENDING, 1) }
                }
            )
        }
    }

    /** Publishes the completed document (SAF rename, or MediaStore pending off). */
    private fun finalizeBackupTarget(
        context: Context,
        target: android.net.Uri,
        finalName: String?
    ): Boolean = runCatching {
        val resolver = context.contentResolver
        if (finalName != null) {
            android.provider.DocumentsContract.renameDocument(resolver, target, finalName) != null
        } else {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(target, values, null, null) > 0
        }
    }.getOrDefault(false)

    private fun exportFailed(
        reason: String,
        format: String = PIN_FORMAT,
        attempts: Int = 1,
        transient: Boolean = false
    ): ExportResult.Error {
        recordTransfer(
            TransferOperation.EXPORT, format, EXPORT_MODE, false, reason, attempts = attempts
        )
        return ExportResult.Error(reason, attempts, transient)
    }


    sealed interface ImportResult {
        /** [merged] is the number of messages added, non-null only for a merge import. */
        data class Success(
            val merged: Int? = null,
            val attempts: Int = 1
        ) : ImportResult

        data class Error(
            val message: String,
            val attempts: Int = 1,
            /** Whether another attempt could plausibly have helped. */
            val transient: Boolean = false
        ) : ImportResult
    }

    /**
     * Why a message in an incoming backup was not written.
     *
     * The counts are the only record that a merge left rows behind. Without
     * them "merged 4,000" reads as a clean run when 600 were already there.
     */
    object Conflict {
        const val ALREADY_PRESENT = "already present"
        const val PROVIDER_ID_TAKEN = "provider id already used"
        const val PROVIDER_ID_DROPPED = "provider id from another device"
        const val CONVERSATION_MERGED = "conversation matched an existing one"
        const val CONVERSATION_UNRESOLVED = "conversation could not be matched"
        const val RECORD_UNREADABLE = "record could not be read"
        const val PART_TOO_LARGE = "attachment too large"
    }

    /**
     * How a streaming import went.
     *
     * [skipped] and [truncated] are reported rather than swallowed: a 50k backup
     * that silently loses records to a damaged line or an oversized photo is
     * worse than one that says so.
     */
    data class ImportReport(
        val added: Int,
        val seen: Int,
        val skipped: Int,
        val truncated: Boolean = false,
        /** Reason -> count; see [Conflict]. Empty for a run with nothing lost. */
        val conflicts: Map<String, Int> = emptyMap()
    )

    /** Bumps [reason] in a running tally, so each site reports its own loss. */
    private fun MutableMap<String, Int>.count(reason: String, by: Int = 1) {
        if (by <= 0) return
        this[reason] = (this[reason] ?: 0) + by
    }

    /**
     * Writes one run to the transfer log.
     *
     * Recorded here rather than in the ViewModel so every path that reaches the
     * database is logged, including the debug probes the regression scripts
     * drive — a script asserting on a conflict count depends on the same call
     * the UI makes.
     */
    private fun recordTransfer(
        operation: TransferOperation,
        format: String,
        mode: String,
        succeeded: Boolean,
        detail: String,
        added: Int = 0,
        seen: Int = 0,
        skipped: Int = 0,
        attempts: Int = 1,
        recovered: Boolean = false,
        conflicts: Map<String, Int> = emptyMap()
    ) {
        TransferLogStore.append(
            context,
            TransferEntry(
                timestamp = System.currentTimeMillis(),
                operation = operation,
                format = format,
                mode = mode,
                succeeded = succeeded,
                detail = if (attempts > 1) "$detail (after $attempts attempts)" else detail,
                added = added,
                seen = seen,
                skipped = skipped,
                attempts = attempts,
                recovered = recovered,
                conflicts = conflicts.filterValues { it > 0 }
            )
        )
    }

    /** Copies an imported MMS attachment into app storage and returns its URI. */
    private fun storeImportedAttachment(
        bytes: ByteArray,
        mime: String,
        name: String,
        timestamp: Long,
        index: Int
    ): String {
        return try {
            val dir = File(context.filesDir, "mms-import").apply { mkdirs() }
            val fallback = "part_$index.${SmsIeBackup.extensionFor(mime)}"
            val safeName = name.ifBlank { fallback }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
            val file = File(dir, "${timestamp}_${index}_$safeName")
            file.writeBytes(bytes)
            // FileProvider is the authoritative URI builder: the old hand-made
            // path did not match the declared <files-path name="mms-import">,
            // so imported pictures could not be read back after the import.
            androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", file
            ).toString()
        } catch (_: Exception) {
            ""
        }
    }

    private fun looksLikeQuikBackup(context: Context, uri: android.net.Uri): Boolean =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val head = CharArray(8192)
                val n = stream.bufferedReader(Charsets.UTF_8).read(head)
                n > 0 && QuikBackup.looksLikeQuik(String(head, 0, n))
            } ?: false
        }.getOrDefault(false)

    fun importSmsIeFrom(
        context: Context,
        uri: android.net.Uri,
        mode: ImportMode = ImportMode.MERGE,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): ImportResult {
        // QUIK backups are a single JSON object; if one was picked through the
        // sms-ie entry, read it with the streaming QUIK importer instead of
        // counting every pretty-printed line as an unreadable record (#780).
        if (looksLikeQuikBackup(context, uri)) {
            return importQuikFrom(context, uri, mode, onProgress)
        }
        val staged = SmsIeReader.stage(context, uri, context.cacheDir)
            ?: run {
                recordTransfer(
                    TransferOperation.IMPORT, SMS_IE_FORMAT, mode.name, false,
                    "Cannot read that backup file"
                )
                return ImportResult.Error("Cannot read that backup file")
            }
        return staged.use {
            val report = importStaged(staged, mode, onProgress)
            when {
                report.seen == 0 -> {
                    recordTransfer(
                        TransferOperation.IMPORT, SMS_IE_FORMAT, mode.name, false,
                        "No messages found in that backup"
                    )
                    ImportResult.Error("No messages found in that backup")
                }
                // Partial success is still success: a backup with one unreadable
                // record should not read as a total failure to the user.
                else -> {
                    // Mirror into the system SMS store, so the phone's own
                    // messaging app shows the imported history too. Without this
                    // an sms-ie import lives only here, and the user finds their
                    // backup missing from the app they actually use day to day.
                    pushLocalMessagesToProvider()
                    recordTransfer(
                        TransferOperation.IMPORT, SMS_IE_FORMAT, mode.name, true,
                        "Imported ${report.added} of ${report.seen} message(s)",
                        added = report.added,
                        seen = report.seen,
                        skipped = report.skipped,
                        conflicts = report.conflicts
                    )
                    ImportResult.Success(report.added)
                }
            }
        }
    }

    /**
     * Imports a QUIK (QKSMS) backup.
     *
     * The file is converted to the sms-ie record shape and then handed to
     * [importStaged], so dedupe, merge/replace, the provider mirror and the
     * transfer log all behave exactly as they do for an sms-ie import. QUIK's
     * format carries nothing else — its own screen says only SMS is supported —
     * so "everything" here means every field it does write, including read
     * state and the sent timestamp.
     */
    fun importQuikFrom(
        context: Context,
        uri: android.net.Uri,
        mode: ImportMode = ImportMode.MERGE,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): ImportResult {
        val staged = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                SmsIeReader.stageQuik(stream, context.cacheDir)
            }
        }.getOrNull()
        if (staged == null) {
            recordTransfer(
                TransferOperation.IMPORT, QuikBackup.FORMAT, mode.name, false,
                "Cannot read that QUIK backup"
            )
            return ImportResult.Error("Cannot read that QUIK backup")
        }
        return staged.use {
            if (staged.messageFile.length() == 0L) {
                recordTransfer(
                    TransferOperation.IMPORT, QuikBackup.FORMAT, mode.name, false,
                    "No messages found in that backup"
                )
                ImportResult.Error("No messages found in that backup")
            } else {
                val report = importStaged(staged, mode, onProgress)
                pushLocalMessagesToProvider()
                recordTransfer(
                    TransferOperation.IMPORT, QuikBackup.FORMAT, mode.name, true,
                    "Imported ${report.added} of ${report.seen} message(s)",
                    added = report.added,
                    seen = report.seen,
                    skipped = report.skipped,
                    conflicts = report.conflicts
                )
                ImportResult.Success(report.added)
            }
        }
    }

    /**
     * Streams a staged backup into the database.
     *
     * Three things make this survive a 50k-message backup with images:
     *
     *  - records are read and written one at a time, in batches, so neither the
     *    message list nor the MMS payload is ever fully resident;
     *  - conversations are looked up through a map built once, instead of
     *    re-scanning the whole table per message, which was quadratic;
     *  - a record that fails to insert costs that record, not the batch and not
     *    the import. One bad row used to discard everything with it.
     */
    fun importStaged(
        staged: SmsIeReader.Staged,
        mode: ImportMode = ImportMode.MERGE,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): ImportReport {
        val replacing = SmsIeBackupPolicy.clearsExisting(mode)
        if (replacing) {
            // A Replace import used to wipe the live history before checking
            // whether the file held a single readable record, so picking the
            // wrong file emptied the app (#780). Only clear once something
            // readable is actually present.
            val hasReadable = SmsIeReader.anyRecord(staged) { json ->
                SmsIeBackup.record(json) { name ->
                    if (staged.wasSkipped(name)) null else staged.partBytes(name)
                } != null
            }
            if (!hasReadable) {
                return ImportReport(
                    added = 0,
                    seen = 0,
                    skipped = 0,
                    truncated = staged.skippedParts.isNotEmpty(),
                    conflicts = if (staged.skippedParts.isEmpty()) emptyMap()
                    else mapOf(Conflict.PART_TOO_LARGE to staged.skippedParts.size)
                )
            }
        }
        val replaceGuard = if (replacing) beginStagedReplaceGuard() else null
        if (replacing && replaceGuard == null) {
            return ImportReport(
                added = 0,
                seen = 0,
                skipped = 0,
                truncated = staged.skippedParts.isNotEmpty()
            )
        }
        var replaceCompleted = false
        try {
        if (replacing) clearAllMessages()

        val database = db.writableDatabase
        val byAddress = HashMap<String, Long>()
        database.rawQuery("SELECT id, address FROM conversations", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val address = c.getString(1) ?: continue
                byAddress[address] = id
                // Also key the canonical spelling, so a backup written with a
                // different national/E.164 formatting still finds the thread.
                val canon = canonical(address)
                if (canon != address) byAddress.putIfAbsent(canon, id)
            }
        }

        // Existing groups, keyed by their participant set, so a merge import
        // files straight back into the thread the user already has.
        val groupIds = HashMap<String, Long>()
        run {
            val byConversation = HashMap<Long, MutableList<String>>()
            database.rawQuery(
                "SELECT conversation_id, address FROM conversation_recipients", null
            ).use { c ->
                while (c.moveToNext()) {
                    byConversation.getOrPut(c.getLong(0)) { mutableListOf() } += c.getString(1)
                }
            }
            byConversation.forEach { (id, people) ->
                if (people.size > 1) groupIds.putIfAbsent(ImportGroups.key(people), id)
            }
        }
        val ownNumbers = ownNumbersBlocking()

        val batch = ArrayList<SmsIeBackup.Message>(IMPORT_BATCH)
        var added = 0
        var seen = 0
        var skipped = 0
        var truncated = staged.skippedParts.isNotEmpty()
        val conflicts = LinkedHashMap<String, Int>()
        conflicts.count(Conflict.PART_TOO_LARGE, staged.skippedParts.size)
        // Only meaningful when merging. After a Replace the table is empty, so
        // seeding from it would cost a full scan to find nothing.
        val known = if (SmsIeBackupPolicy.clearsExisting(mode)) HashSet()
        else existingMessageKeys()

        fun flush() {
            if (batch.isEmpty()) return
            val rows = batch.sortedBy { it.timestamp }
            batch.clear()
            // Snapshot the shared tally so a retried batch starts from the state
            // before its rolled-back attempt rather than double-counting it.
            val baseAdded = added
            val baseSkipped = skipped
            val baseConflicts = LinkedHashMap(conflicts)
            val baseKnown = HashSet(known)
            val baseByAddress = HashMap(byAddress)
            val baseGroupIds = HashMap(groupIds)
            val outcome = TransferRetry.run {
                added = baseAdded
                skipped = baseSkipped
                conflicts.clear()
                conflicts.putAll(baseConflicts)
                known.clear()
                known.addAll(baseKnown)
                byAddress.clear()
                byAddress.putAll(baseByAddress)
                groupIds.clear()
                groupIds.putAll(baseGroupIds)
                database.beginTransaction()
                try {
                    for (msg in rows) {
                        val address = canonical(msg.address).ifEmpty { msg.address }
                        val group = if (msg.isMms) {
                            ImportGroups.members(msg.address, msg.recipients, ownNumbers)
                        } else {
                            emptyList()
                        }
                        val groupKey = if (group.size > 1) ImportGroups.key(group) else null
                        val threadKey = if (groupKey != null && msg.threadId > 0) {
                            "thread:${msg.threadId}"
                        } else {
                            null
                        }
                        var cid: Long? = if (groupKey != null) {
                            groupIds[groupKey] ?: threadKey?.let { groupIds[it] }
                        } else {
                            byAddress[address] ?: byAddress[msg.address]
                        }
                        if (cid == null && groupKey != null) {
                            // A thread from another phone has no usable address,
                            // so the first member stands in for it; the group's
                            // identity is the participant set.
                            cid = database.insert("conversations", null, ContentValues().apply {
                                put("address", group.first())
                                put("name", "")
                            })
                            if (cid <= 0) {
                                skipped++
                                conflicts.count(Conflict.CONVERSATION_UNRESOLVED)
                                continue
                            }
                            for (person in group) {
                                database.execSQL(
                                    "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                                    arrayOf<Any>(cid, person)
                                )
                                upsertParticipant(database, person)
                            }
                            ensureGroupTitle(cid)
                        } else if (cid == null) {
                            cid = database.insert("conversations", null, ContentValues().apply {
                                put("address", address)
                                put("name", contactNameFor(address) ?: address)
                            })
                            if (cid <= 0) {
                                skipped++
                                conflicts.count(Conflict.CONVERSATION_UNRESOLVED)
                                continue
                            }
                            byAddress[address] = cid
                        } else if (groupKey != null) {
                            // The thread may have gained a member since its first
                            // message; keep the roster complete.
                            for (person in group) {
                                database.execSQL(
                                    "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                                    arrayOf<Any>(cid, person)
                                )
                            }
                        }
                        if (groupKey != null) {
                            groupIds[groupKey] = cid
                            threadKey?.let { groupIds[it] = cid }
                        }
                        val transport = if (msg.isMms) MmsSupport.TRANSPORT_MMS else MmsSupport.TRANSPORT_SMS
                        val baseKey = messageKey(address, msg.timestamp, msg.isMe, msg.body, transport)
                        val parts = msg.attachments.ifEmpty {
                            msg.imageBytes?.let {
                                listOf(SmsIeBackup.Attachment(it, msg.imageMime, msg.imageName))
                            } ?: emptyList()
                        }
                        var insertedAny = false
                        if (parts.isEmpty()) {
                            if (!known.add(baseKey)) {
                                skipped++
                                conflicts.count(Conflict.ALREADY_PRESENT)
                                continue
                            }
                            val row = database.insert("messages", null, ContentValues().apply {
                                put("conversation_id", cid)
                                put("body", msg.body)
                                put("timestamp", msg.timestamp)
                                put("is_me", if (msg.isMe) 1 else 0)
                                put("status", msg.status)
                                put("transport", transport)
                                put("media_type", "text")
                                put("media_uri", "")
                                // In a group bubble the sender is what labels it.
                                if (groupKey != null && !msg.isMe) put("address", msg.address)
                            })
                            if (row <= 0) {
                                skipped++
                                conflicts.count(Conflict.RECORD_UNREADABLE)
                                continue
                            }
                            insertedAny = true
                            added++
                        } else {
                            parts.forEachIndexed { index, part ->
                                val rowBody = if (index == 0) msg.body else ""
                                val rowBaseKey = if (index == 0) {
                                    baseKey
                                } else {
                                    messageKey(address, msg.timestamp, msg.isMe, rowBody, transport)
                                }
                                val key = if (index == 0) rowBaseKey else "$rowBaseKey|part$index"
                                if (!known.add(key)) {
                                    skipped++
                                    conflicts.count(Conflict.ALREADY_PRESENT)
                                    return@forEachIndexed
                                }
                                val row = database.insert("messages", null, ContentValues().apply {
                                    put("conversation_id", cid)
                                    put("body", rowBody)
                                    put("timestamp", msg.timestamp)
                                    put("is_me", if (msg.isMe) 1 else 0)
                                    put("status", msg.status)
                                    put("transport", transport)
                                    put("media_type", MmsSupport.mediaKind(part.mime))
                                    put(
                                        "media_uri",
                                        storeImportedAttachment(
                                            part.bytes, part.mime, part.name,
                                            msg.timestamp, index
                                        )
                                    )
                                    if (groupKey != null && !msg.isMe) put("address", msg.address)
                                })
                                if (row <= 0) {
                                    skipped++
                                    conflicts.count(Conflict.RECORD_UNREADABLE)
                                    return@forEachIndexed
                                }
                                insertedAny = true
                                added++
                            }
                        }
                        if (insertedAny && !msg.isMe && !msg.read) {
                            database.execSQL(
                                "UPDATE conversations SET unread_count=unread_count+1 WHERE id=?",
                                arrayOf(cid)
                            )
                        }
                        if (insertedAny) upsertParticipant(database, address)
                    }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
            }
            if (outcome is TransferRetry.Result.Failure) {
                // A batch that keeps failing must not take the rest of the
                // import with it; the rows already written in it are lost, and
                // that is reported rather than hidden.
                added = baseAdded
                skipped = baseSkipped + rows.size
                conflicts.clear()
                conflicts.putAll(baseConflicts)
                conflicts.count(Conflict.RECORD_UNREADABLE, rows.size)
                Log.w(
                    "SmsIeImport",
                    "batch failed after ${outcome.attempts} attempt(s): ${outcome.error.message}"
                )
            }
        }

        SmsIeReader.forEachRecord(staged) { json ->
            val msg = SmsIeBackup.record(json) { name ->
                if (staged.wasSkipped(name)) null else staged.partBytes(name)
            }
            seen++
            if (msg == null) {
                skipped++
                conflicts.count(Conflict.RECORD_UNREADABLE)
            } else {
                batch.add(msg)
                if (batch.size >= IMPORT_BATCH) flush()
            }
            if (seen % IMPORT_PROGRESS_EVERY == 0) onProgress?.invoke(seen, 0)
        }
        flush()

        refreshConversationSnippets()
        reMigrateParticipants()
        notifyChanged()
        onProgress?.invoke(seen, seen)
        replaceCompleted = true
        return ImportReport(added, seen, skipped, truncated, conflicts)
        } catch (t: Throwable) {
            if (replaceGuard != null && !restoreStagedReplaceGuard(replaceGuard)) {
                Log.w(TAG_IMPORT, "pre-import snapshot kept for recovery")
            }
            throw t
        } finally {
            if (replaceCompleted && replaceGuard != null) clearStagedReplaceGuard(replaceGuard)
        }
    }

    /**
     * Identity of a message for duplicate detection: the same conversation, the
     * same instant, the same direction, transport and text. Deliberately not the
     * provider id — that belongs to whichever device issued it.
     */
    private fun messageKey(
        address: String,
        timestamp: Long,
        isMe: Boolean,
        body: String,
        transport: String
    ): String = "$address|$timestamp|${if (isMe) 1 else 0}|$transport|$body"

    /** Keys for every message already stored, so a merge can skip repeats. */
    private fun existingMessageKeys(): HashSet<String> {
        val keys = HashSet<String>()
        val addressByConvo = HashMap<Long, String>()
        db.readableDatabase.rawQuery("SELECT id, address FROM conversations", null).use { c ->
            while (c.moveToNext()) addressByConvo[c.getLong(0)] = c.getString(1) ?: ""
        }
        val counts = HashMap<String, Int>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id, timestamp, is_me, body, transport FROM messages", null
        ).use { c ->
            while (c.moveToNext()) {
                val address = addressByConvo[c.getLong(0)] ?: continue
                val key = messageKey(
                    address, c.getLong(1), c.getInt(2) == 1,
                    c.getString(3) ?: "", c.getString(4) ?: ""
                )
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        for ((key, count) in counts) {
            keys += key
            // Multi-attachment imports give the extra rows (which share an
            // empty body) a deterministic "|partN" suffix; include those so a
            // repeated import skips them instead of duplicating every extra part.
            for (i in 1..count) keys += "$key|part$i"
        }
        return keys
    }

    /**
     * Snapshots the live database before a streaming Replace import clears it.
     * If the process dies mid-import, [recoverInterruptedImport] restores this
     * snapshot on the next launch instead of leaving a half-imported history.
     */
    private fun beginStagedReplaceGuard(): File? {
        val dbFile = context.getDatabasePath(DB_NAME)
        val backupFile = File(dbFile.parent, PRE_IMPORT_BACKUP_NAME)
        val marker = File(dbFile.parent, REPLACE_PENDING_NAME)
        val snapshot = createSnapshot(dbFile) ?: return null
        return try {
            snapshot.copyTo(backupFile, overwrite = true)
            marker.writeText("replace")
            marker
        } catch (e: Exception) {
            backupFile.delete()
            marker.delete()
            null
        } finally {
            snapshot.delete()
        }
    }

    private fun clearStagedReplaceGuard(marker: File?) {
        if (marker == null) return
        val dbFile = context.getDatabasePath(DB_NAME)
        File(dbFile.parent, PRE_IMPORT_BACKUP_NAME).delete()
        marker.delete()
    }

    /** Puts the pre-import snapshot back after a failed Replace import. */
    private fun restoreStagedReplaceGuard(marker: File): Boolean {
        val dbFile = context.getDatabasePath(DB_NAME)
        val backupFile = File(dbFile.parent, PRE_IMPORT_BACKUP_NAME)
        if (!backupFile.isFile || !beginDatabaseSwap()) return false
        return try {
            runCatching { db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).close() }
            runCatching { db.close() }
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            backupFile.copyTo(dbFile, overwrite = true)
            db = Db(context)
            blockedCache.clear()
            marker.delete()
            backupFile.delete()
            notifyChanged()
            true
        } catch (e: Exception) {
            Log.w(TAG_IMPORT, "could not restore pre-import snapshot: ${e.message}")
            false
        } finally {
            endDatabaseSwap()
        }
    }

    /** Drops every stored message and conversation, leaving settings intact. */
    fun clearAllMessages() {
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            // scheduled_messages has no foreign key to conversations, so it has
            // to be cleared explicitly or a replace-import leaves orphan alarms.
            database.execSQL("DELETE FROM scheduled_messages")
            database.execSQL("DELETE FROM message_provider_ids")
            database.execSQL("DELETE FROM messages")
            database.execSQL("DELETE FROM conversations")
            database.execSQL("DELETE FROM participants")
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        notifyChanged()
    }

    fun importDatabase(
        context: Context,
        sourceUri: android.net.Uri,
        pin: String?,
        mode: ImportMode = ImportMode.REPLACE,
        onProgress: (Int) -> Unit = {}
    ): ImportResult {
        val dbFile = context.getDatabasePath(DB_NAME)
        val backupFile = File(dbFile.parent, PRE_IMPORT_BACKUP_NAME)
        val tempFile = File(dbFile.parent, IMPORT_TEMP_NAME)
        try {
            val isPin = peekBackupFormat(context, sourceUri) == BackupFormat.PIN
            if (isPin && pin == null) {
                return ImportResult.Error("Backup is PIN-protected. Enter the PIN to import.")
            }
            // Stage the file first, and never touch the live DB until it is
            // verified. A plain SQLite backup is copied as-is: attempting to
            // decrypt it and then re-opening the source to recover was how a
            // perfectly good backup came back as "corrupted", because the second
            // read produced nothing and the check then saw an empty file.
            val format = peekBackupFormat(context, sourceUri)
            if (format == BackupFormat.PIN && pin == null) {
                return ImportResult.Error("Backup is PIN-protected. Enter the PIN to import.")
            }

            // A transient read failure is retried with backoff; a rejected PIN
            // is not, because no number of retries can change it.
            val staging = stageBackup(context, sourceUri, format, pin, tempFile)
            val staged: Boolean
            val attempts: Int
            when (staging) {
                is TransferRetry.Result.Success -> {
                    staged = staging.value
                    attempts = staging.attempts
                }
                is TransferRetry.Result.Failure -> {
                    tempFile.delete()
                    val reason = "Cannot open backup file"
                    recordTransfer(
                        TransferOperation.IMPORT, format.name, mode.name, false, reason,
                        attempts = staging.attempts
                    )
                    return ImportResult.Error(reason, staging.attempts, staging.transient)
                }
            }

            if (!staged) {
                tempFile.delete()
                val reason =
                    if (format == BackupFormat.PIN) "Wrong PIN or corrupted file"
                    else "Cannot decrypt this backup on this device"
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, false, reason,
                    attempts = attempts
                )
                return ImportResult.Error(reason, attempts)
            }
            Log.i(
                TAG_IMPORT,
                "staged ${tempFile.length()} bytes from ${sourceUri.lastPathSegment} ($format)"
            )

            // Validate the temp file is a real SQLite database
            if (!isValidSqliteFile(tempFile)) {
                Log.e(
                    TAG_IMPORT,
                    "temp file is not a SQLite database: ${tempFile.length()} bytes " +
                        "header=${runCatching {
                            RandomAccessFile(tempFile, "r").use { raf ->
                                ByteArray(16).also { raf.readFully(it) }
                            }.joinToString("") { b -> "%02x".format(b) }
                        }.getOrNull()}"
                )
                tempFile.delete()
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, false,
                    "Invalid or corrupted backup file", attempts = attempts
                )
                return ImportResult.Error("Invalid or corrupted backup file", attempts)
            }
            if (!isHealthySqliteFile(tempFile)) {
                tempFile.delete()
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, false,
                    "Backup failed its integrity check", attempts = attempts
                )
                return ImportResult.Error("Invalid or corrupted backup file", attempts)
            }

            // A backup can be older (SQLite upgrades it), the same, or newer.
            // A newer file must never be swapped in: SQLiteOpenHelper refuses to
            // open it and the live database is left unopenable. The row-wise
            // merge reads only the columns this build knows, so the messages
            // still come back; "Restore (replace all)" empties the history first.
            val backupVersion = BackupSchema.read(tempFile)
            val relation = BackupSchema.relation(backupVersion, DB_VERSION)
            Log.i(
                TAG_IMPORT,
                "backup schema v${backupVersion ?: "unknown"} app v$DB_VERSION ($relation)"
            )
            // Extract attachments/avatars/settings before the DB work so the
            // merge can point restored rows at this device's copies. The
            // files live in new app-owned paths and never overwrite live data.
            val prepared = BackupPayload.prepare(context, tempFile)

            if (mode == ImportMode.MERGE || !BackupSchema.importsDirectly(relation)) {
                val clearFirst = SmsIeBackupPolicy.clearsExisting(mode)
                when (val merge = TransferRetry.run {
                    if (prepared == null) mergeDatabase(tempFile, onProgress, clearFirst)
                    else mergeDatabase(tempFile, onProgress, clearFirst, prepared)
                }) {
                    is TransferRetry.Result.Failure -> {
                        tempFile.delete()
                        val reason =
                            "Merge failed: ${merge.error.message ?: merge.error.javaClass.simpleName}"
                        recordTransfer(
                            TransferOperation.IMPORT, format.name, mode.name, false, reason,
                            attempts = merge.attempts
                        )
                        return ImportResult.Error(reason, merge.attempts, merge.transient)
                    }
                    is TransferRetry.Result.Success -> {
                        val merged = merge.value
                        tempFile.delete()
                        pushLocalMessagesToProvider()
                        reMigrateParticipants()
                        BackupPayload.apply(context, prepared, replace = clearFirst)
                        runCatching { ScheduledMessageSender.rescheduleAll(context) }
                        runCatching { ScheduledNotifications.sync(context) }
                        notifyChanged()
                        val note = if (relation == BackupSchema.Relation.NEWER) {
                            "Restored ${merged.added} message(s) from a newer backup " +
                                "(v$backupVersion); fields this build does not know were skipped"
                        } else {
                            "Merged ${merged.added} message(s)"
                        }
                        recordTransfer(
                            TransferOperation.IMPORT, format.name, mode.name, true,
                            note, added = merged.added,
                            attempts = attempts, conflicts = merged.conflicts
                        )
                        return ImportResult.Success(merged.added, attempts)
                    }
                }
            }

            // Backup current DB in case swap fails
            onProgress(countMessages(tempFile))

            if (!beginDatabaseSwap()) {
                tempFile.delete()
                val reason = "Background sync is still running; try restoring again"
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, false, reason,
                    attempts = attempts
                )
                return ImportResult.Error(reason, attempts, transient = true)
            }
            try {
            // Flush and close the live database before copying it aside: a copy
            // taken while WAL held recent messages could roll back to a file
            // missing them if the swap then failed.
            runCatching { db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).close() }
            db.close()
            // The old WAL/SHM belong to the old file; leaving them next to the
            // new one makes SQLite apply a mismatched journal and report the
            // database as corrupt, which makes Android delete it.
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            val pendingMarker = File(dbFile.parent, RESTORE_PENDING_NAME)
            try {
                dbFile.copyTo(backupFile, overwrite = true)
                runCatching { pendingMarker.writeText(format.name) }
                var moved = tempFile.renameTo(dbFile)
                if (!moved && tempFile.exists()) {
                    // Some filesystems refuse rename-over-existing; the pre-import
                    // copy is already on disk, so deleting the destination first is
                    // recoverable by recoverInterruptedImport if the process dies.
                    if (dbFile.delete()) moved = tempFile.renameTo(dbFile)
                }
                if (!moved || !dbFile.exists() || tempFile.exists()) {
                    // Restore from backup
                    if (backupFile.isFile) backupFile.copyTo(dbFile, overwrite = true)
                    File(dbFile.path + "-wal").delete()
                    File(dbFile.path + "-shm").delete()
                    pendingMarker.delete()
                    db = Db(context)
                    recordTransfer(
                        TransferOperation.IMPORT, format.name, mode.name, false,
                        "Failed to replace database file", attempts = attempts
                    )
                    return ImportResult.Error("Failed to replace database file", attempts)
                }
                db = Db(context)
                // The swapped file carries its own blocklist.
                blockedCache.clear()
                // Point the restored rows at the copies extracted on this
                // device, and keep the payload itself out of the live database.
                BackupPayload.rewriteSwappedDatabase(db.writableDatabase, prepared)
                // A restored backup should be fully visible: lift any
                // conversations that were in the trash when the backup was made,
                // and keep them out of the Archive for the same reason (#405).
                db.writableDatabase.execSQL(
                    "UPDATE conversations SET deleted_at=0,archived=0 WHERE deleted_at>0"
                )
                db.writableDatabase.execSQL("UPDATE messages SET deleted_at=0")
                // Apply settings/avatar before the payload marker is dropped;
                // if the process dies earlier, startup recovery replays these
                // idempotent steps from the payload tables.
                BackupPayload.apply(context, prepared, replace = true)
                // Mirror the restored history into the system SMS store.
                pushLocalMessagesToProvider()
                reMigrateParticipants()
                runCatching { ScheduledMessageSender.rescheduleAll(context) }
                runCatching { ScheduledNotifications.sync(context) }
                // Completing marker: drop the payload tables LAST.
                BackupPayload.dropPayloadTables(db.writableDatabase)
                pendingMarker.delete()
                // Clean up
                tempFile.delete()
                backupFile.delete()
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, true,
                    "Restored backup", attempts = attempts
                )
                return ImportResult.Success(null, attempts)
            } catch (e: Exception) {
                // Restore the pre-import copy even if the new file already
                // replaced the live path, so a failure half-way through the
                // post-swap rewrite cannot lose the original history.
                runCatching { db.close() }
                if (backupFile.isFile) {
                    runCatching { backupFile.copyTo(dbFile, overwrite = true) }
                    File(dbFile.path + "-wal").delete()
                    File(dbFile.path + "-shm").delete()
                }
                pendingMarker.delete()
                db = Db(context)
                tempFile.delete()
                val reason = "Database swap failed: ${e.message ?: e.javaClass.simpleName}"
                recordTransfer(
                    TransferOperation.IMPORT, format.name, mode.name, false, reason,
                    attempts = attempts
                )
                return ImportResult.Error(reason, attempts, TransferRetry.isTransient(e))
            }
            } finally {
                endDatabaseSwap()
            }
        } catch (e: Exception) {
            tempFile.delete()
            val reason = "Import failed: ${e.message ?: e.javaClass.simpleName}"
            recordTransfer(TransferOperation.IMPORT, BackupFormat.RAW.name, mode.name, false, reason)
            return ImportResult.Error(reason, transient = TransferRetry.isTransient(e))
        }
    }

    /**
     * Reads the source into [tempFile], retrying a transient read failure.
     *
     * Returns false rather than throwing when the stream opened but the
     * container did not decode — a wrong PIN or a corrupt file — because that is
     * permanent and a retry would only re-reject it.
     */
    private fun stageBackup(
        context: Context,
        sourceUri: android.net.Uri,
        format: BackupFormat,
        pin: String?,
        tempFile: File
    ): TransferRetry.Result<Boolean> = TransferRetry.run {
        var decrypted = false
        val opened = context.contentResolver.openInputStream(sourceUri)?.use { inp ->
            FileOutputStream(tempFile).use { out ->
                when (format) {
                    BackupFormat.PIN -> decrypted = BackupCrypto.decryptWithPin(inp, out, pin!!)
                    BackupFormat.RAW -> {
                        inp.copyTo(out)
                        decrypted = true
                    }
                    // Legacy keystore-bound. A wrong or absent key fails the
                    // GCM tag, which is the correct outcome rather than
                    // silently importing an empty database.
                    BackupFormat.LEGACY -> decrypted = BackupCrypto.decrypt(inp, out)
                }
            }
            true
        }
        if (opened == null) throw IOException("cannot open backup file")
        decrypted
    }

    /**
     * Repairs the database if a REPLACE import died mid-swap.
     *
     * Called once at startup before anything opens the database. The importer
     * keeps the pre-import copy and the verified temp file beside the live
     * database until the swap is complete; if the live file is gone, one of
     * those is the whole history and is promoted back. If the live file is
     * healthy, the leftovers are just scratch and are removed.
     */
    fun recoverInterruptedImport() {
        val dbFile = context.getDatabasePath(DB_NAME)
        val preImport = File(dbFile.parent, PRE_IMPORT_BACKUP_NAME)
        val temp = File(dbFile.parent, IMPORT_TEMP_NAME)
        val replaceMarker = File(dbFile.parent, REPLACE_PENDING_NAME)
        if (replaceMarker.isFile) {
            val recovered = preImport.isFile && runCatching {
                File(dbFile.path + "-wal").delete()
                File(dbFile.path + "-shm").delete()
                preImport.copyTo(dbFile, overwrite = true)
                dbFile.isFile && dbFile.length() > 0L
            }.getOrDefault(false)
            if (recovered) {
                Log.w(TAG_IMPORT, "recovered an interrupted Replace import from $PRE_IMPORT_BACKUP_NAME")
                recordTransfer(
                    TransferOperation.IMPORT, SMS_IE_FORMAT, "replace", true,
                    "Recovered an interrupted Replace import", recovered = true
                )
            }
            replaceMarker.delete()
            preImport.delete()
            return
        }
        val liveExists = dbFile.isFile && dbFile.length() > 0L
        val action = ImportRecovery.decide(
            liveDatabaseExists = liveExists,
            preImportExists = preImport.isFile,
            tempIsValid = temp.isFile && isValidSqliteFile(temp)
        )
        when (action) {
            ImportRecovery.Action.RESTORE_PRE_IMPORT -> {
                val restored = runCatching { preImport.copyTo(dbFile, overwrite = true) }.isSuccess &&
                    dbFile.isFile && dbFile.length() > 0L
                if (restored) {
                    Log.w(TAG_IMPORT, "recovered an interrupted restore from $PRE_IMPORT_BACKUP_NAME")
                    recordTransfer(
                        TransferOperation.IMPORT, BackupFormat.RAW.name, "replace", true,
                        "Recovered an interrupted restore", recovered = true
                    )
                }
            }
            ImportRecovery.Action.PROMOTE_TEMP -> {
                val promoted = runCatching { temp.copyTo(dbFile, overwrite = true) }.isSuccess &&
                    dbFile.isFile && dbFile.length() > 0L
                if (promoted) {
                    Log.w(TAG_IMPORT, "completed an interrupted restore from $IMPORT_TEMP_NAME")
                    recordTransfer(
                        TransferOperation.IMPORT, BackupFormat.RAW.name, "replace", true,
                        "Completed an interrupted restore", recovered = true
                    )
                }
            }
            ImportRecovery.Action.NONE -> Unit
        }
        // Keep the pre-import copy if the live database is still broken, so the
        // next launch can try again rather than deleting the only history.
        val healthy = dbFile.isFile && dbFile.length() > 0L
        val pendingMarker = File(dbFile.parent, RESTORE_PENDING_NAME)
        if (healthy) {
            // A direct swap can die after the renamed live file is in place but
            // before media refs/settings/cleanup finish. The payload tables are
            // the completion marker; finish the same idempotent steps here.
            var finishedPayload = false
            if (BackupPayload.hasPayloadTables(dbFile)) {
                finishedPayload = runCatching {
                    BackupPayload.finishInterruptedRestore(context, dbFile)
                }.getOrDefault(false)
            }
            val swappedOldFormat = pendingMarker.isFile && !temp.isFile
            if (finishedPayload || swappedOldFormat) {
                if (!finishedPayload) {
                    runCatching {
                        SQLiteDatabase.openDatabase(
                            dbFile.path, null, SQLiteDatabase.OPEN_READWRITE
                        ).use { live ->
                            live.execSQL("UPDATE conversations SET deleted_at=0,archived=0 WHERE deleted_at>0")
                            live.execSQL("UPDATE messages SET deleted_at=0")
                        }
                    }
                }
                recordTransfer(
                    TransferOperation.IMPORT, BackupFormat.RAW.name, "replace", true,
                    "Completed an interrupted restore", recovered = true
                )
            }
            pendingMarker.delete()
            temp.delete()
            preImport.delete()
        } else if (temp.isFile && !isValidSqliteFile(temp)) {
            temp.delete()
        }
    }


    /** Total message rows in a decrypted backup—shown as the target count for a replace import. */
    private fun countMessages(file: File): Int = try {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT COUNT(*) FROM messages", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }
    } catch (_: Exception) {
        0
    }

    /** Merges the backup DB's conversations and messages into the live DB, keeping
     *  existing rows and adding only backup rows not already present. Returns the
     *  number of messages written. */
    private fun mergeDatabase(
        backupFile: File,
        onProgress: (Int) -> Unit,
        clearFirst: Boolean = false,
        prepared: BackupPayload.Prepared? = null
    ): MergeReport {
        val target = db.writableDatabase
        var added = 0
        val conflicts = LinkedHashMap<String, Int>()
        SQLiteDatabase.openDatabase(backupFile.path, null, SQLiteDatabase.OPEN_READONLY).use { backup ->
            // Ids this device's provider actually holds. A backup carries ids from
            // wherever it was made, and those mean nothing here.
            val liveProviderIds = HashSet<Long>()
            runCatching {
                context.contentResolver.query(
                    android.provider.Telephony.Sms.CONTENT_URI,
                    arrayOf(android.provider.Telephony.Sms._ID), null, null, null
                )?.use { c -> while (c.moveToNext()) liveProviderIds.add(c.getLong(0)) }
            }
            val carriedIds = ArrayList<Long>()
            runCatching {
                backup.rawQuery(
                    "SELECT sys_id FROM messages WHERE sys_id>0", null
                ).use { c -> while (c.moveToNext()) carriedIds.add(c.getLong(0)) }
            }
            val adopted = LegacyBackupSchema.adoptProviderIds(carriedIds, liveProviderIds)
            val droppedIds = carriedIds.distinct().size - adopted.size
            conflicts[Conflict.PROVIDER_ID_DROPPED] = droppedIds
            if (droppedIds > 0) {
                Log.i(
                    TAG_IMPORT,
                    "dropped $droppedIds provider id(s) from another device; ${adopted.size} kept"
                )
            }

            val existing = HashSet<String>()
            if (!clearFirst) {
                target.rawQuery("SELECT address FROM conversations", null).use { c ->
                    while (c.moveToNext()) existing.add(c.getString(0))
                }
            }
            val convoMap = HashMap<Long, Long>()
            val backupConvoAddress = HashMap<Long, String>()
            // Newest message per live conversation, refreshed only when merged rows are newer
            val newest = HashMap<Long, Triple<Long, String, Int>>()
            // Merging rows into a conversation already on this device must not
            // make the whole thread unread again (#604); RestoreUnread decides
            // how much of the backup's unread count is still genuinely new.
            val restoredUnread = HashMap<Long, Int>()
            val createdConversations = HashSet<Long>()
            val inboundAdded = HashMap<Long, Int>()
            // Blocked conversations restored before the blocklist table existed
            // still have to show up on the Blocklist screen.
            val restoredBlocks = ArrayList<Pair<String, Long>>()

            // Everything the old row-by-row merge left behind: group rosters,
            // group titles/avatars, categories, stars, sender labels, scheduled
            // messages, filing rules and provider links. Read them up front so
            // one transaction restores a coherent backup.
            val convExtras = HashMap<Long, LegacyBackupSchema.ConversationExtras>()
            val conversationColumns = mutableSetOf<String>()
            backup.rawQuery("PRAGMA table_info(conversations)", null).use { columns ->
                while (columns.moveToNext()) conversationColumns.add(columns.getString(1))
            }
            if (conversationColumns.isNotEmpty()) {
                runCatching {
                    backup.rawQuery(
                        LegacyBackupSchema.conversationExtrasQuery(conversationColumns), null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val deletedReason = if (c.isNull(1)) "manual" else c.getString(1)
                            val groupTitle = if (c.isNull(2)) "" else c.getString(2)
                            val groupTitleCustom = c.getInt(3)
                            val providerThreadId = c.getLong(4)
                            val groupAvatar = if (c.isNull(5)) "" else c.getString(5)
                            val category = if (c.isNull(6)) "" else c.getString(6)
                            convExtras[id] = LegacyBackupSchema.ConversationExtras(
                                deletedReason, groupTitle, groupTitleCustom,
                                providerThreadId, groupAvatar, category
                            )
                        }
                    }
                }.onFailure { Log.w(TAG_IMPORT, "could not read extended conversation columns", it) }
            }

            val backupRecipients = HashMap<Long, MutableList<String>>()
            if (backupHasTable(backup, "conversation_recipients")) {
                backup.rawQuery(
                    "SELECT conversation_id, address FROM conversation_recipients", null
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val address = c.getString(1) ?: continue
                        backupRecipients.getOrPut(id) { mutableListOf() }.add(address)
                    }
                }
            }

            // Existing groups keyed by their participant set, so a merged group
            // rejoins its own thread instead of colliding with another group
            // that happens to share the primary address.
            val liveGroupIds = HashMap<String, Long>()
            run {
                val byConversation = HashMap<Long, MutableList<String>>()
                target.rawQuery(
                    "SELECT conversation_id, address FROM conversation_recipients", null
                ).use { c ->
                    while (c.moveToNext()) {
                        byConversation.getOrPut(c.getLong(0)) { mutableListOf() } += c.getString(1)
                    }
                }
                byConversation.forEach { (id, people) ->
                    if (people.size > 1) liveGroupIds.putIfAbsent(ImportGroups.key(people), id)
                }
            }

            fun providerThreadFor(desired: Long, excludeId: Long = 0L): Long {
                if (desired <= 0L) return 0L
                val taken = target.rawQuery(
                    "SELECT 1 FROM conversations WHERE provider_thread_id=? AND id<>?",
                    arrayOf(desired.toString(), excludeId.toString())
                ).use { it.moveToFirst() }
                return if (taken) 0L else desired
            }

            val messageMap = HashMap<Long, Long>()

            target.beginTransaction()
            try {
                if (clearFirst) {
                    // "Restore (replace all)" from a file this build cannot open
                    // in place. Inside the merge's own transaction: a failed
                    // import rolls back to the untouched history instead of
                    // leaving nothing behind.
                    target.execSQL("DELETE FROM message_provider_ids")
                    target.execSQL("DELETE FROM conversation_recipients")
                    target.execSQL("DELETE FROM scheduled_messages")
                    target.execSQL("DELETE FROM category_rules")
                    target.execSQL("DELETE FROM messages")
                    target.execSQL("DELETE FROM conversations")
                    target.execSQL("DELETE FROM participants")
                    target.execSQL("DELETE FROM conversation_notifications")
                    target.execSQL("DELETE FROM blocked_numbers")
                }

                val conversationQuery = LegacyBackupSchema.conversationsQuery(conversationColumns)
                backup.rawQuery(conversationQuery, null).use { c ->
                    while (c.moveToNext()) {
                        val backupId = c.getLong(0)
                        val address = c.getString(1)
                        val extras = convExtras[backupId] ?: LegacyBackupSchema.ConversationExtras(
                            "manual", "", 0, 0L, "", ""
                        )
                        val mappedAvatar = prepared?.avatarPaths?.get(extras.groupAvatar)
                            ?: extras.groupAvatar
                        val blocked = c.getInt(LegacyBackupSchema.BLOCKED_INDEX) == 1
                        val blockedAt = c.getLong(LegacyBackupSchema.BLOCKED_AT_INDEX)
                            .takeIf { it > 0 } ?: c.getLong(4)
                        val deletedAt = c.getLong(11)
                        val recipients = backupRecipients[backupId].orEmpty()
                        val groupKey = if (recipients.size > 1) ImportGroups.key(recipients) else null
                        var isNew = false
                        var tId = -1L
                        if (groupKey != null) {
                            val matched = if (clearFirst) null else liveGroupIds[groupKey]
                            if (matched != null) {
                                conflicts.count(Conflict.CONVERSATION_MERGED)
                                existing.add(address)
                                tId = matched
                            } else {
                                val inserted = target.insert(
                                    "conversations", null,
                                    ContentValues().apply {
                                        put("address", address)
                                        put("name", c.getString(2))
                                        put("snippet", c.getString(3))
                                        put("timestamp", c.getLong(4))
                                        put("unread_count", c.getInt(5))
                                        put("last_is_me", c.getInt(6))
                                        put("archived", if (deletedAt > 0) 0 else c.getInt(7))
                                        put("pinned", c.getInt(8))
                                        put("draft", c.getString(9))
                                        put("draft_date", c.getLong(10))
                                        put("deleted_at", 0)
                                        put("deleted_reason", extras.deletedReason)
                                        put("group_title", extras.groupTitle)
                                        put("group_title_custom", extras.groupTitleCustom)
                                        put("provider_thread_id", providerThreadFor(extras.providerThreadId))
                                        put("group_avatar", mappedAvatar)
                                        put("category", extras.category)
                                        put("blocked", if (blocked) 1 else 0)
                                        put("blocked_at", if (blocked) blockedAt else 0L)
                                    }
                                )
                                if (inserted > 0) {
                                    isNew = true
                                    tId = inserted
                                    liveGroupIds[groupKey] = tId
                                    existing.add(address)
                                } else {
                                    conflicts.count(Conflict.CONVERSATION_UNRESOLVED)
                                    continue
                                }
                            }
                        } else {
                            // Prefer a 1:1 thread when an address also names a
                            // group (a group started from that chat shares its
                            // address). Picking the group would file restored
                            // private messages into the wrong thread.
                            val mergedId = if (existing.contains(address)) {
                                target.rawQuery(
                                    """SELECT c.id FROM conversations c WHERE c.address=?
                                       ORDER BY (SELECT COUNT(*) FROM conversation_recipients r
                                                 WHERE r.conversation_id=c.id) ASC, c.id ASC
                                       LIMIT 1""",
                                    arrayOf(address)
                                ).use { q -> if (q.moveToFirst()) q.getLong(0) else -1L }
                            } else {
                                var found = -1L
                                target.rawQuery(
                                    """SELECT c.id, c.address FROM conversations c
                                       ORDER BY (SELECT COUNT(*) FROM conversation_recipients r
                                                 WHERE r.conversation_id=c.id) ASC, c.id ASC""",
                                    null
                                ).use { q ->
                                    while (q.moveToNext()) {
                                        if (samePerson(q.getString(1), address)) {
                                            found = q.getLong(0)
                                            break
                                        }
                                    }
                                }
                                found
                            }
                            if (mergedId > 0L) {
                                conflicts.count(Conflict.CONVERSATION_MERGED)
                                existing.add(address)
                                tId = mergedId
                            } else {
                                val inserted = target.insert(
                                    "conversations", null,
                                    ContentValues().apply {
                                        put("address", address)
                                        put("name", c.getString(2))
                                        put("snippet", c.getString(3))
                                        put("timestamp", c.getLong(4))
                                        put("unread_count", c.getInt(5))
                                        put("last_is_me", c.getInt(6))
                                        put("archived", if (deletedAt > 0) 0 else c.getInt(7))
                                        put("pinned", c.getInt(8))
                                        put("draft", c.getString(9))
                                        put("draft_date", c.getLong(10))
                                        // 0: lift conversations trashed in the backup
                                        put("deleted_at", 0)
                                        put("deleted_reason", extras.deletedReason)
                                        put("group_title", extras.groupTitle)
                                        put("group_title_custom", extras.groupTitleCustom)
                                        put("provider_thread_id", providerThreadFor(extras.providerThreadId))
                                        put("group_avatar", mappedAvatar)
                                        put("category", extras.category)
                                        // Same: a restored blocked sender belongs
                                        // under Spam & blocked, not in the inbox.
                                        put("blocked", if (blocked) 1 else 0)
                                        put("blocked_at", if (blocked) blockedAt else 0L)
                                    }
                                )
                                if (inserted > 0) {
                                    isNew = true
                                    tId = inserted
                                    existing.add(address)
                                } else {
                                    conflicts.count(Conflict.CONVERSATION_UNRESOLVED)
                                    continue
                                }
                            }
                        }
                        if (tId == -1L) continue
                        convoMap[backupId] = tId
                        backupConvoAddress[backupId] = address
                        restoredUnread[tId] = c.getInt(5)
                        if (isNew) {
                            createdConversations.add(tId)
                            if (blocked) restoredBlocks.add(address to blockedAt)
                        } else {
                            // A matched thread keeps its live values, but a
                            // field the live row lacks is filled from the backup
                            // instead of silently discarding it.
                            val prov = providerThreadFor(extras.providerThreadId, tId)
                            target.execSQL(
                                """UPDATE conversations SET
                                   draft=CASE WHEN draft='' THEN ? ELSE draft END,
                                   draft_date=CASE WHEN draft='' THEN ? ELSE draft_date END,
                                   group_title=CASE WHEN (group_title='' OR (group_title_custom=0 AND ?=1)) THEN ? ELSE group_title END,
                                   group_title_custom=CASE WHEN group_title_custom=0 THEN ? ELSE group_title_custom END,
                                   group_avatar=CASE WHEN group_avatar='' THEN ? ELSE group_avatar END,
                                   category=CASE WHEN category='' THEN ? ELSE category END,
                                   provider_thread_id=CASE WHEN provider_thread_id=0 THEN ? ELSE provider_thread_id END,
                                   blocked=CASE WHEN blocked=0 THEN ? ELSE blocked END,
                                   blocked_at=CASE WHEN blocked_at=0 THEN ? ELSE blocked_at END
                                   WHERE id=?""",
                                arrayOf<Any?>(
                                    c.getString(9), c.getLong(10),
                                    extras.groupTitleCustom, extras.groupTitle,
                                    extras.groupTitleCustom, mappedAvatar, extras.category,
                                    prov, if (blocked) 1 else 0, if (blocked) blockedAt else 0L, tId
                                )
                            )
                            if (blocked) restoredBlocks.add(address to blockedAt)
                        }
                    }
                }

                // Group memberships and participant rows. Older backups predate
                // conversation_recipients, so the primary address is used then.
                for ((backupId, tId) in convoMap) {
                    val people = backupRecipients[backupId].orEmpty()
                        .ifEmpty { listOfNotNull(backupConvoAddress[backupId]) }
                    for (person in people) {
                        target.execSQL(
                            "INSERT OR IGNORE INTO conversation_recipients(conversation_id, address) VALUES(?,?)",
                            arrayOf<Any?>(tId, person)
                        )
                        upsertParticipant(target, person)
                    }
                }

                val backupColumns = mutableSetOf<String>()
                backup.rawQuery("PRAGMA table_info(messages)", null).use { columns ->
                    while (columns.moveToNext()) backupColumns.add(columns.getString(1))
                }
                val messageQuery = LegacyBackupSchema.messagesMergeQuery(backupColumns)
                backup.rawQuery(messageQuery, null).use { m ->
                    while (m.moveToNext()) {
                        val oldMessageId = m.getLong(LegacyBackupSchema.MERGE_ID)
                        val tId = convoMap[m.getLong(LegacyBackupSchema.MERGE_CONVERSATION_ID)] ?: run {
                            conflicts.count(Conflict.CONVERSATION_UNRESOLVED)
                            continue
                        }
                        val body = m.getString(LegacyBackupSchema.MERGE_BODY)
                        val ts = m.getLong(LegacyBackupSchema.MERGE_TIMESTAMP)
                        val isMe = m.getInt(LegacyBackupSchema.MERGE_IS_ME)
                        val status = m.getString(LegacyBackupSchema.MERGE_STATUS)
                        val mediaType = m.getString(LegacyBackupSchema.MERGE_MEDIA_TYPE) ?: "text"
                        val rawMedia = m.getString(LegacyBackupSchema.MERGE_MEDIA_URI) ?: ""
                        val mediaUri = prepared?.mediaUris?.get(rawMedia) ?: rawMedia
                        val reactions = m.getString(LegacyBackupSchema.MERGE_REACTIONS) ?: ""
                        val transport = m.getString(LegacyBackupSchema.MERGE_TRANSPORT) ?: "sms"
                        // Compare both the original reference and the restored
                        // copy: an existing live message still points at the old
                        // URI while a row restored earlier points at the restored
                        // one, and a merge re-import must not duplicate either.
                        val dup = target.rawQuery(
                            """SELECT 1 FROM messages WHERE conversation_id=? AND timestamp=?
                               AND is_me=? AND body=? AND transport=? AND media_type=?
                               AND (media_uri=? OR media_uri=?) LIMIT 1""",
                            arrayOf(tId.toString(), ts.toString(), isMe.toString(), body, transport,
                                mediaType, mediaUri, rawMedia)
                        ).use { q -> q.moveToFirst() }
                        if (dup) {
                            conflicts.count(Conflict.ALREADY_PRESENT)
                            continue
                        }
                        // A provider id only means something on the device that
                        // issued it. Carrying it from a backup made on another
                        // phone leaves rows whose ids match nothing here, and the
                        // next reconcile then deletes the import as though the
                        // messages had been removed. Kept only when this device's
                        // provider really has the row.
                        val carried = m.getLong(LegacyBackupSchema.MERGE_SYS_ID)
                        val sysId = if (carried in liveProviderIds) carried else 0L
                        if (sysId > 0) {
                            val dupSys = target.rawQuery(
                                "SELECT 1 FROM messages WHERE transport=? AND sys_id=? AND (media_uri=? OR media_uri=?)",
                                arrayOf(transport, sysId.toString(), mediaUri, rawMedia)
                            ).use { q -> q.moveToFirst() }
                            if (dupSys) {
                                conflicts.count(Conflict.PROVIDER_ID_TAKEN)
                                continue
                            }
                        }
                        val insertId = target.insert(
                            "messages", null,
                            ContentValues().apply {
                                put("conversation_id", tId)
                                put("body", body)
                                put("timestamp", ts)
                                put("is_me", isMe)
                                put("status", status)
                                put("media_type", mediaType)
                                put("media_uri", mediaUri)
                                put("reactions", reactions)
                                put("sys_id", sysId)
                                put("transport", transport)
                                put("delivered_at", m.getLong(LegacyBackupSchema.MERGE_DELIVERED_AT))
                                put("locked", m.getInt(LegacyBackupSchema.MERGE_LOCKED))
                                put("sub_id", m.getInt(LegacyBackupSchema.MERGE_SUB_ID))
                                // Restored history is visible (matching the file-swap path).
                                put("deleted_at", 0)
                                put("blocked_reason", m.getString(LegacyBackupSchema.MERGE_BLOCKED_REASON) ?: "")
                                put("starred", m.getInt(LegacyBackupSchema.MERGE_STARRED))
                                put("address", m.getString(LegacyBackupSchema.MERGE_ADDRESS) ?: "")
                            }
                        )
                        if (insertId <= 0) {
                            // A refused insert (constraint, disk) is a lost message
                            // and used to look exactly like a successful merge.
                            conflicts.count(Conflict.RECORD_UNREADABLE)
                            if (insertId <= 0) continue
                        }
                        messageMap[oldMessageId] = insertId
                        if (sysId > 0) {
                            target.execSQL(
                                """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                   VALUES(?,?,?)""",
                                arrayOf<Any?>(insertId, transport, sysId)
                            )
                        }
                        added++
                        onProgress(added)
                        if (isMe == 0) {
                            inboundAdded[tId] = (inboundAdded[tId] ?: 0) + 1
                        }
                        val snippet = when (mediaType) {
                            "text" -> body
                            "image" -> "Photo"
                            "video" -> "Video"
                            "audio" -> "Voice message"
                            else -> "Attachment"
                        }
                        val cur = newest[tId]
                        if (cur == null || ts > cur.first) newest[tId] = Triple(ts, snippet, isMe)
                    }
                }

                for ((tId, n) in newest) {
                    target.execSQL(
                        "UPDATE conversations SET snippet=?,timestamp=?,last_is_me=? WHERE id=? AND timestamp<?",
                        arrayOf<Any?>(n.second, n.first, n.third, tId, n.first)
                    )
                }

                for ((tId, incoming) in inboundAdded) {
                    val extra = RestoreUnread.toAdd(
                        conversationCreated = tId in createdConversations,
                        backupUnread = restoredUnread[tId] ?: 0,
                        incomingAdded = incoming
                    )
                    if (extra <= 0) continue
                    target.execSQL(
                        "UPDATE conversations SET unread_count=unread_count+? WHERE id=?",
                        arrayOf<Any?>(extra, tId)
                    )
                }

                if (backupHasTable(backup, "message_provider_ids")) {
                    backup.rawQuery(
                        "SELECT message_id, transport, sys_id FROM message_provider_ids", null
                    ).use { p ->
                        while (p.moveToNext()) {
                            val newMessageId = messageMap[p.getLong(0)] ?: continue
                            val transport = p.getString(1) ?: continue
                            val sysId = p.getLong(2)
                            if (sysId <= 0L || sysId !in liveProviderIds) continue
                            target.execSQL(
                                """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                   VALUES(?,?,?)""",
                                arrayOf<Any?>(newMessageId, transport, sysId)
                            )
                        }
                    }
                }

                if (backupHasTable(backup, "blocked_numbers")) {
                    backup.rawQuery("SELECT number,timestamp FROM blocked_numbers", null).use { c ->
                        while (c.moveToNext()) {
                            target.execSQL(
                                "INSERT OR IGNORE INTO blocked_numbers(number,timestamp) VALUES(?,?)",
                                arrayOf(c.getString(0), c.getLong(1))
                            )
                        }
                    }
                }
                for ((address, at) in restoredBlocks) {
                    target.execSQL(
                        "INSERT OR IGNORE INTO blocked_numbers(number,timestamp) VALUES(?,?)",
                        arrayOf<Any>(address, at)
                    )
                }

                if (backupHasTable(backup, "scheduled_messages")) {
                    backup.rawQuery(
                        "SELECT address,body,timestamp,conversation_id,sub_id FROM scheduled_messages",
                        null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val address = c.getString(0) ?: continue
                            val body = c.getString(1) ?: continue
                            val timestamp = c.getLong(2)
                            val mappedConv = convoMap[c.getLong(3)] ?: 0L
                            val subId = c.getInt(4)
                            val already = target.rawQuery(
                                """SELECT 1 FROM scheduled_messages
                                   WHERE address=? AND body=? AND timestamp=? AND sub_id=? LIMIT 1""",
                                arrayOf(address, body, timestamp.toString(), subId.toString())
                            ).use { it.moveToFirst() }
                            if (already) continue
                            target.insert(
                                "scheduled_messages", null,
                                ContentValues().apply {
                                    put("address", address)
                                    put("body", body)
                                    put("timestamp", timestamp)
                                    put("conversation_id", mappedConv)
                                    put("sub_id", subId)
                                }
                            )
                        }
                    }
                }

                if (backupHasTable(backup, "category_rules")) {
                    backup.rawQuery(
                        "SELECT kind,pattern,category FROM category_rules", null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val kind = c.getString(0) ?: continue
                            val pattern = c.getString(1) ?: continue
                            val category = c.getString(2) ?: continue
                            val already = target.rawQuery(
                                "SELECT 1 FROM category_rules WHERE kind=? AND pattern=? AND category=? LIMIT 1",
                                arrayOf(kind, pattern, category)
                            ).use { it.moveToFirst() }
                            if (already) continue
                            target.insert(
                                "category_rules", null,
                                ContentValues().apply {
                                    put("kind", kind)
                                    put("pattern", pattern)
                                    put("category", category)
                                }
                            )
                        }
                    }
                }

                // conversation_notifications arrived after v8, so a backup from an
                // older build simply does not have the table. Per-conversation
                // notification settings are then left at their default, which is
                // what a fresh conversation gets anyway.
                if (backupHasTable(backup, "conversation_notifications")) {
                    // A per-conversation sound only exists from schema v29; an
                    // older backup has the table without the column, so the
                    // select has to adapt rather than assume it.
                    val hasSound = backupHasColumn(backup, "conversation_notifications", "sound")
                    val columns = if (hasSound) "conversation_id,notifications_enabled,sound"
                    else "conversation_id,notifications_enabled"
                    backup.rawQuery(
                        "SELECT $columns FROM conversation_notifications", null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val tId = convoMap[c.getLong(0)] ?: continue
                            if (hasSound) {
                                target.execSQL(
                                    "INSERT OR IGNORE INTO conversation_notifications(conversation_id,notifications_enabled,sound) VALUES(?,?,?)",
                                    arrayOf<Any?>(tId, c.getInt(1), c.getString(2) ?: "")
                                )
                            } else {
                                target.execSQL(
                                    "INSERT OR IGNORE INTO conversation_notifications(conversation_id,notifications_enabled) VALUES(?,?)",
                                    arrayOf<Any?>(tId, c.getInt(1))
                                )
                            }
                        }
                    }
                } else {
                    Log.i(TAG_IMPORT, "backup predates conversation_notifications; using defaults")
                }

                target.setTransactionSuccessful()
            } finally {
                target.endTransaction()
            }
        }
        // Blocked numbers can arrive from the backup; a cached "not blocked"
        // would let the next message from one of them through.
        blockedCache.clear()
        return MergeReport(added, conflicts)
    }

    /** What a merge wrote and what it had to leave alone. */
    data class MergeReport(val added: Int, val conflicts: Map<String, Int> = emptyMap())

    /** True when the incoming backup has the named table; older ones do not. */
    private fun backupHasTable(backup: SQLiteDatabase, name: String): Boolean =
        runCatching {
            backup.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(name)
            ).use { it.moveToFirst() }
        }.getOrDefault(false)

    /** True when the incoming backup's table has the named column. */
    private fun backupHasColumn(backup: SQLiteDatabase, table: String, column: String): Boolean =
        runCatching {
            backup.rawQuery("PRAGMA table_info($table)", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == column) return@runCatching true
                }
                false
            }
        }.getOrDefault(false)

    private fun isValidSqliteFile(file: File): Boolean {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(16)
                raf.readFully(header)
                String(header).startsWith("SQLite format 3")
            }
        } catch (_: Exception) {
            false
        }
    }

    /** A valid header is not enough: SQLite must be able to read the pages. */
    private fun isHealthySqliteFile(file: File): Boolean = runCatching {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("PRAGMA quick_check", null).use { c ->
                c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)
            }
        }
    }.getOrDefault(false)

    /**
     * The newest voice note this account sent or received, for Diagnostics.
     *
     * A script cannot see inside a recorded file from a UI dump, so the report
     * names the note's size instead. That is the one fact that says a real
     * recording went through the recorder and the send path.
     */
    suspend fun latestVoiceNote(): Message? {
        val id = runOnIoAsync {
            db.readableDatabase.rawQuery(
                "SELECT id FROM messages WHERE media_type='audio' AND deleted_at=0" +
                    " ORDER BY timestamp DESC, id DESC LIMIT 1",
                null
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }
        return if (id <= 0) null else messageByIdSuspend(id)
    }

    /**
     * Imported MMS rows: how many there are, how many provider messages they
     * came from with two or more rows, and the largest number of rows one
     * provider message produced.
     *
     * A multi-picture MMS is one provider row and several message rows, so
     * "one picture showed" can be read straight off these three numbers (#398).
     */
    suspend fun mmsPartStats(): Triple<Int, Int, Int> = runOnIoAsync {
        val database = db.readableDatabase
        fun one(sql: String): Int = database.rawQuery(sql, null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        val rows = one("SELECT COUNT(*) FROM messages WHERE transport='mms' AND deleted_at=0")
        val multi = one(
            "SELECT COUNT(*) FROM (SELECT sys_id FROM messages WHERE transport='mms'" +
                " AND deleted_at=0 GROUP BY sys_id HAVING COUNT(*)>1)"
        )
        val max = one(
            "SELECT COALESCE(MAX(c),0) FROM (SELECT COUNT(*) c FROM messages" +
                " WHERE transport='mms' AND deleted_at=0 GROUP BY sys_id)"
        )
        Triple(rows, multi, max)
    }

    suspend fun messageByIdSuspend(messageId: Long): Message? = runOnIoAsync {
        var found: Message? = null
        db.readableDatabase.rawQuery(
            """SELECT conversation_id,body,timestamp,is_me,status,media_type,media_uri,reactions,sys_id
               FROM messages WHERE id=?""",
            arrayOf(messageId.toString())
        ).use { c ->
            if (c.moveToFirst()) found = Message(
                id = messageId,
                conversationId = c.getLong(0),
                body = c.getString(1),
                timestamp = c.getLong(2),
                isMe = c.getInt(3) == 1,
                status = c.getString(4),
                mediaType = c.getString(5),
                mediaUri = c.getString(6),
                reactions = parseReactions(c.getString(7)),
                sysId = c.getLong(8)
            )
        }
        found
    }

    /**
     * The rows that make up one provider MMS, in the order they were stored.
     *
     * A multi-picture message is several rows sharing a `sys_id`; forwarding or
     * retrying it means acting on all of them, not on whichever one was tapped
     * (#364).
     */
    suspend fun messagesBySysId(sysId: Long): List<Message> = runOnIoAsync {
        if (sysId <= 0) return@runOnIoAsync emptyList()
        val rows = mutableListOf<Message>()
        db.readableDatabase.rawQuery(
            """SELECT id,conversation_id,body,timestamp,is_me,status,media_type,media_uri,reactions,sys_id
               FROM messages WHERE sys_id=? ORDER BY id ASC""",
            arrayOf(sysId.toString())
        ).use { c ->
            while (c.moveToNext()) rows.add(
                Message(
                    id = c.getLong(0),
                    conversationId = c.getLong(1),
                    body = c.getString(2),
                    timestamp = c.getLong(3),
                    isMe = c.getInt(4) == 1,
                    status = c.getString(5),
                    mediaType = c.getString(6),
                    mediaUri = c.getString(7),
                    reactions = parseReactions(c.getString(8)),
                    sysId = c.getLong(9)
                )
            )
        }
        rows
    }

    /**
     * Newest incoming message in [conversationId], used by the notification
     * Delete action (#285) to trash the message the notification is showing.
     */
    suspend fun latestReceivedMessageIdSuspend(conversationId: Long): Long? = runOnIoAsync {
        var found: Long? = null
        db.readableDatabase.rawQuery(
            "SELECT id FROM messages WHERE conversation_id=? AND deleted_at=0 AND is_me=0 " +
                "ORDER BY timestamp DESC, id DESC LIMIT 1",
            arrayOf(conversationId.toString())
        ).use { c -> if (c.moveToFirst()) found = c.getLong(0) }
        found
    }

    private val contactCache = ContactNameCache()

    private val contactRefreshRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val contactRefreshPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val photoPrefetchStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val photoRefreshLock = Any()
    private val pendingPhotoAddresses = LinkedHashSet<String>()
    private val knownPhotoAddresses = HashSet<String>()
    private var photoRefreshRunning = false

    @Volatile private var enterpriseDirectoryIds: List<Long>? = null

    fun contactNameFor(address: String): String? =
        contactCache.getOrResolve(address) { lookupContactName(it) }

    /** Drops every cached contact name, so the next read re-queries Contacts. */
    fun invalidateContactNames() {
        contactCache.invalidate()
        ContactLookup.invalidateIndex()
        ContactPhotoStore.invalidate(context)
        synchronized(photoRefreshLock) {
            knownPhotoAddresses.clear()
            pendingPhotoAddresses.clear()
        }
    }

    private fun lookupContactName(address: String): String? {
        if (address.isBlank()) return null
        queryPhoneLookup(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, address, null)
            ?.let { return it }
        // Region-agnostic fallback (#444): a contact stored as "+46701234567"
        // must be found for a conversation addressed as "0701234567" even when
        // the platform's phone_lookup cannot resolve the country code.
        ContactLookup.scanNameFor(context, address)?.let { return it }
        return enterpriseDirectories().firstNotNullOfOrNull { dir ->
            queryPhoneLookup(
                android.provider.ContactsContract.PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI,
                address, dir
            )
        }
    }

    /**
     * Enterprise directory ids worth asking, cached for the process: the list
     * changes only when a work profile appears, while asking per lookup put a
     * provider query on every cache miss (#640).
     */
    private fun enterpriseDirectories(): List<Long> {
        enterpriseDirectoryIds?.let { return it }
        val dirs = try {
            context.contentResolver.query(
                android.provider.ContactsContract.Directory.ENTERPRISE_CONTENT_URI,
                arrayOf(android.provider.ContactsContract.Directory._ID),
                null, null, null
            )?.use { c ->
                val ids = mutableListOf<Long>()
                while (c.moveToNext()) ids.add(c.getLong(0))
                ids
            } ?: emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        val filtered = dirs.filter { it != android.provider.ContactsContract.Directory.DEFAULT }
        enterpriseDirectoryIds = filtered
        return filtered
    }

    private fun queryPhoneLookup(base: android.net.Uri, address: String, directoryId: Long?): String? {
        return try {
            var uri = android.net.Uri.withAppendedPath(base, android.net.Uri.encode(address))
            if (directoryId != null) {
                uri = uri.buildUpon().appendQueryParameter("directory", directoryId.toString()).build()
            }
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME),
                null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fills the avatar store for the cached conversations during the launch
     * splash, before the first list frame. Runs once per process and only when
     * the address book is readable; a warm resume keeps the in-process store
     * and never re-queries Contacts.
     */
    fun prefetchContactPhotos() {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        if (!photoPrefetchStarted.compareAndSet(false, true)) return
        val addresses = cachedAddresses()
        if (addresses.isEmpty()) return
        Log.d("ContactPhotos", "prefetch=${addresses.size}")
        refreshContactPhotos(addresses)
    }

    private fun cachedAddresses(): List<String> =
        cachedConversations().flatMap { listOf(it.address) + it.members }

    /**
     * Fills the avatar store for [addresses] from the contact index in one pass.
     * The list screen calls this when its rows change, so no avatar in the list
     * has to run its own Contacts query while composing. It uses the same
     * resolver as an avatar composed on its own ([ContactLookup.photoFor]), so
     * the batch cannot store "no photo" for a number that resolves elsewhere.
     *
     * Only addresses this process has not already queued are resolved, and
     * fresh store entries are not queried again: the cold-start prefetch has
     * already covered the list, and a resume from the background keeps it.
     */
    fun refreshContactPhotos(addresses: List<String>) {
        if (addresses.isEmpty()) return
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        synchronized(photoRefreshLock) {
            for (address in addresses) {
                if (address.isNotBlank() && knownPhotoAddresses.add(address)) {
                    pendingPhotoAddresses.add(address)
                }
            }
            if (pendingPhotoAddresses.isEmpty() || photoRefreshRunning) return
            photoRefreshRunning = true
        }
        Thread({ drainPhotoRefresh() }, "contact-photos").start()
    }

    private fun drainPhotoRefresh() {
        try {
            while (true) {
                val batch = synchronized(photoRefreshLock) {
                    if (pendingPhotoAddresses.isEmpty()) {
                        photoRefreshRunning = false
                        null
                    } else {
                        pendingPhotoAddresses.toList().also { pendingPhotoAddresses.clear() }
                    }
                } ?: break
                val missing = batch.filter { ContactPhotoStore.get(context, it) == null }
                if (missing.isEmpty()) continue
                val now = System.currentTimeMillis()
                val values = LinkedHashMap<String, String>()
                for (address in missing) {
                    val photo = ContactLookup.photoFor(context, address)
                    values[address] = ContactPhotoStore.encode(photo?.first, photo?.second, now)
                }
                if (values.isEmpty()) continue
                ContactPhotoStore.putAll(context, values)
                Log.d("ContactPhotos", "batch=${values.size}")
            }
        } catch (t: Throwable) {
            Log.w("ContactPhotos", "refresh failed: ${t.message}")
            synchronized(photoRefreshLock) { photoRefreshRunning = false }
        }
    }

    /** Re-resolves display names from ContactsContract for all conversations. */
    fun refreshContactNames() {
        // A photo changed while the app was closed raises no ContentObserver
        // event, so a resume re-resolves every URI. The old entries are kept
        // until the fresh batch lands: expiring them first made every avatar
        // fall back to its initial for as long as the batch took.
        if (!contactRefreshRunning.compareAndSet(false, true)) {
            // A batch is already resolving: queue one more pass so a rename
            // that landed mid-batch is not lost until the next resume.
            contactRefreshPending.set(true)
            return
        }
        Thread {
            try {
                val ids = mutableListOf<Long>()
                val addresses = mutableListOf<String>()
                db.readableDatabase.rawQuery(
                    "SELECT id,address FROM conversations", null
                ).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getLong(0))
                        addresses.add(c.getString(1))
                    }
                }
                // Resolve every contact (cached) up front, then issue a single
                // CASE-based UPDATE instead of N+1 SELECT/UPDATE round trips.
                val resolved = mutableListOf<String>()
                for (address in addresses) {
                    // A batch still querying while the app is cached is what
                    // the system kills for excessive binder traffic (#640);
                    // the next foreground resume re-runs it.
                    if (!com.anindra.messages.sms.ForegroundTracker.isAppInForeground) return@Thread
                    resolved += contactNameFor(address) ?: address
                }
                if (resolved.zip(addresses).all { (a, b) -> a == b }) {
                    // Names already match — skip the write entirely.
                    return@Thread
                }
                val cases = ids.zip(resolved)
                    .joinToString(" ") { (id, name) ->
                        "WHEN $id THEN ${android.database.DatabaseUtils.sqlEscapeString(name)}"
                    }
                val idsList = ids.joinToString(",")
                db.writableDatabase.execSQL(
                    "UPDATE conversations SET name = CASE id $cases END WHERE id IN ($idsList)"
                )
                notifyChanged()
            } catch (_: Exception) {
            } finally {
                contactRefreshRunning.set(false)
                if (contactRefreshPending.compareAndSet(true, false)) refreshContactNames()
            }
        }.start()
    }

    private val syncLock = Any()
    private val syncPending = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var syncRunning = false
    @Volatile private var databaseSwapInProgress = false

    /**
     * Stops a provider sync from starting and waits for any in-flight sync and
     * queued DB work before the live database file is replaced. Without this,
     * an open SQLite connection kept writing to the old WAL while the new file
     * was swapped in, and the next open reported corruption and wiped the DB.
     */
    private fun beginDatabaseSwap(): Boolean {
        synchronized(syncLock) { databaseSwapInProgress = true }
        val deadline = System.currentTimeMillis() + 60_000L
        while (syncRunning && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        if (syncRunning) {
            databaseSwapInProgress = false
            return false
        }
        return try {
            val syncBarrier = java.util.concurrent.CompletableFuture<Unit>()
            syncExecutor.execute { syncBarrier.complete(Unit) }
            syncBarrier.get(
                (deadline - System.currentTimeMillis()).coerceAtLeast(1_000L),
                java.util.concurrent.TimeUnit.MILLISECONDS
            )
            val dbBarrier = java.util.concurrent.CompletableFuture<Unit>()
            dbExecutor.execute { dbBarrier.complete(Unit) }
            dbBarrier.get(
                (deadline - System.currentTimeMillis()).coerceAtLeast(1_000L),
                java.util.concurrent.TimeUnit.MILLISECONDS
            )
            true
        } catch (e: Exception) {
            synchronized(syncLock) { databaseSwapInProgress = false }
            false
        }
    }

    private fun endDatabaseSwap() {
        synchronized(syncLock) { databaseSwapInProgress = false }
        if (syncPending.getAndSet(false)) syncFromSystem()
    }

    /** True until a sync that actually had SMS access completes. */
    val needsInitialImport: Boolean get() = !settings.firstImportDone

    /**
     * Records that [sysId] belongs to the row just inserted, which has no
     * handle until the insert's row id is read back.
     */
    private fun linkProviderId(db: Db, sysId: Long, transport: String) {
        db.readableDatabase.rawQuery(
            "SELECT id FROM messages WHERE transport=? AND sys_id=?",
            arrayOf(transport, sysId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                db.writableDatabase.execSQL(
                    """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                       VALUES(?,?,?)""",
                    arrayOf(c.getLong(0).toString(), transport, sysId.toString())
                )
            }
        }
    }

    /**
     * Records every provider row this app already stores in the linkage table.
     *
     * Received SMS, sent SMS and imported MMS used to write only
     * `messages.sys_id`, leaving `message_provider_ids` empty for them. The next
     * sync then saw their provider rows as never imported, so it tried to
     * re-insert them (the unique index rejected that) and asked
     * [getOrCreateConversationBlocking] for the address -- which un-trashed a
     * conversation the user had deleted, so deletions came back on restart
     * (#449). Older databases carry the same gap, hence the backfill.
     */
    private fun linkStoredProviderIds() {
        db.writableDatabase.execSQL(
            """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
               SELECT id, transport, sys_id FROM messages WHERE sys_id>0"""
        )
    }

    /** Imports system SMS into the local DB, grouped by address, deduped by sys_id. */
    /**
     * Deletes local message rows whose provider row no longer exists.
     *
     * The local database is the app's own store, not a view of the provider, so
     * a delete performed by another app -- SMS Import / Export's "Wipe messages"
     * being the one users hit -- left every message still on screen even though
     * the phone had none of them.
     *
     * Only rows that came *from* the provider are considered: `sys_id = 0` marks
     * a row that only ever existed locally (an import, or a message this app
     * wrote while not being the default handler), and those must survive a
     * provider that has never heard of them.
     *
     * Returns true when anything was removed.
     */
    fun pruneMessagesMissingFromProvider(): Boolean {
        val resolver = context.contentResolver
        val live = HashSet<Long>()
        for ((uri, idColumn, transport) in PROVIDER_MESSAGE_SOURCES) {
            runCatching {
                resolver.query(
                    uri, arrayOf(idColumn), null, null, null
                )?.use { c ->
                    val i = c.getColumnIndex(idColumn)
                    if (i >= 0) while (c.moveToNext()) live.add(
                        ProviderPresence.key(transport, c.getLong(i))
                    )
                }
            }.onFailure {
                // Without permission the provider cannot be read, so nothing can
                // be proven missing. Guessing here would delete real messages.
                Log.w("RepoSync", "provider read failed, not pruning: ${it.message}")
                return false
            }
        }

        val database = db.writableDatabase
        val doomed = ArrayList<Long>()
        database.rawQuery("SELECT id, transport, sys_id FROM messages WHERE sys_id>0", null)
            .use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val transport = c.getString(1) ?: "sms"
                    // SMS and MMS have independent id spaces, so a row only counts
                    // as present if its own transport's id is still there.
                    if (live.contains(ProviderPresence.key(transport, c.getLong(2)))) continue
                    doomed.add(id)
                }
            }
        if (doomed.isEmpty()) return false

        // This deletes user data on the strength of the provider's state, and
        // the local copy is the only one left if the provider was emptied by
        // something else. A copy is taken first so the decision is reversible.
        backUpBeforePrune(doomed.size)

        database.beginTransaction()
        try {
            doomed.forEach { database.delete("messages", "id=?", arrayOf(it.toString())) }
            removeEmptiedConversations()
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        NotificationHelper.pruneConversationChannels(context)
        Log.i("RepoSync", "pruned ${doomed.size} message(s) deleted outside the app")
        return true
    }

    /**
     * Snapshots the database before a prune removes anything.
     *
     * The prune decides to delete on the strength of what the system provider
     * currently holds, and the local rows are frequently the only surviving copy
     * -- that is exactly the case that made this necessary. If the reconcile is
     * ever wrong, the messages have to be recoverable, so the file is copied
     * aside first and the name says how many rows it was taken for.
     */
    private fun backUpBeforePrune(doomed: Int) {
        runCatching {
            val dbFile = context.getDatabasePath(DB_NAME)
            if (!dbFile.isFile) return
            // Fold the write-ahead log in first, or the copy is missing whatever
            // has not been checkpointed yet.
            runCatching { db.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).close() }
            val dir = File(context.filesDir, "prune-backups").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat(
                "yyyyMMdd-HHmmss", java.util.Locale.US
            ).format(java.util.Date())
            val target = File(dir, "before-prune-$stamp-$doomed.db")
            dbFile.copyTo(target, overwrite = true)
            // Keep the three most recent; each is a full copy of the history.
            dir.listFiles()
                ?.filter { it.name.startsWith("before-prune-") }
                ?.sortedByDescending { it.name }
                ?.drop(3)
                ?.forEach { runCatching { it.delete() } }
            Log.i("RepoSync", "database copied to ${target.name} before pruning $doomed row(s)")
        }.onFailure {
            // Not fatal: the prune is still correct. But say so, because this is
            // the difference between a reversible decision and an irreversible one.
            Log.w("RepoSync", "could not back up before prune: ${it.message}")
        }
    }

    private var providerObserver: android.database.ContentObserver? = null
    private var providerHandler: android.os.Handler? = null
    private val resyncRunnable = Runnable { syncFromSystem() }
    private val roleSyncHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * Called when this app regains the default SMS role. The other handler may
     * have written messages while it owned the provider, so sync right away
     * instead of waiting for the five-minute resume gate or the next provider
     * notification.
     */
    fun onDefaultSmsRoleGranted(attempt: Int = 0) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_SMS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            if (attempt < 5) {
                roleSyncHandler.postDelayed({ onDefaultSmsRoleGranted(attempt + 1) }, 200L)
            }
            return
        }
        observeProviderChanges()
        syncFromSystem()
    }

    private val PROVIDER_MESSAGE_SOURCES = listOf(
        Triple(
            android.provider.Telephony.Sms.CONTENT_URI,
            android.provider.Telephony.Sms._ID,
            MmsSupport.TRANSPORT_SMS
        ),
        Triple(
            android.provider.Telephony.Mms.CONTENT_URI,
            android.provider.Telephony.Mms._ID,
            MmsSupport.TRANSPORT_MMS
        )
    )

    /**
     * Drops conversations left with no messages, so the list has no empty rows.
     *
     * A group is exempt: it is created as a new, deliberately empty thread, so
     * this running right after one is made would erase it and leave the user on
     * the details page for a chat that no longer exists. Deleting everything in
     * a group trashes it like any other conversation, which is the explicit way
     * to get rid of one.
     */
    private fun removeEmptiedConversations() {
        val database = db.writableDatabase
        val emptied = ArrayList<Long>()
        val removedScheduled = ArrayList<Long>()
        database.rawQuery(
            "SELECT id FROM conversations WHERE deleted_at=0 AND id NOT IN " +
                "(SELECT DISTINCT conversation_id FROM messages) AND id NOT IN " +
                "(SELECT conversation_id FROM conversation_recipients " +
                " GROUP BY conversation_id HAVING count(*)>1)",
            null
        ).use { c -> while (c.moveToNext()) emptied.add(c.getLong(0)) }
        for (id in emptied) {
            val arg = arrayOf(id.toString())
            // scheduled_messages has no foreign key, so it must be deleted
            // explicitly or a removed chat leaves a queued send behind (#729).
            // conversation_notifications is listed too so the cleanup does not
            // depend on foreign-key enforcement.
            database.rawQuery(
                "SELECT id FROM scheduled_messages WHERE conversation_id=?", arg
            ).use { c -> while (c.moveToNext()) removedScheduled.add(c.getLong(0)) }
            database.execSQL("DELETE FROM scheduled_messages WHERE conversation_id=?", arg)
            database.execSQL("DELETE FROM conversation_notifications WHERE conversation_id=?", arg)
            database.execSQL("DELETE FROM conversations WHERE id=?", arg)
        }
        cancelScheduledMessages(removedScheduled)
    }

    /**
     * Watches the system SMS/MMS provider and re-syncs when another app changes it.
     *
     * Without this, a delete performed elsewhere -- SMS Import / Export's "Wipe
     * messages" is the one users hit -- was invisible until the app was
     * restarted, because the local database is a store of its own rather than a
     * view of the provider.
     *
     * Notifications are coalesced with a short debounce, because wiping a phone
     * produces one notification per deleted row and re-syncing on each of those
     * would be a great deal of work for the same end state.
     */
    fun observeProviderChanges() {
        if (providerObserver != null) return
        if (providerHandler == null) {
            providerHandler = android.os.Handler(android.os.Looper.getMainLooper())
        }
        val resolver = context.contentResolver
        val observer = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                scheduleProviderResync()
            }
        }
        runCatching {
            for ((uri, _, _) in PROVIDER_MESSAGE_SOURCES) {
                resolver.registerContentObserver(uri, true, observer)
            }
        }.onFailure {
            Log.w("RepoSync", "could not observe provider: ${it.message}")
            return
        }
        providerObserver = observer
    }

    private fun scheduleProviderResync() {
        val handler = providerHandler ?: return
        handler.removeCallbacks(resyncRunnable)
        handler.postDelayed(resyncRunnable, PROVIDER_RESYNC_DEBOUNCE_MS)
    }

    private fun releaseProviderObserver() {
        providerObserver?.let {
            runCatching { context.contentResolver.unregisterContentObserver(it) }
        }
        providerObserver = null
    }

    private var contactsObserver: android.database.ContentObserver? = null
    private val contactRefreshRunnable = Runnable {
        // The stored name is only rewritten from a fresh lookup, so the cache
        // has to be dropped first or an edit within the TTL is invisible.
        invalidateContactNames()
        refreshContactNames()
        // The pictures the app published outside itself cache too, and #441 is
        // the bubble that kept the contact's previous photo.
        NotificationHelper.refreshContactAvatars(context)
    }

    /**
     * Watches Contacts so a rename, addition or deletion shows in the list right
     * away instead of waiting for a resume that clears the 5-minute refresh gate.
     *
     * Without this the app only re-resolved names on a resume more than five
     * minutes after the previous one, so a contact edited while the app was in
     * front (and the SMS provider untouched) kept its old name -- the reporter's
     * "20 minutes to 2 hours" in #317.
     */
    fun observeContactChanges() {
        if (contactsObserver != null) return
        if (providerHandler == null) {
            providerHandler = android.os.Handler(android.os.Looper.getMainLooper())
        }
        val resolver = context.contentResolver
        val observer = object : android.database.ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                scheduleContactRefresh()
            }
        }
        runCatching {
            resolver.registerContentObserver(
                android.provider.ContactsContract.Contacts.CONTENT_URI, true, observer
            )
            resolver.registerContentObserver(
                android.provider.ContactsContract.Data.CONTENT_URI, true, observer
            )
        }.onFailure {
            Log.w("RepoSync", "could not observe contacts: ${it.message}")
            return
        }
        contactsObserver = observer
    }

    private fun scheduleContactRefresh() {
        val handler = providerHandler ?: return
        handler.removeCallbacks(contactRefreshRunnable)
        handler.postDelayed(contactRefreshRunnable, CONTACT_REFRESH_DEBOUNCE_MS)
    }

    fun syncFromSystem() {
        synchronized(syncLock) {
            if (databaseSwapInProgress || syncRunning) {
                // A provider restore or broadcast can land while a long pass is
                // reading; remember it so the rows written after the read are
                // picked up by another pass instead of waiting for a relaunch.
                syncPending.set(true)
                return
            }
            syncRunning = true
        }
        syncExecutor.execute {
            try {
                val resolver = context.contentResolver
                val initial = needsInitialImport
                // Heal pre-fix alphanumeric sender rows before importing, so a
                // pending message from the same sender reuses the repaired thread
                // instead of creating a second one.
                var changed = repairAlphanumericSenders()
                changed = changed || repairFabricatedAddresses()
                android.util.Log.d("RepoSync", "Starting syncFromSystem")
                linkStoredProviderIds()
                if (!initial) {
                    // A role change or resume after another SMS app held the
                    // provider must surface what it wrote before the full
                    // provider walk below finishes. Notifying here is the
                    // difference between the new messages landing in ~1 s and
                    // waiting for the whole reconciliation pass.
                    try {
                        val smsChanged = catchUpRecentProviderSms()
                        val mmsChanged = catchUpRecentProviderMms()
                        if (smsChanged || mmsChanged) {
                            refreshConversationSnippets()
                            notifyChanged()
                            android.util.Log.d("RepoSync", "quick catch-up notified")
                        }
                    } catch (e: SecurityException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("RepoSync", "quick catch-up failed: ${e.message}", e)
                    }
                }
                // Count first so the read phase (which can take a while on a phone
                // with a large provider) shows a moving bar instead of an apparently
                // frozen loading screen; the count is cheap and indexed.
                val total = try {
                    resolver.query(
                        android.provider.Telephony.Sms.CONTENT_URI,
                        arrayOf("COUNT(*)"), null, null, null
                    )?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
                } catch (_: Exception) { 0 }
                if (initial && total > 0) _initialSyncProgress.value = 0f

                val cursor = resolver.query(
                    android.provider.Telephony.Sms.CONTENT_URI,
                    arrayOf(
                        android.provider.Telephony.Sms._ID,
                        android.provider.Telephony.Sms.ADDRESS,
                        android.provider.Telephony.Sms.BODY,
                        android.provider.Telephony.Sms.DATE,
                        android.provider.Telephony.Sms.TYPE,
                        android.provider.Telephony.Sms.SUBSCRIPTION_ID
                    ),
                    null, null,
                    android.provider.Telephony.Sms.DATE + " ASC"
                ) ?: run { android.util.Log.e("RepoSync", "Cursor is null — READ_SMS not granted?"); return@execute }

                val byAddress = LinkedHashMap<String, MutableList<ProviderSms>>()
                val providerSmsRepairs = mutableListOf<Pair<Long, String>>()
                var read = 0
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val addr = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                        // QUIK's restore can leave MMS entries as blank SMS rows
                        // in the provider; importing them showed empty bubbles (#780).
                        val body = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                        val sysId = c.getLong(0)
                        val repaired = Mojibake.repair(body)
                        if (repaired != body) providerSmsRepairs += sysId to repaired
                        val date = c.getLong(3)
                        val type = c.getInt(4)
                        val subId = c.getInt(5)
                        if (type == android.provider.Telephony.Sms.MESSAGE_TYPE_DRAFT ||
                            type == android.provider.Telephony.Sms.MESSAGE_TYPE_OUTBOX
                        ) continue
                        byAddress.getOrPut(addr) { mutableListOf() }.add(
                            ProviderSms(sysId, body, date, type, subId)
                        )
                        read++
                        if (initial && total > 0) {
                            _initialSyncProgress.value = SyncProgress.read(read, total)
                        }
                    }
                }
                // The repair used to stop at this app's database, leaving the
                // provider broken for other apps and backups (#696). Write the
                // readable text back so every reader sees the same body.
                if (repairProviderSmsBodies(providerSmsRepairs)) changed = true

                if (importProviderSmsBlocking(byAddress, initial)) changed = true

                if (importProviderMmsRange(0L).changed) changed = true
                // The provider still holds the broken caption this app only
                // repaired locally; rewrite it once so other apps and backups
                // read clean text too (#696).
                if (repairProviderMmsMojibakeBlocking()) changed = true
                // MMS imported before #448 were filed by sender; re-file a
                // group's messages into the group once, on the first sync after
                // the upgrade.
                if (repairGroupThreadsBlocking()) changed = true
                // A body that arrived read through the wrong table (#652, #666)
                // is stored as it arrived; read those rows again once.
                if (repairInboundMojibakeBlocking()) changed = true
                // Provider-imported Google/iOS reaction notices used to be
                // stored as bubbles before #711 handled the provider path.
                if (repairReactionNoticesBlocking()) changed = true

                val stale = db.readableDatabase.rawQuery(
                    """SELECT COUNT(*) FROM conversations
                       WHERE timestamp=0 AND id IN (SELECT DISTINCT conversation_id FROM messages)""",
                    null
                ).use { c -> c.moveToFirst() && c.getLong(0) > 0 }

                // Messages deleted in the system provider by another app -- most
                // often SMS Import / Export's "Wipe messages" -- have to come out
                // of the local database too. The sync only ever added rows, so
                // without this the app keeps showing messages that no longer
                // exist anywhere on the phone.
                if (pruneMessagesMissingFromProvider()) changed = true

                if (changed || stale) {
                    refreshConversationSnippets()
                    notifyChanged()
                }
                // Fold split threads off the sync thread: runOnIo would block the
                // single sync executor (future.get()) until the O(C²) heal finishes,
                // which on a phone with hundreds of threads delays the "Loading" UI.
                // Queued on the same executor so it stays serialized with imports.
                syncExecutor.execute { mergeSplitConversations() }
                settings.firstImportDone = true
            } catch (e: SecurityException) {
                // no SMS access yet — keep firstImportDone=false so grant re-imports
                android.util.Log.e("RepoSync", "syncFromSystem skipped: ${e.message}", e)
            } catch (e: Exception) {
                android.util.Log.e("RepoSync", "syncFromSystem failed: ${e.message}", e)
                settings.firstImportDone = true
            } finally {
                _initialSyncProgress.value = null
                _initialSyncDone.value = true
                synchronized(syncLock) { syncRunning = false }
                if (syncPending.getAndSet(false)) syncFromSystem()
            }
        }
    }

    private data class ProviderSms(
        val sysId: Long,
        val body: String,
        val date: Long,
        val type: Int,
        val subId: Int
    )

    /**
     * Imports only what another default SMS app wrote since this app last
     * synced: provider rows above the highest stored provider id, or the newest
     * page when there is no high-water mark yet. Runs before the full
     * reconciliation so a role switch surfaces new messages immediately.
     */
    private fun catchUpRecentProviderSms(): Boolean {
        val resolver = context.contentResolver
        val maxKnown = db.readableDatabase.rawQuery(
            "SELECT COALESCE(MAX(sys_id),0) FROM message_provider_ids WHERE transport=?",
            arrayOf(MmsSupport.TRANSPORT_SMS)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        val columns = arrayOf(
            android.provider.Telephony.Sms._ID,
            android.provider.Telephony.Sms.ADDRESS,
            android.provider.Telephony.Sms.BODY,
            android.provider.Telephony.Sms.DATE,
            android.provider.Telephony.Sms.TYPE,
            android.provider.Telephony.Sms.SUBSCRIPTION_ID
        )
        val cursor = if (maxKnown > 0) {
            resolver.query(
                android.provider.Telephony.Sms.CONTENT_URI, columns,
                "${android.provider.Telephony.Sms._ID}>?",
                arrayOf(maxKnown.toString()),
                android.provider.Telephony.Sms._ID + " ASC"
            )
        } else {
            resolver.query(
                android.provider.Telephony.Sms.CONTENT_URI, columns,
                null, null,
                android.provider.Telephony.Sms._ID + " DESC LIMIT 500"
            )
        } ?: return false
        val byAddress = LinkedHashMap<String, MutableList<ProviderSms>>()
        val repairs = mutableListOf<Pair<Long, String>>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val addr = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                val body = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                val sysId = c.getLong(0)
                val repaired = Mojibake.repair(body)
                if (repaired != body) repairs += sysId to repaired
                val type = c.getInt(4)
                if (type == android.provider.Telephony.Sms.MESSAGE_TYPE_DRAFT ||
                    type == android.provider.Telephony.Sms.MESSAGE_TYPE_OUTBOX
                ) continue
                byAddress.getOrPut(addr) { mutableListOf() }.add(
                    ProviderSms(sysId, body, c.getLong(3), type, c.getInt(5))
                )
            }
        }
        if (byAddress.isEmpty()) return false
        val repaired = repairProviderSmsBodies(repairs)
        val imported = importProviderSmsBlocking(byAddress, initial = false, reportProgress = false)
        return repaired || imported
    }

    private fun catchUpRecentProviderMms(): Boolean {
        val maxKnown = db.readableDatabase.rawQuery(
            "SELECT COALESCE(MAX(sys_id),0) FROM message_provider_ids WHERE transport=?",
            arrayOf(MmsSupport.TRANSPORT_MMS)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        if (maxKnown <= 0L) return false
        return importProviderMmsRange(maxKnown).changed
    }

    private fun importProviderSmsBlocking(
        byAddress: Map<String, List<ProviderSms>>,
        initial: Boolean,
        reportProgress: Boolean = true
    ): Boolean {
        val incomingSysIds = byAddress.values.flatMapTo(mutableSetOf()) { list -> list.map { it.sysId } }
        // From the mapping table, not messages.sys_id: a group message owns
        // several provider rows and only one of them is recorded in that
        // column. Read the mapped row too: a restore by another app can reuse
        // a provider id for a different message, and skipping on the bare id
        // would hide that message forever (#780).
        val linked = HashMap<Long, ProviderLinkage.Stored>()
        incomingSysIds.chunked(500).forEach { chunk ->
            val ph = chunk.joinToString(",") { "?" }
            db.readableDatabase.rawQuery(
                """SELECT p.sys_id, m.body, m.timestamp, m.is_me
                   FROM message_provider_ids p JOIN messages m ON m.id=p.message_id
                   WHERE p.transport=? AND p.sys_id IN ($ph)""",
                arrayOf(MmsSupport.TRANSPORT_SMS) + chunk.map { it.toString() }
            ).use { c ->
                while (c.moveToNext()) linked[c.getLong(0)] = ProviderLinkage.Stored(
                    body = c.getString(1).orEmpty(),
                    timestamp = c.getLong(2),
                    isMe = c.getInt(3) == 1
                )
            }
        }
        val existing = linked.keys.toMutableSet()
        val stale = HashSet<Long>()
        byAddress.values.forEach { list ->
            for (m in list) {
                val stored = linked[m.sysId] ?: continue
                val body = MessageBody.inbound(m.body)
                val timestamp = MmsSupport.milliseconds(m.date) ?: m.date * 1000
                val isMe = m.type != android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX
                // A consumed reaction row maps to the message it reacted to,
                // so its body intentionally differs from the mapped row (#711).
                val reaction = if (!isMe) ReactionFallback.parse(body) else null
                if (reaction != null && ReactionFallback.matchesBody(stored.body, reaction.snippet)) {
                    continue
                }
                if (ProviderLinkage.isStale(stored, body, timestamp, isMe)) {
                    existing.remove(m.sysId)
                    stale.add(m.sysId)
                }
            }
        }
        if (stale.isNotEmpty()) {
            val database = db.writableDatabase
            database.beginTransaction()
            try {
                for (sysId in stale) {
                    database.execSQL(
                        "DELETE FROM message_provider_ids WHERE transport=? AND sys_id=?",
                        arrayOf(MmsSupport.TRANSPORT_SMS, sysId.toString())
                    )
                    // Keep the old local row as a local-only message, but free
                    // the provider id so the real row can be imported with it.
                    database.execSQL(
                        "UPDATE messages SET sys_id=0 WHERE transport=? AND sys_id=?",
                        arrayOf(MmsSupport.TRANSPORT_SMS, sysId.toString())
                    )
                }
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }

        val pending = byAddress.values.sumOf { list -> list.count { it.sysId !in existing } }
        if (reportProgress) {
            android.util.Log.d("RepoSync", "Loaded ${byAddress.size} addresses, $pending pending messages")
            if (pending > 0) _initialSyncProgress.value = if (initial) SyncProgress.READ_END else 0f
        }
        if (pending == 0) return false

        var done = 0
        var changed = false
        val batchSize = 50
        val pendingMessages = mutableListOf<Triple<String, Long, ProviderSms>>()
        val addrsWithPending = byAddress.entries.filter { (_, msgs) ->
            msgs.any { it.sysId !in existing }
        }
        var resolved = 0
        addrsWithPending.forEach { (addr, msgs) ->
            val cid = getOrCreateConversationBlocking(addr)
            msgs.filter { it.sysId !in existing }.forEach { m ->
                pendingMessages.add(Triple(addr, cid, m))
            }
            resolved++
            if (initial && reportProgress) {
                _initialSyncProgress.value = SyncProgress.resolve(resolved, addrsWithPending.size)
            }
        }
        pendingMessages.chunked(batchSize).forEach { batch ->
            db.writableDatabase.beginTransaction()
            try {
                for ((_, cid, m) in batch) {
                    val isMe = m.type != android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX
                    // Repaired before it is compared as well as before it is
                    // stored: a row filed from a broken body has to match the
                    // same body read again next sync.
                    val body = MessageBody.inbound(m.body)
                    // Google Messages is often the default SMS app and writes
                    // reactions to the provider instead of broadcasting them to
                    // us (#711). Apply them to the quoted message here too.
                    if (!isMe && m.type == android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX) {
                        val reaction = ReactionFallback.parse(body)
                        if (reaction != null) {
                            val targetId = applyReactionToConversationBlocking(
                                cid, reaction.emoji, reaction.snippet, reaction.added
                            )
                            if (targetId >= 0L) {
                                try {
                                    db.writableDatabase.execSQL(
                                        """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                           VALUES(?,?,?)""",
                                        arrayOf(targetId.toString(), MmsSupport.TRANSPORT_SMS, m.sysId.toString())
                                    )
                                } catch (e: android.database.sqlite.SQLiteException) {
                                    android.util.Log.e("RepoSync", "reaction link failed: ${e.message}", e)
                                }
                                existing.add(m.sysId)
                                done++
                                if (reportProgress) _initialSyncProgress.value = SyncProgress.import(done, pending)
                                changed = true
                                continue
                            }
                        }
                    }
                    var localId = -1L
                    db.readableDatabase.rawQuery(
                        """SELECT id FROM messages
                           WHERE conversation_id=? AND transport=? AND sys_id=0 AND body=? AND is_me=?
                             AND ABS(timestamp-?) < 86400000
                           ORDER BY ABS(timestamp-?) LIMIT 1""",
                        arrayOf(cid.toString(), MmsSupport.TRANSPORT_SMS, body, if (isMe) "1" else "0",
                            m.date.toString(), m.date.toString())
                    ).use { c -> if (c.moveToFirst()) localId = c.getLong(0) }

                    if (localId == -1L && isMe) {
                        // A group send puts one provider row per recipient on
                        // the wire, so by the time the second is reached the
                        // first has already claimed the only sys_id=0 row.
                        // Incoming rows must never join an existing message:
                        // two identical texts within two minutes are two
                        // messages, not one (#780).
                        db.readableDatabase.rawQuery(
                            """SELECT id FROM messages
                               WHERE conversation_id=? AND transport=? AND body=? AND is_me=?
                                 AND ABS(timestamp-?) < 120000
                               ORDER BY ABS(timestamp-?) LIMIT 1""",
                            arrayOf(cid.toString(), MmsSupport.TRANSPORT_SMS, body,
                                if (isMe) "1" else "0", m.date.toString(), m.date.toString())
                        ).use { c -> if (c.moveToFirst()) localId = c.getLong(0) }
                    }

                    try {
                        if (localId != -1L) {
                            db.writableDatabase.execSQL(
                                """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                   VALUES(?,?,?)""",
                                arrayOf(localId.toString(), MmsSupport.TRANSPORT_SMS, m.sysId.toString())
                            )
                            // messages.sys_id keeps only the primary row; the
                            // mapping table holds the rest.
                            db.writableDatabase.execSQL(
                                "UPDATE messages SET sys_id=? WHERE id=? AND sys_id=0",
                                arrayOf(m.sysId.toString(), localId.toString())
                            )
                        } else {
                            db.writableDatabase.execSQL(
                                """INSERT INTO messages(conversation_id,body,timestamp,is_me,status,sys_id,transport,sub_id)
                                   VALUES(?,?,?,?,?,?,?,?)""",
                                arrayOf<Any?>(cid, body, MmsSupport.milliseconds(m.date) ?: m.date * 1000, if (isMe) 1 else 0,
                                    when (m.type) {
                                        android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX -> "received"
                                        android.provider.Telephony.Sms.MESSAGE_TYPE_FAILED -> "failed"
                                        else -> "sent"
                                    },
                                    m.sysId, MmsSupport.TRANSPORT_SMS, m.subId)
                            )
                            linkProviderId(db, m.sysId, MmsSupport.TRANSPORT_SMS)
                            // An inbound text that arrives while the app is not
                            // running is imported here, not through
                            // receiveMessage, so the unarchive rule has to hold
                            // on this path too (#468).
                            if (m.type == android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX) {
                                unarchiveForInbound(cid)
                            }
                        }
                    } catch (e: android.database.sqlite.SQLiteException) {
                        android.util.Log.e("RepoSync", "INSERT failed: ${e.message}", e)
                    }
                    existing.add(m.sysId)
                    done++
                    if (reportProgress) _initialSyncProgress.value = SyncProgress.import(done, pending)
                    changed = true
                }
                db.writableDatabase.setTransactionSuccessful()
            } finally {
                db.writableDatabase.endTransaction()
            }
        }
        return changed
    }

    /** One-shot heal for conversations whose stored address was reduced to bare
     *  digits before issue #207 ("A1 SRB" → "1"). The system provider still
     *  holds the original sender ID, so each affected conversation is
     *  re-addressed from the `sys_id`s of its messages. Idempotent; retries on
     *  the next sync when SMS access is still missing. Returns true when a row
     *  was rewritten. */
    private fun repairAlphanumericSenders(): Boolean {
        if (settings.alphanumericRepairDone) return false
        try {
            val byAddress = LinkedHashMap<String, MutableList<Long>>()
            context.contentResolver.query(
                android.provider.Telephony.Sms.CONTENT_URI,
                arrayOf(
                    android.provider.Telephony.Sms._ID,
                    android.provider.Telephony.Sms.ADDRESS
                ),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val addr = c.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                    if (addr.none { it.isLetter() }) continue
                    byAddress.getOrPut(addr) { mutableListOf() }.add(c.getLong(0))
                }
            }
            if (byAddress.isEmpty()) {
                settings.alphanumericRepairDone = true
                return false
            }
            var changed = false
            db.writableDatabase.beginTransaction()
            try {
                for ((addr, sysIds) in byAddress) {
                    val convoIds = mutableSetOf<Long>()
                    sysIds.chunked(500).forEach { chunk ->
                        val ph = chunk.joinToString(",") { "?" }
                        db.readableDatabase.rawQuery(
                            "SELECT DISTINCT conversation_id FROM messages WHERE transport=? AND sys_id IN ($ph)",
                            arrayOf(MmsSupport.TRANSPORT_SMS) + chunk.map { it.toString() }
                        ).use { q -> while (q.moveToNext()) convoIds.add(q.getLong(0)) }
                    }
                    for (cid in convoIds) {
                        val row = db.readableDatabase.rawQuery(
                            "SELECT address, name FROM conversations WHERE id=?",
                            arrayOf(cid.toString())
                        ).use { q ->
                            if (q.moveToFirst()) q.getString(0) to q.getString(1) else null
                        } ?: continue
                        val (oldAddr, _) = row
                        if (AddressIdentity.samePerson(oldAddr, addr)) continue
                        db.writableDatabase.execSQL(
                            """UPDATE conversations
                               SET address=?, name=CASE WHEN name=? THEN ? ELSE name END
                               WHERE id=?""",
                            arrayOf(addr, oldAddr, addr, cid.toString())
                        )
                        changed = true
                    }
                }
                db.writableDatabase.setTransactionSuccessful()
            } finally {
                db.writableDatabase.endTransaction()
            }
            settings.alphanumericRepairDone = true
            return changed
        } catch (e: SecurityException) {
            android.util.Log.e("RepoSync", "alphanumeric repair skipped: ${e.message}", e)
        } catch (e: Exception) {
            android.util.Log.e("RepoSync", "alphanumeric repair failed: ${e.message}", e)
        }
        return false
    }

    /** One-shot heal for conversations whose address was fabricated as "+10..."
     *  (or "+CC0...") before the trunk-zero guard in [AddressIdentity.canonical]:
     *  a national number whose trunk '0' was not consumed got a bogus country
     *  code prepended. The original national spelling is recovered by dropping
     *  that country code, and the row is re-addressed in place. */
    private fun repairFabricatedAddresses(): Boolean {
        if (settings.fabricatedAddressRepairDone) return false
        try {
            val rows = mutableListOf<Pair<Long, String>>()
            db.readableDatabase.rawQuery(
                "SELECT id, address FROM conversations", null
            ).use { c ->
                while (c.moveToNext()) rows += c.getLong(0) to c.getString(1)
            }
            var changed = false
            db.writableDatabase.beginTransaction()
            try {
                for ((id, addr) in rows) {
                    if (!addr.startsWith("+")) continue
                    val digits = addr.filter { it.isDigit() }
                    val cc = PhoneNumberUtils.countryCodePrefix(digits)
                    if (cc.isEmpty() || cc.length >= digits.length) continue
                    val rest = digits.drop(cc.length)
                    if (!rest.startsWith("0") || rest.length < 4) continue
                    val raw = rest
                    if (raw == addr) continue
                    db.writableDatabase.execSQL(
                        """UPDATE conversations
                           SET address=?, name=CASE WHEN name=? THEN ? ELSE name END
                           WHERE id=?""",
                        arrayOf(raw, addr, raw, id.toString())
                    )
                    // Drop the fabricated participant row; the raw address is not
                    // a parseable E.164 destination.
                    db.writableDatabase.execSQL(
                        "DELETE FROM participants WHERE normalized_destination=?",
                        arrayOf(addr)
                    )
                    changed = true
                }
                db.writableDatabase.setTransactionSuccessful()
            } finally {
                db.writableDatabase.endTransaction()
            }
            settings.fabricatedAddressRepairDone = true
            if (changed) {
                invalidateContactNames()
                refreshContactNames()
            }
            return changed
        } catch (e: Exception) {
            android.util.Log.e("RepoSync", "fabricated-address repair failed: ${e.message}", e)
        }
        return false
    }

    private fun importProviderMms(): List<MmsSupport.InboundMms> = importProviderMmsOnce()

    /**
     * Re-files group MMS that were imported before #448.
     *
     * Those messages sit in each sender's private chat, because the import
     * routed by sender. The provider still knows which thread they belong to, so
     * one pass over the stored MMS ids moves them into the group. It runs once
     * per install and is idempotent anyway, so an interrupted pass simply ends
     * where it stopped.
     *
     * @return true when anything actually moved, so the caller refreshes.
     */
    private fun repairGroupThreadsBlocking(): Boolean {
        if (settings.groupThreadRepairDone) return false
        val threads = runCatching {
            MmsProviderReader(context.contentResolver).threadsById()
        }.getOrNull().orEmpty()
        if (threads.isEmpty()) {
            settings.groupThreadRepairDone = true
            MmsTrace.i(TRACE, "group thread repair: no group threads in the provider")
            return false
        }
        data class Stored(val sysId: Long, val conversationId: Long, val sender: String)
        val rows = mutableListOf<Stored>()
        db.readableDatabase.rawQuery(
            """SELECT m.sys_id, m.conversation_id, m.address, c.address
               FROM messages m JOIN conversations c ON c.id=m.conversation_id
               WHERE m.transport='mms' AND m.sys_id>0""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val sysId = c.getLong(0)
                if (sysId !in threads) continue
                val sender = c.getString(2).orEmpty().ifBlank { c.getString(3).orEmpty() }
                rows += Stored(sysId, c.getLong(1), sender)
            }
        }
        if (rows.isEmpty()) {
            settings.groupThreadRepairDone = true
            MmsTrace.i(TRACE, "group thread repair: no stored MMS in a group thread")
            return false
        }
        val touched = mutableSetOf<Long>()
        val sources = mutableSetOf<Long>()
        for (row in rows) {
            val thread = threads[row.sysId] ?: continue
            val cid = conversationForProviderThreadBlocking(
                thread.threadId, thread.participants, row.sender
            )
            if (cid == row.conversationId) continue
            db.writableDatabase.execSQL(
                "UPDATE messages SET conversation_id=? WHERE transport='mms' AND sys_id=?",
                arrayOf(cid, row.sysId)
            )
            sources += row.conversationId
            touched += row.conversationId
            touched += cid
        }
        // A chat the wrong routing created held nothing but this group's
        // messages; once they are out it is an empty row with a stranger's name
        // at the top of the list. Same rule the app already applies on leaving a
        // chat: soft-delete, so Trash can bring it back.
        sources.forEach { trashIfEmptyBlocking(it) }
        touched.forEach { refreshConversationSnippetFor(it) }
        if (touched.isNotEmpty()) notifyChanged()
        settings.groupThreadRepairDone = true
        MmsTrace.i(
            TRACE,
            "group thread repair: ${rows.size} stored row(s), ${touched.size} conversation(s) touched"
        )
        return touched.isNotEmpty()
    }

    /** Rewrites the system provider's SMS rows whose UTF-8 bytes were stored as
     *  Latin-1, so apps and backup tools reading `content://sms` see the same
     *  clean text this app shows (#696). Best-effort: a non-default handler
     *  cannot write there and keeps displaying the locally repaired body. */
    private fun repairProviderSmsBodies(repairs: List<Pair<Long, String>>): Boolean {
        if (repairs.isEmpty()) return false
        val resolver = context.contentResolver
        var changed = false
        for ((sysId, fixed) in repairs) {
            runCatching {
                val updated = resolver.update(
                    android.content.ContentUris.withAppendedId(
                        android.provider.Telephony.Sms.CONTENT_URI, sysId
                    ),
                    ContentValues().apply { put(android.provider.Telephony.Sms.BODY, fixed) },
                    null, null
                )
                if (updated > 0) changed = true
            }.onFailure {
                Log.w(TRACE, "could not repair provider SMS $sysId: ${it.message}")
            }
        }
        if (changed) MmsTrace.i(TRACE, "provider mojibake repair: ${repairs.size} SMS bod(ies) rewritten")
        return changed
    }

    /** One-shot pass over every MMS the provider holds, because complete rows
     *  are skipped by the import and would otherwise keep their broken caption
     *  forever. */
    private fun repairProviderMmsMojibakeBlocking(): Boolean {
        if (settings.providerMojibakeRepairDone) return false
        val changed = repairProviderMmsCaptions(null)
        settings.providerMojibakeRepairDone = true
        if (changed) MmsTrace.i(TRACE, "provider mojibake repair: MMS captions rewritten")
        return changed
    }

    /**
     * Rewrites mojibake in the provider's MMS text parts and subjects, either
     * for [onlyIds] or for every MMS when null. A caption can live in the
     * `text` column or in the part's data file; both are read the way the
     * importer reads them and written back as UTF-8. Best-effort, like the SMS
     * write-back.
     */
    private fun repairProviderMmsCaptions(onlyIds: Set<Long>?): Boolean {
        val resolver = context.contentResolver
        var changed = false
        runCatching {
            resolver.query(
                android.net.Uri.parse("content://mms/part"),
                arrayOf("_id", "mid", "ct", "text", "_data", "chset"),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val mime = c.getString(2).orEmpty()
                    if (MmsSupport.mime(mime) != "text/plain") continue
                    val partId = c.getLong(0)
                    val mid = c.getLong(1)
                    if (partId <= 0 || (onlyIds != null && mid !in onlyIds)) continue
                    val dataBacked = !c.isNull(4)
                    val chset = if (c.isNull(5)) 106 else c.getInt(5)
                    val raw = if (!dataBacked) {
                        c.getString(3).orEmpty()
                    } else {
                        val bytes = runCatching {
                            resolver.openInputStream(
                                android.net.Uri.parse("content://mms/part/$partId")
                            )?.use { it.readBytes() }
                        }.getOrNull() ?: continue
                        MmsSupport.decodeText(bytes, chset)
                    }
                    if (raw.isEmpty()) continue
                    val fixed = Mojibake.repair(raw)
                    if (fixed == raw) continue
                    val uri = android.net.Uri.parse("content://mms/part/$partId")
                    var written = false
                    if (dataBacked) {
                        runCatching {
                            resolver.openOutputStream(uri, "wt")?.use { out ->
                                out.write(fixed.toByteArray(java.nio.charset.StandardCharsets.UTF_8))
                                written = true
                            }
                        }.onFailure {
                            Log.w(TRACE, "could not rewrite provider MMS part $partId data: ${it.message}")
                        }
                    }
                    runCatching {
                        val updated = resolver.update(
                            uri,
                            ContentValues().apply {
                                put("text", fixed)
                                put("chset", 106)
                            },
                            null, null
                        )
                        if (updated > 0) written = true
                    }.onFailure {
                        Log.w(TRACE, "could not rewrite provider MMS part $partId: ${it.message}")
                    }
                    if (written) changed = true
                }
            }
        }.onFailure {
            Log.w(TRACE, "provider MMS text scan failed: ${it.message}")
        }
        runCatching {
            resolver.query(
                android.provider.Telephony.Mms.CONTENT_URI,
                arrayOf("_id", "subject"),
                "subject IS NOT NULL", null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    if (id <= 0 || (onlyIds != null && id !in onlyIds)) continue
                    val raw = c.getString(1) ?: continue
                    if (raw.isEmpty()) continue
                    val fixed = Mojibake.repair(raw)
                    if (fixed == raw) continue
                    runCatching {
                        val updated = resolver.update(
                            android.content.ContentUris.withAppendedId(
                                android.provider.Telephony.Mms.CONTENT_URI, id
                            ),
                            ContentValues().apply { put("subject", fixed) },
                            null, null
                        )
                        if (updated > 0) changed = true
                    }.onFailure {
                        Log.w(TRACE, "could not rewrite provider MMS $id subject: ${it.message}")
                    }
                }
            }
        }.onFailure {
            Log.w(TRACE, "provider MMS subject scan failed: ${it.message}")
        }
        return changed
    }

    /**
     * Folds reaction notices already stored as bubbles into their quoted
     * message (#711). Provider rows stay in the system database; their local
     * linkage moves to the target so the next sync does not import the notice
     * again. Runs once and leaves unmatched notices untouched.
     */
    private fun repairReactionNoticesBlocking(): Boolean {
        val needSms = !settings.reactionNoticeRepairDone
        val needMms = !settings.reactionNoticeRepairV2Done
        if (!needSms && !needMms) return false
        val transports = buildList {
            if (needSms) add(MmsSupport.TRANSPORT_SMS)
            if (needMms) add(MmsSupport.TRANSPORT_MMS)
        }
        data class Notice(
            val id: Long,
            val conversationId: Long,
            val emoji: String,
            val snippet: String,
            val added: Boolean
        )
        val notices = ArrayList<Notice>()
        val placeholders = transports.joinToString(",") { "?" }
        db.readableDatabase.rawQuery(
            "SELECT id,conversation_id,body FROM messages " +
                "WHERE is_me=0 AND transport IN ($placeholders) AND body<>'' " +
                "ORDER BY timestamp ASC, id ASC",
            transports.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                val parsed = ReactionFallback.parse(c.getString(2).orEmpty()) ?: continue
                notices.add(
                    Notice(c.getLong(0), c.getLong(1), parsed.emoji, parsed.snippet, parsed.added)
                )
            }
        }
        if (notices.isEmpty()) {
            if (needSms) settings.reactionNoticeRepairDone = true
            if (needMms) settings.reactionNoticeRepairV2Done = true
            return false
        }
        var repaired = false
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            for (notice in notices) {
                val targetId = applyReactionToConversationBlocking(
                    notice.conversationId, notice.emoji, notice.snippet, notice.added,
                    excludeId = notice.id
                )
                if (targetId < 0L) continue
                database.execSQL(
                    "UPDATE message_provider_ids SET message_id=? WHERE message_id=?",
                    arrayOf(targetId.toString(), notice.id.toString())
                )
                database.execSQL("DELETE FROM messages WHERE id=?", arrayOf(notice.id.toString()))
                repaired = true
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        if (needSms) settings.reactionNoticeRepairDone = true
        if (needMms) settings.reactionNoticeRepairV2Done = true
        return repaired
    }

    /**
     * Reads again every stored body that arrived as UTF-8 read through
     * Latin-1 (#652).
     *
     * The rows were filed exactly as the network declared them, so a message
     * that arrived broken stays broken until it is read again. The same
     * unambiguous test that guards arrival guards the rewrite, messages are
     * streamed rather than collected, and the pass marks itself done in the
     * same write that stores the flag — a phone with nothing to repair pays one
     * scan and never another.
     *
     * @return true when a body changed, so the caller refreshes.
     */
    private fun repairInboundMojibakeBlocking(): Boolean {
        if (settings.mojibakeRepairDone && settings.eucKrRepairDone && settings.cjkRepairDone &&
            settings.cp1252RepairDone
        ) return false
        val repaired = mutableListOf<Pair<Long, String>>()
        db.readableDatabase.rawQuery(
            "SELECT id,body FROM messages WHERE body<>''", null
        ).use { c ->
            while (c.moveToNext()) {
                val body = c.getString(1).orEmpty()
                // Encoding only: a stored body must not be trimmed here, or the
                // pass would rewrite rows for a reason it does not report.
                val fixed = Mojibake.repair(body)
                if (fixed != body) repaired += c.getLong(0) to fixed
            }
        }
        if (repaired.isNotEmpty()) {
            db.writableDatabase.beginTransaction()
            try {
                for ((id, body) in repaired) {
                    db.writableDatabase.execSQL(
                        "UPDATE messages SET body=? WHERE id=?", arrayOf<Any>(body, id)
                    )
                }
                db.writableDatabase.setTransactionSuccessful()
            } finally {
                db.writableDatabase.endTransaction()
            }
        }
        settings.mojibakeRepairDone = true
        settings.eucKrRepairDone = true
        settings.cjkRepairDone = true
        settings.cp1252RepairDone = true
        MmsTrace.i(TRACE, "mojibake repair: ${repaired.size} bod(ies) read again")
        return repaired.isNotEmpty()
    }

    /**
     * Stamps the provider thread of an outbox row onto the conversation the
     * message belongs to.
     *
     * The `:mms` store creates the thread from the recipients when it writes the
     * outbox row, so this is the same thread an inbound reply will arrive on. It
     * is what makes a group send adoptable by id rather than only by member set.
     */
    fun adoptProviderThreadFromOutbox(messageId: Long, outboxRowId: Long) {
        if (messageId <= 0 || outboxRowId <= 0) return
        val threadId = runCatching {
            context.contentResolver.query(
                android.net.Uri.parse("content://mms/$outboxRowId"),
                arrayOf("thread_id"), null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
        }.getOrDefault(0L)
        if (threadId <= 0) return
        var conversationId = 0L
        db.readableDatabase.rawQuery(
            "SELECT conversation_id FROM messages WHERE id=?", arrayOf(messageId.toString())
        ).use { c -> if (c.moveToFirst()) conversationId = c.getLong(0) }
        if (conversationId <= 0) return
        runCatching {
            db.writableDatabase.execSQL(
                "UPDATE OR IGNORE conversations SET provider_thread_id=? " +
                    "WHERE id=? AND provider_thread_id=0",
                arrayOf(threadId, conversationId)
            )
        }.onFailure {
            MmsTrace.w(TRACE, "could not adopt provider thread $threadId for chat $conversationId", it)
        }
    }

    internal data class MmsImportResult(
        val imported: List<MmsSupport.InboundMms>,
        val changed: Boolean
    )

    private fun importProviderMmsOnce(): List<MmsSupport.InboundMms> =
        importProviderMmsRange(0L).imported

    internal fun importProviderMmsRange(minId: Long): MmsImportResult {
        val storedParts = mutableMapOf<Long, MutableSet<String>>()
        val noticed = mutableSetOf<Long>()
        db.readableDatabase.rawQuery(
            "SELECT sys_id, media_uri, body FROM messages WHERE transport='mms' AND sys_id>0", null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val sysId = cursor.getLong(0)
                storedParts.getOrPut(sysId) { mutableSetOf() }
                    .add(cursor.getString(1).orEmpty())
                if (MmsSupport.carriesNotice(cursor.getString(2).orEmpty())) noticed.add(sysId)
            }
        }
        // Reaction MMS rows consumed into a target message are linked through
        // message_provider_ids without a message row of their own; count them
        // as complete so every sync does not apply the same notice again.
        db.readableDatabase.rawQuery(
            """SELECT p.sys_id FROM message_provider_ids p
               WHERE p.transport=? AND NOT EXISTS (
                   SELECT 1 FROM messages m WHERE m.transport=? AND m.sys_id=p.sys_id
               )""",
            arrayOf(MmsSupport.TRANSPORT_MMS, MmsSupport.TRANSPORT_MMS)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                storedParts.getOrPut(cursor.getLong(0)) { mutableSetOf() }
            }
        }
        val existing: Set<Long> = storedParts.keys
        val imported = mutableListOf<MmsSupport.InboundMms>()
        // Counts of what the provider offered and what was taken, because the
        // difference is the whole duplicate story: a sent picture whose outbox
        // row was never linked is imported a second time, and the only evidence
        // is that "offered" grew while "linked" did not.
        var offered = 0
        var linked = 0
        var changed = false
        val refreshed = mutableSetOf<Long>()
        val providerTouched = mutableSetOf<Long>()
        val reader = MmsProviderReader(context.contentResolver)
        // A provider MMS whose parts are all stored is skipped without reading
        // its addresses or opening a transaction. One part is enough to tell,
        // because the batch part index carries every media part id (#364).
        // A row that still carries the "not displayed" notice is never skipped:
        // the notice is a claim about the parts, so only re-reading them can say
        // whether it is still true.
        // If that index cannot be read, skip everything already linked instead
        // of re-reading the whole provider; the next sync retries the backfill.
        val skip = try {
            val mediaParts = reader.mediaPartsById()
            if (mediaParts == null) existing - noticed
            else MmsSupport.skippableMmsIds(storedParts, mediaParts, noticed)
        } catch (e: Exception) {
            MmsTrace.w(TRACE, "MMS part index unavailable; skipping linked rows only", e)
            existing - noticed
        }
        MmsTrace.i(
            TRACE,
            "MMS import: ${existing.size} provider row(s) linked, ${skip.size} complete"
        )
        try {
            reader.read(skip, minId = minId) { message ->
                providerTouched += message.id
                runOnIo {
                    offered++
                    val database = db.writableDatabase
                    database.beginTransaction()
                    try {
                        // One provider MMS can carry several pictures. Each
                        // becomes a message row of its own, grouped by sys_id, so
                        // every picture is shown (#398). A row is missing when
                        // its part URI is not linked yet, which also backfills
                        // multi-picture MMS imported before this change.
                        val mediaRows: List<Pair<String, Long?>> =
                            message.content.mediaRows().ifEmpty { listOf("text" to null) }
                        fun partUri(partId: Long?): String =
                            partId?.let { "content://mms/part/$it" } ?: ""
                        val present = mutableSetOf<String>()
                        database.rawQuery(
                            "SELECT media_uri FROM messages WHERE transport='mms' AND sys_id=?",
                            arrayOf(message.id.toString())
                        ).use { cursor ->
                            while (cursor.moveToNext()) present.add(cursor.getString(0).orEmpty())
                        }
                        val missing = mediaRows.filter { partUri(it.second) !in present }
                        if (missing.isNotEmpty()) {
                            changed = true
                            val address = canonical(message.address).ifEmpty { message.address }
                            // The provider's own thread decides where a group MMS
                            // belongs, not its sender (#448). A 1:1 keeps the
                            // existing rules, including the trash restore.
                            val cid = conversationForProviderThreadBlocking(
                                message.threadId, message.participants, address, message.subId
                            )
                            // Same sender/keyword routing as SMS: blocked MMS
                            // lands in Spam & blocked and never notifies.
                            val decision = MmsBlockRouting.decide(
                                isMe = message.isMe,
                                addressBlocked = !message.isMe && isAddressBlocked(address),
                                body = message.content.body,
                                keywords = settings.blockedKeywords,
                                keywordSenderAllowed = settings.isKeywordSenderAllowed(address)
                            )
                            // Group chats are MMS threads, so Google Messages
                            // reaction notices in a group arrive as a text-only
                            // MMS (#711). Apply them to the quoted message
                            // instead of storing another bubble.
                            val reaction = if (!message.isMe && message.content.mediaRows().isEmpty()) {
                                ReactionFallback.parse(MessageBody.inbound(message.content.body))
                            } else null
                            val reactionTarget = reaction?.let {
                                applyReactionToConversationBlocking(
                                    cid, it.emoji, it.snippet, it.added
                                )
                            } ?: -1L
                            if (reactionTarget >= 0L) {
                                database.execSQL(
                                    """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                       VALUES(?,?,?)""",
                                    arrayOf(
                                        reactionTarget.toString(),
                                        MmsSupport.TRANSPORT_MMS,
                                        message.id.toString()
                                    )
                                )
                                refreshed.add(cid)
                                MmsTrace.i(
                                    TRACE,
                                    "applied provider MMS reaction row=${message.id} " +
                                        "to message=$reactionTarget"
                                )
                            } else {
                            mediaRows.forEachIndexed { index, (mediaType, partId) ->
                                val uri = partUri(partId)
                                if (uri in present) return@forEachIndexed
                                database.insertOrThrow("messages", null, ContentValues().apply {
                                    put("conversation_id", cid)
                                    // The caption belongs to the message, not to
                                    // each of its pictures.
                                    put("body", if (index == 0) message.content.body else "")
                                    put("timestamp", message.timestamp)
                                    put("is_me", if (message.isMe) 1 else 0)
                                    put("status", if (message.isMe) "sent" else "received")
                                    put("sys_id", message.id)
                                    put("transport", MmsSupport.TRANSPORT_MMS)
                                    put("sub_id", message.subId)
                                    put("media_type", mediaType)
                                    put("media_uri", uri)
                                    put("address", if (message.isMe) "" else address)
                                    if (decision == MmsBlockRouting.Decision.BLOCKED_KEYWORD) {
                                        put("deleted_at", message.timestamp)
                                        put("blocked_reason", TrashReason.BLOCKED_KEYWORD)
                                    }
                                })
                            }
                            // A backfilled picture must not resurrect an old
                            // conversation as unread: the provider's read flag
                            // never gets set by this app, so every old unread
                            // message would bump its badge again on upgrade.
                            if (MmsSupport.countsAsNewUnread(
                                    message.isMe, message.read, alreadyStored = present.isNotEmpty()
                                ) && MmsBlockRouting.shouldCountUnread(decision) && cid != viewedConversationId
                            ) database.execSQL(
                                "UPDATE conversations SET unread_count=unread_count+1 WHERE id=?", arrayOf(cid)
                            )
                            // An inbound picture is a new message too, so the
                            // conversation comes back to the inbox (#468).
                            if (!message.isMe && decision == MmsBlockRouting.Decision.DELIVER) unarchiveForInbound(cid)
                            if (decision == MmsBlockRouting.Decision.BLOCKED_NUMBER) {
                                database.execSQL(
                                    "UPDATE conversations SET unread_count=0, blocked=1, " +
                                        "blocked_at=CASE WHEN blocked_at>0 THEN blocked_at ELSE ? END WHERE id=?",
                                    arrayOf<Any?>(message.timestamp, cid)
                                )
                            }
                            // The provider row this import just consumed must be
                            // linkable, or a permanent delete cannot purge it and
                            // the thread returns on the next restart (#449). One
                            // row per part: every part shares the provider id.
                            database.execSQL(
                                """INSERT OR IGNORE INTO message_provider_ids(message_id, transport, sys_id)
                                   SELECT id, transport, sys_id FROM messages
                                   WHERE transport=? AND sys_id=?""",
                                arrayOf<Any>(MmsSupport.TRANSPORT_MMS, message.id)
                            )
                            refreshed.add(cid)
                            upsertParticipant(database, address, message.subId)
                            if (!message.isMe && present.isEmpty() && MmsBlockRouting.shouldNotify(decision)) imported.add(
                                MmsSupport.InboundMms(
                                    address,
                                    message.content.body,
                                    message.timestamp,
                                    imageUri = message.content.imageId?.let { "content://mms/part/$it" },
                                    // Only a pure voice-note MMS surfaces its audio
                                    // as the notification attachment; a picture+audio
                                    // MMS shows the picture (audio is its own row).
                                    audioUri = if (message.content.mediaType == "audio")
                                        message.content.audioId?.let { "content://mms/part/$it" } else null,
                                    contactUri = message.content.contactIds.firstOrNull()
                                        ?.let { "content://mms/part/$it" },
                                    conversationId = cid,
                                    subId = message.subId
                                )
                            )
                            MmsTrace.i(
                                TRACE,
                                "imported provider MMS row=${message.id} " +
                                    "mine=${message.isMe} media=${message.content.mediaType} " +
                                    "parts=${mediaRows.size} sub=${message.subId} read=${message.read}"
                            )
                            }
                        } else {
                            linked++
                            MmsTrace.i(TRACE, "provider MMS row=${message.id} already present, skipped")
                        }
                        // The first row carries the message's caption and, on an
                        // import older than #398, the "N additional attachments
                        // not displayed" notice. The provider is the source of
                        // truth, so a re-scan rewrites a body that no longer
                        // matches what the app can show.
                        val firstUri = partUri(mediaRows.firstOrNull()?.second)
                        val freshBody = message.content.body
                        // A row the provider no longer describes at all keeps
                        // whatever it already says.
                        val providerEmpty = freshBody.isBlank() &&
                            message.content.mediaRows().isEmpty()
                        database.rawQuery(
                            "SELECT id,body FROM messages WHERE transport='mms' AND sys_id=?" +
                                " AND media_uri=? LIMIT 1",
                            arrayOf(message.id.toString(), firstUri)
                        ).use { cursor ->
                            if (cursor.moveToFirst()) {
                                val rowId = cursor.getLong(0)
                                val stored = cursor.getString(1).orEmpty()
                                val refreshedBody =
                                    MmsSupport.refreshedBody(stored, freshBody, providerEmpty)
                                if (refreshedBody != stored) {
                                    changed = true
                                    database.execSQL(
                                        "UPDATE messages SET body=? WHERE id=?",
                                        arrayOf<Any>(refreshedBody, rowId)
                                    )
                                    refreshed.add(
                                        database.rawQuery(
                                            "SELECT conversation_id FROM messages WHERE id=?",
                                            arrayOf(rowId.toString())
                                        ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                                    )
                                    MmsTrace.i(TRACE, "refreshed provider MMS row=${message.id} body")
                                }
                            }
                        }
                        database.setTransactionSuccessful()
                    } finally {
                        database.endTransaction()
                    }
                }
            }
        } catch (e: Exception) {
            MmsTrace.w(TRACE, "MMS import stopped after $offered row(s); retry on next sync", e)
        }
        if (providerTouched.isNotEmpty() && repairProviderMmsCaptions(providerTouched)) {
            MmsTrace.i(TRACE, "provider MMS captions repaired for ${providerTouched.size} row(s)")
        }
        refreshed.forEach { refreshConversationSnippetFor(it) }
        MmsTrace.i(TRACE, MmsSupport.importSummary(offered, imported.size, linked))
        return MmsImportResult(imported, changed)
    }

    /** Imports MMS that finished downloading and returns the inbound messages
     *  that were new, so the caller can notify. Not wrapped in [runOnIo]:
     *  [importProviderMms] already serializes its writes on the same executor. */
    fun importDownloadedMms(): List<MmsSupport.InboundMms> {
        val imported = importProviderMms()
        // The rows were written straight to the database, so an open chat and
        // the conversation list only learn of them when told: without this a
        // picture that arrives while its chat is on screen stays invisible until
        // something else changes.
        if (imported.isNotEmpty()) notifyChanged()
        return imported
    }

    /** Re-runs [syncFromSystem] with the loading UI active. */
    fun requeryFromSystem() {
        if (!needsInitialImport) return
        _initialSyncDone.value = false
        if (syncRunning || databaseSwapInProgress) {
            syncPending.set(true)
            return
        }
        syncFromSystem()
    }

    /** Recomputes snippet/timestamp/last_is_me from each conversation's newest message. */
    private fun refreshConversationSnippets() {
        db.writableDatabase.execSQL(
            """UPDATE conversations SET
                 snippet=COALESCE((SELECT CASE WHEN locked=1 THEN '@Lock' WHEN media_type='image' THEN 'Photo' ELSE body END FROM messages WHERE conversation_id=conversations.id AND deleted_at=0 ORDER BY timestamp DESC, id DESC LIMIT 1),''),
                 timestamp=COALESCE((SELECT MAX(timestamp) FROM messages WHERE conversation_id=conversations.id AND deleted_at=0),0),
                 last_is_me=COALESCE((SELECT is_me FROM messages WHERE conversation_id=conversations.id AND deleted_at=0 ORDER BY timestamp DESC LIMIT 1),0)
               WHERE id IN (SELECT DISTINCT conversation_id FROM messages WHERE deleted_at=0)"""
        )
    }

    /** Folds conversations that [samePerson] considers the same contact into the
     *  earliest one. Heals threads that were already split before the lookup fix
     *  (issue #183). Idempotent; ignores trashed conversations. */
    private fun mergeSplitConversations() {
        val convos = ArrayList<Triple<Long, String, Int>>()
        db.readableDatabase.rawQuery(
            "SELECT id, address, deleted_at FROM conversations ORDER BY id", null
        ).use { c -> while (c.moveToNext()) convos.add(Triple(c.getLong(0), c.getString(1), c.getInt(2))) }
        // A group is a thread in its own right, not a spelling variant of the
        // 1:1 it shares a contact with. Folding it in would delete the group and
        // hand its messages to the private chat, so groups are left alone on
        // both sides of the merge.
        val groups = HashSet<Long>()
        db.readableDatabase.rawQuery(
            "SELECT conversation_id FROM conversation_recipients GROUP BY conversation_id HAVING count(*)>1", null
        ).use { c -> while (c.moveToNext()) groups.add(c.getLong(0)) }
        val canon = convos.map { canonical(it.second) }
        val primary = HashMap<Long, Long>()
        for (i in convos.indices) {
            val a = convos[i]
            if (a.third != 0 || a.first in groups) { primary[a.first] = a.first; continue }
            var base = a.first
            for (j in 0 until i) {
                val b = convos[j]
                if (b.third != 0 || b.first in groups || primary[b.first] != b.first) continue
                val ca = canon[i]
                val same = samePerson(b.second, a.second) ||
                    (ca.isNotEmpty() && ca == canon[j])
                if (same) { base = primary.getValue(b.first); break }
            }
            primary[a.first] = base
        }
        val mutedIds = convos.asSequence()
            .filter { it.third == 0 && it.first !in groups }
            .map { it.first }
            .filter { NotificationHelper.conversationChannelMuted(context, it) }
            .toSet()
        val byRoot = primary.entries.groupBy({ it.value }, { it.key })
        val survivorByRoot = HashMap<Long, Long>()
        for ((root, ids) in byRoot) {
            survivorByRoot[root] = if (ids.size > 1) {
                preferredMergeSurvivor(ids, mutedIds)
            } else {
                root
            }
        }
        val toMerge = primary.mapNotNull { (id, root) ->
            val survivor = survivorByRoot.getValue(root)
            if (id == survivor) null else id to survivor
        }.toMap()
        if (toMerge.isEmpty()) return

        db.writableDatabase.beginTransaction()
        try {
            for ((id, p) in toMerge) {
                val pDraft: String
                val pArchived: Int
                val pUnread: Int
                db.readableDatabase.rawQuery(
                    "SELECT draft, archived, unread_count FROM conversations WHERE id=?", arrayOf(p.toString())
                ).use { c ->
                    if (c.moveToFirst()) {
                        pDraft = c.getString(0) ?: ""
                        pArchived = c.getInt(1)
                        pUnread = c.getInt(2)
                    } else continue
                }
                val sDraft: String
                val sArchived: Int
                val sUnread: Int
                db.readableDatabase.rawQuery(
                    "SELECT draft, archived, unread_count FROM conversations WHERE id=?", arrayOf(id.toString())
                ).use { c ->
                    if (c.moveToFirst()) {
                        sDraft = c.getString(0) ?: ""
                        sArchived = c.getInt(1)
                        sUnread = c.getInt(2)
                    } else continue
                }
                db.writableDatabase.execSQL(
                    "UPDATE conversations SET draft=?, archived=?, unread_count=? WHERE id=?",
                    arrayOf<Any?>(
                        if (pDraft.isEmpty()) sDraft else pDraft,
                        if (pArchived == 1 || sArchived == 1) 1 else 0,
                        mergedUnreadCount(pUnread, sUnread),
                        p.toString()
                    )
                )
                db.writableDatabase.execSQL(
                    "UPDATE messages SET conversation_id=? WHERE conversation_id=?",
                    arrayOf(p.toString(), id.toString())
                )
                db.writableDatabase.execSQL(
                    "UPDATE scheduled_messages SET conversation_id=? WHERE conversation_id=?",
                    arrayOf(p.toString(), id.toString())
                )
                db.writableDatabase.execSQL(
                    """UPDATE conversation_notifications SET conversation_id=?
                       WHERE conversation_id=? AND NOT EXISTS(
                         SELECT 1 FROM conversation_notifications WHERE conversation_id=?)""",
                    arrayOf(p.toString(), id.toString(), p.toString())
                )
                db.writableDatabase.execSQL(
                    "DELETE FROM conversations WHERE id=?", arrayOf(id.toString())
                )
            }
            db.writableDatabase.setTransactionSuccessful()
        } finally {
            db.writableDatabase.endTransaction()
        }
        refreshConversationSnippets()
        notifyChanged()
    }

    @Volatile private var migrationStarted = false

    /** One-shot (per install) migration to canonical E.164 addresses:
     *  1. rewrites each phone-number conversation's address to its E.164 form,
     *  2. folds conversations whose spellings normalize to the same person,
     *  3. populates the participants table (display form, country, SIM),
     *  4. renames fallback names that still hold the old raw address.
     *  Re-runs its display pass when the device region changes (SIM/locale).
     *  Safe to call repeatedly; actual work happens once. */
    fun migrateParticipants() {
        if (migrationStarted) return
        migrationStarted = true
        runOnIo { runParticipantMigration() }
    }

    /** Imports bring in fresh (possibly raw) conversations; force a re-scan.
     *  Cheap in steady state: every address is already E.164, so the pass
     *  reduces to idempotent participant upserts. */
    fun reMigrateParticipants() {
        settings.participantsMigrated = false
        migrationStarted = true
        runOnIo { runParticipantMigration() }
    }

    private fun runParticipantMigration() {
        val region = PhoneNumberUtils.region()
        val firstRun = !settings.participantsMigrated
        val regionChanged = settings.phoneRegion.isNotBlank() && settings.phoneRegion != region

        if (!firstRun && !regionChanged) { settings.phoneRegion = region; return }

        if (regionChanged) {
            db.readableDatabase.rawQuery(
                "SELECT normalized_destination FROM participants", null
            ).use { c ->
                var updated = 0
                while (c.moveToNext()) {
                    val e164 = c.getString(0)
                    db.writableDatabase.execSQL(
                        "UPDATE participants SET display_destination=? WHERE normalized_destination=?",
                        arrayOf(PhoneNumberUtils.displayFor(e164, region), e164)
                    )
                    updated++
                }
            }
        }

        if (firstRun) {
            val convos = mutableListOf<Triple<Long, String, String>>()
            db.readableDatabase.rawQuery(
                "SELECT id, address, name FROM conversations", null
            ).use { c ->
                while (c.moveToNext()) {
                    convos.add(Triple(c.getLong(0), c.getString(1), c.getString(2)))
                }
            }
            // Group by canonical E.164; a group with >1 row means the same
            // person split across address spellings (issue #183, generalized).
            // Addresses that don't resolve to a number (alphanumeric IDs,
            // ambiguous locals) are left untouched — samePerson still
            // dedupes them at merge time.
            val byE164 = LinkedHashMap<String, MutableList<Triple<Long, String, String>>>()
            for (convo in convos) {
                val e164 = PhoneNumberUtils.toE164(convo.second, region) ?: continue
                byE164.getOrPut(e164) { mutableListOf() }.add(convo)
            }

            db.writableDatabase.beginTransaction()
            try {
                for ((e164, group) in byE164) {
                    // Primary: a muted channel first, else an already-canonical
                    // row, else the lowest id.
                    val mutedIds = group.asSequence()
                        .map { it.first }
                        .filter { NotificationHelper.conversationChannelMuted(context, it) }
                        .toSet()
                    val defaultPrimary = group.firstOrNull { it.second == e164 }?.first
                        ?: group.minOf { it.first }
                    val primaryId = preferredMergeSurvivor(
                        group.map { it.first },
                        mutedIds,
                        defaultPrimary
                    )
                    val primary = group.first { it.first == primaryId }
                    for ((id, addr, _) in group) {
                        if (id == primary.first) {
                            if (addr != e164) {
                                db.writableDatabase.execSQL(
                                    """UPDATE conversations
                                       SET address=?, name=CASE WHEN name=? THEN ? ELSE name END
                                       WHERE id=?""",
                                    arrayOf(e164, addr, e164, id.toString())
                                )
                            }
                        } else {
                            db.writableDatabase.execSQL(
                                "UPDATE messages SET conversation_id=? WHERE conversation_id=?",
                                arrayOf(primary.first.toString(), id.toString())
                            )
                            db.writableDatabase.execSQL(
                                "UPDATE scheduled_messages SET conversation_id=? WHERE conversation_id=?",
                                arrayOf(primary.first.toString(), id.toString())
                            )
                            db.writableDatabase.execSQL(
                                """UPDATE conversation_notifications SET conversation_id=?
                                   WHERE conversation_id=? AND NOT EXISTS(
                                     SELECT 1 FROM conversation_notifications WHERE conversation_id=?)""",
                                arrayOf(primary.first.toString(), id.toString(), primary.first.toString())
                            )
                            db.writableDatabase.execSQL(
                                "DELETE FROM conversations WHERE id=?", arrayOf(id.toString())
                            )
                        }
                    }
                    upsertParticipant(db.writableDatabase, e164)
                }
                // Blocked numbers keep their stored spelling; normalize + dedupe.
                db.readableDatabase.rawQuery(
                    "SELECT id, number FROM blocked_numbers", null
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val num = c.getString(1)
                        val e164 = PhoneNumberUtils.toE164(num, region) ?: continue
                        if (e164 != num) {
                            val other = db.writableDatabase.rawQuery(
                                "SELECT id FROM blocked_numbers WHERE number=?", arrayOf(e164)
                            ).use { q -> if (q.moveToFirst()) q.getLong(0) else -1L }
                            if (other != -1L && other != id) {
                                db.writableDatabase.execSQL(
                                    "DELETE FROM blocked_numbers WHERE id=?", arrayOf(id.toString())
                                )
                            } else {
                                db.writableDatabase.execSQL(
                                    "UPDATE blocked_numbers SET number=? WHERE id=?",
                                    arrayOf(e164, id.toString())
                                )
                            }
                        }
                    }
                }
                db.writableDatabase.setTransactionSuccessful()
            } catch (e: Exception) {
                throw e
            } finally {
                db.writableDatabase.endTransaction()
            }
            settings.participantsMigrated = true
            refreshConversationSnippets()
            notifyChanged()
        }
        settings.phoneRegion = region
    }

    /** Writes an outgoing SMS into the system Sent box (required when default app)
     *  and links the new provider id to our local row, preventing re-import dups. */
    fun writeSentToSystem(address: String, body: String, subId: Int = -1) {
        try {
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put(android.provider.Telephony.Sms.ADDRESS, address)
                put(android.provider.Telephony.Sms.BODY, body)
                put(android.provider.Telephony.Sms.DATE, now)
                put(android.provider.Telephony.Sms.READ, 1)
                put(
                    android.provider.Telephony.Sms.TYPE,
                    android.provider.Telephony.Sms.MESSAGE_TYPE_SENT
                )
                if (subId > 0) put(android.provider.Telephony.Sms.SUBSCRIPTION_ID, subId)
            }
            val sysId = context.contentResolver.insert(
                android.provider.Telephony.Sms.Sent.CONTENT_URI, cv
            )?.lastPathSegment?.toLongOrNull() ?: -1L
            if (sysId > 0) {
                // Pick the message we just created: same body+is_me+sys_id=0, most recent
                // for that conversation. The (conversation_id, timestamp DESC) index
                // makes this O(log n) rather than a full messages scan with ABS().
                val convoId = conversationIdForAddress(address) ?: return
                db.writableDatabase.execSQL(
                    """UPDATE messages SET sys_id=? WHERE id=(
                       SELECT id FROM messages
                       WHERE conversation_id=? AND transport='sms' AND media_type='text' AND sys_id=0 AND body=? AND is_me=1
                       ORDER BY timestamp DESC LIMIT 1)""",
                    arrayOf(sysId.toString(), convoId.toString(), body)
                )
            }
        } catch (_: Exception) {
        }
    }

    /** After a backup import, re-populates the system SMS provider so the rest of
     *  the phone (the phone's own messaging app, other SMS tools) mirrors the
     *  restored history. Best-effort: only possible while this app is the default
     *  handler; rows whose sys_id still exists in the provider are skipped, and
     *  freshly inserted rows get their new provider id written back locally so the
     *  next system sync does not duplicate them.
     *
     *  Only plain SMS is mirrored. Writing MMS into `content://mms` means building
     *  a multipart, uploading each part, then setting the message box, and doing
     *  that wrong leaves malformed entries in the user's system store -- so an
     *  imported MMS stays in this app only, which is deliberate rather than
     *  forgotten.
     *
     *  The existence check for already-mirrored rows is one query per row, which
     *  is a binder round trip each. For a 50k import that dominates the run, so
     *  the set of live provider ids is read once and membership tested in memory.
     */
    fun pushLocalMessagesToProvider() {
        try {
            val resolver = context.contentResolver
            val providerUri = android.provider.Telephony.Sms.CONTENT_URI

            // One read of the live ids, instead of a per-row existence query.
            // Also remember what the provider already holds by content: a
            // restored backup carries old-device sys_ids, and a second restore
            // of the same backup would otherwise insert a duplicate copy of
            // every plain SMS into the system store even when the app DB deduped.
            fun providerSmsKey(address: String, date: Long, type: Int, body: String): String =
                "${address.length}:$address|$date|$type|$body"
            val live = HashSet<Long>()
            val providerContent = HashMap<String, Long>()
            runCatching {
                resolver.query(
                    providerUri,
                    arrayOf(
                        android.provider.Telephony.Sms._ID,
                        android.provider.Telephony.Sms.ADDRESS,
                        android.provider.Telephony.Sms.DATE,
                        android.provider.Telephony.Sms.TYPE,
                        android.provider.Telephony.Sms.BODY
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        live.add(id)
                        val address = c.getString(1) ?: continue
                        val date = c.getLong(2)
                        val type = c.getInt(3)
                        val body = c.getString(4) ?: ""
                        providerContent.putIfAbsent(providerSmsKey(address, date, type, body), id)
                    }
                }
            }.onFailure {
                // Without a readable provider nothing can be written anyway, and
                // a half-mirrored history is worse than none.
                Log.w("RepoMirror", "provider not readable, not mirroring: ${it.message}")
                return
            }

            val linked = ArrayList<Pair<Long, Long>>()
            var attempted = 0
            db.readableDatabase.rawQuery(
                "SELECT m.id, c.address, m.body, m.timestamp, m.is_me, m.status, m.sub_id, m.sys_id " +
                    "FROM messages m JOIN conversations c ON c.id = m.conversation_id " +
                    "WHERE m.deleted_at=0 AND m.transport='sms' AND m.media_type='text' AND m.media_uri=''",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val localId = c.getLong(0)
                    val existingSysId = c.getLong(7)
                    if (existingSysId > 0 && live.contains(existingSysId)) continue
                    val address = c.getString(1) ?: continue
                    val body = c.getString(2) ?: continue
                    val isMe = c.getInt(4) == 1
                    val date = c.getLong(3)
                    val smsType = if (isMe) android.provider.Telephony.Sms.MESSAGE_TYPE_SENT
                        else android.provider.Telephony.Sms.MESSAGE_TYPE_INBOX
                    val existing = providerContent[providerSmsKey(address, date, smsType, body)]
                    if (existing != null && live.contains(existing)) {
                        // Already in the system store (e.g. a re-restore of a
                        // cross-device backup): link it instead of duplicating.
                        linked.add(localId to existing)
                        if (linked.size >= MIRROR_FLUSH_EVERY) {
                            writeBackSysIds(linked)
                            linked.clear()
                        }
                        continue
                    }
                    attempted++
                    val cv = ContentValues().apply {
                        put(android.provider.Telephony.Sms.ADDRESS, address)
                        put(android.provider.Telephony.Sms.BODY, body)
                        put(android.provider.Telephony.Sms.DATE, date)
                        put(android.provider.Telephony.Sms.READ, 1)
                        put(android.provider.Telephony.Sms.SEEN, 1)
                        put(android.provider.Telephony.Sms.TYPE, smsType)
                        val pStatus = when (c.getString(5)) {
                            "failed" -> android.provider.Telephony.Sms.STATUS_FAILED
                            "sent", "delivered" -> android.provider.Telephony.Sms.STATUS_COMPLETE
                            else -> 0
                        }
                        put(android.provider.Telephony.Sms.STATUS, pStatus)
                        val subId = c.getInt(6)
                        if (subId > 0) put(android.provider.Telephony.Sms.SUBSCRIPTION_ID, subId)
                    }
                    val sysId = resolver.insert(providerUri, cv)?.lastPathSegment?.toLongOrNull() ?: -1L
                    if (sysId > 0) {
                        live.add(sysId)
                        providerContent.putIfAbsent(providerSmsKey(address, date, smsType, body), sysId)
                        linked.add(localId to sysId)
                    }
                    // Written back in batches: one transaction per few hundred
                    // rather than one per row, because a 50k import otherwise
                    // spends most of its time committing.
                    if (linked.size >= MIRROR_FLUSH_EVERY) {
                        writeBackSysIds(linked)
                        linked.clear()
                    }
                }
            }
            writeBackSysIds(linked)
            Log.i("RepoMirror", "mirrored $attempted message(s) into the system SMS store")
        } catch (e: Exception) {
            Log.w("RepoMirror", "mirror failed: ${e.message}")
        }
    }

    /** Writes the new provider ids back so a later sync does not re-add the rows. */
    private fun writeBackSysIds(linked: List<Pair<Long, Long>>) {
        if (linked.isEmpty()) return
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            for ((localId, sysId) in linked) {
                database.execSQL(
                    "UPDATE messages SET sys_id=? WHERE id=?",
                    arrayOf(sysId.toString(), localId.toString())
                )
            }
            database.setTransactionSuccessful()
        } catch (e: SecurityException) {
            // Not the default SMS handler: writing to the provider is not
            // permitted, and the local history is unaffected either way.
            Log.w("RepoMirror", "mirror skipped (not the default SMS app): ${e.message}")
        } catch (e: Exception) {
            Log.w("RepoMirror", "mirror write-back failed: ${e.message}")
        } finally {
            database.endTransaction()
        }
    }

    companion object {
        /**
         * A provider wipe emits one notification per deleted row, so the resync
         * is debounced rather than run per notification.
         */
        const val PROVIDER_RESYNC_DEBOUNCE_MS = 2_000L

        /**
         * A single contact edit writes the name row and the phone row, each with
         * its own notification, so the refresh is debounced to run once.
         */
        const val CONTACT_REFRESH_DEBOUNCE_MS = 500L

        /** Provider ids written back per transaction while mirroring a backup. */
        const val MIRROR_FLUSH_EVERY = 500

        fun serializeReactions(r: Map<String, Int>): String =
            r.entries.filter { it.value > 0 }
                .joinToString(",") { "${it.key}:${it.value}" }

        fun parseReactions(s: String): Map<String, Int> =
            if (s.isBlank()) emptyMap()
            else s.split(',').mapNotNull {
                val parts = it.split(':')
                if (parts.size == 2) parts[0] to (parts[1].toIntOrNull() ?: 0) else null
            }.filter { it.second > 0 }.toMap()
    }
}

/**
 * The projection every channel decision reads (see
 * [Repository.conversationChannelTargetBlocking]). One definition so adding a
 * column cannot leave one caller behind.
 */
private const val CHANNEL_TARGET_SELECT =
    """SELECT c.id, c.address, c.name,
       COALESCE(p.display_destination, c.address), c.group_title,
       (SELECT count(*) FROM conversation_recipients r WHERE r.conversation_id=c.id)
       FROM conversations c
       LEFT JOIN participants p ON p.normalized_destination = c.address"""
