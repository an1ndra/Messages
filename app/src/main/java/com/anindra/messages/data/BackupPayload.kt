package com.anindra.messages.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * The files and settings that live beside the message database in a backup.
 *
 * A backup is still a plain SQLite database (so the existing format detection,
 * PIN encryption and raw reversal all keep working), with two extra tables
 * inside the *snapshot* that carry what a copied database alone cannot:
 *
 *  - `_backup_files` holds the bytes of every attachment and avatar, keyed by
 *    the reference stored in the live database (`media_uri`, `group_avatar`
 *    path, or the owner avatar). Restore writes them into this app's storage
 *    and rewrites those references, which is what makes a backup portable to
 *    another phone or after a reinstall.
 *  - `_backup_meta` holds the user's app settings as JSON.
 *
 * The live database never has either table: they exist only in the backup
 * snapshot, and are dropped again after a direct restore.
 */
object BackupPayload {
    private const val TAG = "BackupPayload"

    const val FILES_TABLE = "_backup_files"
    const val META_TABLE = "_backup_meta"
    const val SETTINGS_PREFS = "messages_settings"
    private const val OWNER_PREFS = "messages_owner_avatar"
    private const val OWNER_KEY = "path"
    private const val OWNER_DIR = "owner"
    private const val OWNER_FILE = "avatar"
    private const val IMPORT_DIR = "mms-import"
    private const val AVATAR_DIR = "group-avatars"
    private const val META_SETTINGS = "settings"

    const val KIND_MESSAGE = "message"
    const val KIND_GROUP_AVATAR = "group_avatar"
    const val KIND_OWNER_AVATAR = "owner_avatar"

    /** Settings that belong to the device/install, not to the backup. */
    private val EXCLUDED_SETTINGS = setOf(
        // Backup destination/schedule/state: restoring an old folder URI or
        // schedule on another phone would point the next backup at nothing.
        "backup_tree_uri", "periodic_backup_enabled", "periodic_backup_interval",
        "last_backup_at", "last_backup_ok", "last_backup_detail",
        // One-time migration/detection markers from this install.
        "first_import_done", "participants_migrated", "alphanumeric_repair_done",
        "fabricated_address_repair_done", "group_thread_repair_done",
        "mojibake_repair_done", "euc_kr_repair_done", "cjk_repair_done",
        "cp1252_repair_done", "provider_mojibake_repair_done", "phone_region",
        // Device-bound security: restoring it from another phone could lock
        // this one behind a credential it does not have.
        "app_lock_enabled",
    )

    private val EXCLUDED_PREFIXES = listOf("chat_zoom_")

    /** Whether a `messages_settings` key belongs in a portable backup. */
    fun shouldBackupSetting(key: String): Boolean =
        key !in EXCLUDED_SETTINGS && EXCLUDED_PREFIXES.none { key.startsWith(it) }

    /** A filename that cannot escape its directory and is safe on every FS. */
    fun safeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_')
        return base.ifBlank { "file" }.take(80)
    }

    private fun shortHash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    private fun shortHashBytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .take(8).joinToString("") { "%02x".format(it) }

    /** One stored file found in a backup. */
    data class StoredFile(val ref: String, val kind: String, val name: String, val bytes: ByteArray)

    /**
     * Maps an old reference to the location it has on this device after the
     * payload was extracted. Empty for a legacy backup that carried no files.
     */
    class Prepared internal constructor(
        val mediaUris: Map<String, String>,
        val avatarPaths: Map<String, String>,
        internal val ownerBytes: ByteArray?,
        internal val settingsJson: String?,
        val filesRestored: Int,
    )

    /** Adds the attachment/avatar/settings payload to a DB snapshot. */
    fun capture(context: Context, snapshot: File): Int {
        var totalFiles = 0
        val db = SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READWRITE)
        db.use { database ->
            // The snapshot is opened read-write to add the payload tables; put
            // it in rollback-journal mode so the extra rows live in the copied
            // file itself, not in a sidecar -wal the caller would not carry.
            runCatching { database.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() } }
            // One transaction for all the BLOB inserts: 1200 individual
            // auto-commits would fsync the snapshot once per attachment.
            database.beginTransaction()
            try {
            database.execSQL("DROP TABLE IF EXISTS $FILES_TABLE")
            database.execSQL("DROP TABLE IF EXISTS $META_TABLE")
            database.execSQL(
                """CREATE TABLE $FILES_TABLE(
                    ref TEXT PRIMARY KEY,
                    kind TEXT NOT NULL,
                    name TEXT NOT NULL,
                    bytes BLOB NOT NULL)"""
            )
            database.execSQL(
                """CREATE TABLE $META_TABLE(
                    key TEXT PRIMARY KEY,
                    value TEXT NOT NULL)"""
            )

            var files = 0
            fun store(kind: String, ref: String, bytes: ByteArray, name: String) {
                if (bytes.isEmpty()) return
                val cv = ContentValues().apply {
                    put("ref", ref)
                    put("kind", kind)
                    put("name", name)
                    put("bytes", bytes)
                }
                if (database.insertWithOnConflict(FILES_TABLE, null, cv, SQLiteDatabase.CONFLICT_IGNORE) > 0) {
                    files++
                }
            }

            // Every attachment referenced by any message, including trashed ones.
            val refs = LinkedHashSet<String>()
            database.rawQuery(
                "SELECT DISTINCT media_uri FROM messages WHERE media_uri IS NOT NULL AND media_uri != ''", null
            ).use { c ->
                while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { refs += it }
            }
            for (ref in refs) {
                val bytes = readBytes(context, ref)
                if (bytes == null) {
                    Log.w(TAG, "could not read attachment during backup: $ref")
                    continue
                }
                store(KIND_MESSAGE, ref, bytes, safeFileName(ref))
            }

            // Group avatars are stored as absolute paths inside this install.
            val avatarPaths = LinkedHashSet<String>()
            database.rawQuery(
                "SELECT DISTINCT group_avatar FROM conversations WHERE group_avatar IS NOT NULL AND group_avatar != ''", null
            ).use { c ->
                while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { avatarPaths += it }
            }
            for (path in avatarPaths) {
                val bytes = runCatching { File(path).takeIf { it.isFile }?.readBytes() }.getOrNull()
                if (bytes == null) {
                    Log.w(TAG, "could not read group avatar during backup: $path")
                    continue
                }
                store(KIND_GROUP_AVATAR, path, bytes, safeFileName(path))
            }

            // The owner's picked profile picture, plus its preferences path.
            val ownerPrefs = context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
            val ownerPath = ownerPrefs.getString(OWNER_KEY, null).orEmpty()
            if (ownerPath.isNotBlank()) {
                val bytes = runCatching { File(ownerPath).takeIf { it.isFile }?.readBytes() }.getOrNull()
                if (bytes != null) {
                    store(KIND_OWNER_AVATAR, "owner", bytes, safeFileName(File(ownerPath).name))
                }
            }

            // Portable app settings (not backup transport/state).
            val settings = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
            val json = encodeSettings(settings.all)
            database.insertWithOnConflict(
                META_TABLE, null,
                ContentValues().apply { put("key", META_SETTINGS); put("value", json) },
                SQLiteDatabase.CONFLICT_REPLACE
            )
            totalFiles = files
            database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
        return totalFiles
    }

    /** Reads bytes behind a stored media reference or avatar path. */
    private fun readBytes(context: Context, ref: String): ByteArray? = runCatching {
        when {
            ref.startsWith("content://") -> {
                context.contentResolver.openInputStream(Uri.parse(ref))?.use { it.readBytes() }
            }
            ref.startsWith("file://") -> {
                Uri.parse(ref).path?.let { File(it).takeIf { f -> f.isFile }?.readBytes() }
            }
            else -> File(ref).takeIf { it.isFile }?.readBytes()
        }
    }.getOrNull() ?: runCatching {
        // Older imports stored a content://.../fileprovider/mms/<name> URI while
        // the FileProvider exposes the directory as mms-import; the file itself
        // is still on disk. Recover its bytes and let restore repair the URI.
        if (ref.contains(".fileprovider/mms/")) {
            val name = ref.substringAfterLast('/')
            File(File(context.filesDir, IMPORT_DIR), name).takeIf { it.isFile }?.readBytes()
        } else null
    }.getOrNull()

    /**
     * Extracts the payload from [backupDb] beside the live database into new
     * files this install owns. Existing live files are never overwritten, so a
     * failed import leaves nothing destroyed.
     */
    fun prepare(context: Context, backupDb: File): Prepared {
        val media = LinkedHashMap<String, String>()
        val avatars = LinkedHashMap<String, String>()
        var ownerBytes: ByteArray? = null
        var settingsJson: String? = null
        var restored = 0

        if (!backupHasTable(backupDb, FILES_TABLE)) {
            // A backup made before this payload existed: nothing to extract.
            if (backupHasTable(backupDb, META_TABLE)) {
                SQLiteDatabase.openDatabase(backupDb.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    settingsJson = readMeta(db, META_SETTINGS)
                }
            }
            return Prepared(media, avatars, null, settingsJson, 0)
        }

        SQLiteDatabase.openDatabase(backupDb.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            // Do not SELECT the BLOB column itself: Android's CursorWindow is
            // ~2MB and a single photo/video row over that throws
            // SQLiteBlobTooBigException. Read row metadata, then stream each
            // blob in bounded substr() chunks straight to its file.
            db.rawQuery("SELECT ref, kind, name, length(bytes) FROM $FILES_TABLE", null).use { c ->
                while (c.moveToNext()) {
                    val ref = c.getString(0) ?: continue
                    val kind = c.getString(1) ?: continue
                    val name = c.getString(2) ?: "file"
                    val size = c.getLong(3)
                    if (size <= 0L) continue
                    when (kind) {
                        KIND_MESSAGE -> {
                            val target = extractBlob(
                                db, context, IMPORT_DIR, ref, name, size
                            )
                            if (target != null) {
                                media[ref] = fileProviderUri(context, target)
                                restored++
                            }
                        }
                        KIND_GROUP_AVATAR -> {
                            val target = extractBlob(
                                db, context, AVATAR_DIR, ref, name, size
                            )
                            if (target != null) {
                                avatars[ref] = target.absolutePath
                                restored++
                            }
                        }
                        KIND_OWNER_AVATAR -> ownerBytes = readBlobBytes(db, ref, size)
                    }
                }
            }
            settingsJson = readMeta(db, META_SETTINGS)
        }
        return Prepared(media, avatars, ownerBytes, settingsJson, restored)
    }

    private fun readMeta(db: SQLiteDatabase, key: String): String? = runCatching {
        db.rawQuery("SELECT value FROM $META_TABLE WHERE key=?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private const val BLOB_CHUNK_BYTES = 256 * 1024

    /** One bounded slice of a stored blob; keeps every CursorWindow row small. */
    private fun readBlobChunk(db: SQLiteDatabase, ref: String, offset: Long, size: Long): ByteArray? {
        val take = minOf(BLOB_CHUNK_BYTES.toLong(), size - offset).toInt()
        if (take <= 0) return ByteArray(0)
        return db.rawQuery(
            "SELECT substr(bytes,?,?) FROM $FILES_TABLE WHERE ref=?",
            arrayOf((offset + 1).toString(), take.toString(), ref)
        ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
    }

    private fun readBlobBytes(db: SQLiteDatabase, ref: String, size: Long): ByteArray? = runCatching {
        val out = java.io.ByteArrayOutputStream(size.coerceAtMost(16L * 1024 * 1024).toInt())
        var offset = 0L
        while (offset < size) {
            val chunk = readBlobChunk(db, ref, offset, size) ?: return null
            if (chunk.isEmpty()) return null
            out.write(chunk)
            offset += chunk.size
        }
        out.toByteArray()
    }.getOrNull()

    /**
     * Streams one stored blob into a restored file and names it by reference +
     * content hash. Content in the name stops a second backup reusing the same
     * reference string from overwriting an earlier message's restored picture.
     */
    private fun extractBlob(
        db: SQLiteDatabase,
        context: Context,
        dirName: String,
        ref: String,
        name: String,
        size: Long
    ): File? {
        val dir = File(context.filesDir, dirName).apply { mkdirs() }
        val tmp = File.createTempFile("restore-", ".tmp", dir)
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            var offset = 0L
            tmp.outputStream().use { out ->
                while (offset < size) {
                    val chunk = readBlobChunk(db, ref, offset, size)
                        ?: throw java.io.IOException("stored blob $ref truncated at $offset/$size")
                    if (chunk.isEmpty()) throw java.io.IOException("empty chunk for $ref")
                    out.write(chunk)
                    digest.update(chunk)
                    offset += chunk.size
                }
            }
            val contentTag = digest.digest().take(8).joinToString("") { "%02x".format(it) }
            val target = File(
                dir,
                safeFileName("restored_${shortHash(ref)}_${contentTag}_$name")
            )
            if (target.isFile && target.length() == size) {
                tmp.delete()
                target
            } else {
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target
            }
        } catch (t: Throwable) {
            tmp.delete()
            Log.w(TAG, "could not write restored file for $ref", t)
            null
        }
    }

    private fun fileProviderUri(context: Context, file: File): String =
        runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        }.getOrElse {
            // FileProvider refuses a path outside its declared roots; keep a
            // readable file URI rather than a reference that resolves to nothing.
            Uri.fromFile(file).toString()
        }

    /**
     * Applies the restored settings and owner avatar after the database import
     * has succeeded. [replace] overwrites the live values; merge only fills keys
     * this device does not already have, so a merge never discards a setting
     * changed after the backup was taken.
     */
    fun apply(context: Context, prepared: Prepared, replace: Boolean) {
        applySettings(context, prepared.settingsJson, replace)
        val owner = prepared.ownerBytes
        if (owner != null && owner.isNotEmpty()) {
            val prefs = context.getSharedPreferences(OWNER_PREFS, Context.MODE_PRIVATE)
            val existing = prefs.getString(OWNER_KEY, null)
            val currentExists = existing != null && runCatching { File(existing).isFile }.getOrDefault(false)
            if (replace || !currentExists) {
                val target = File(File(context.filesDir, OWNER_DIR).apply { mkdirs() }, OWNER_FILE)
                val written = runCatching { target.writeBytes(owner); true }.getOrDefault(false)
                if (written) {
                    prefs.edit().putString(OWNER_KEY, target.absolutePath).apply()
                }
            }
        }
        OwnerAvatarStore.forContext(context).refresh()
        SettingsRefresh.of(context)
    }

    private fun applySettings(context: Context, json: String?, replace: Boolean) {
        if (json.isNullOrBlank()) return
        val incoming = runCatching { decodeSettings(json) }.getOrNull() ?: return
        val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        for ((key, value) in incoming) {
            if (!shouldBackupSetting(key)) continue
            if (!replace && prefs.contains(key)) continue
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.mapNotNull { it as? String }.toSet())
            }
        }
        editor.apply()
    }

    /** Replaces references in a directly swapped database with restored ones. */
    fun rewriteSwappedDatabase(db: SQLiteDatabase, prepared: Prepared) {
        if (prepared.mediaUris.isEmpty() && prepared.avatarPaths.isEmpty()) return
        db.beginTransaction()
        try {
            if (prepared.mediaUris.isNotEmpty()) {
                val updates = ArrayList<Pair<Long, String>>()
                db.rawQuery(
                    "SELECT id, media_uri FROM messages WHERE media_uri IS NOT NULL AND media_uri != ''",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val newUri = prepared.mediaUris[c.getString(1)] ?: continue
                        updates += c.getLong(0) to newUri
                    }
                }
                for ((id, newUri) in updates) {
                    db.execSQL(
                        "UPDATE messages SET media_uri=? WHERE id=?",
                        arrayOf<Any?>(newUri, id)
                    )
                }
            }
            if (prepared.avatarPaths.isNotEmpty()) {
                val updates = ArrayList<Pair<Long, String>>()
                db.rawQuery(
                    "SELECT id, group_avatar FROM conversations WHERE group_avatar IS NOT NULL AND group_avatar != ''",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val newPath = prepared.avatarPaths[c.getString(1)] ?: continue
                        updates += c.getLong(0) to newPath
                    }
                }
                for ((id, newPath) in updates) {
                    db.execSQL(
                        "UPDATE conversations SET group_avatar=? WHERE id=?",
                        arrayOf<Any?>(newPath, id)
                    )
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Drops the transport-only payload tables from the live database. */
    fun dropPayloadTables(db: SQLiteDatabase) {
        // Both drops in one transaction so the completion marker (these tables
        // still existing) disappears atomically; a kill during VACUUM afterwards
        // leaves a complete database, only without page compaction.
        var dropped = false
        db.beginTransaction()
        try {
            if (runCatching { db.execSQL("DROP TABLE IF EXISTS $FILES_TABLE") }.isSuccess) dropped = true
            if (runCatching { db.execSQL("DROP TABLE IF EXISTS $META_TABLE") }.isSuccess) dropped = true
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (dropped) runCatching { db.execSQL("VACUUM") }
    }

    /** True when a direct-swap restore reached the live DB but did not finish. */
    fun hasPayloadTables(dbFile: File): Boolean = runCatching {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name IN (?,?)",
                arrayOf(FILES_TABLE, META_TABLE)
            ).use { it.moveToFirst() }
        }
    }.getOrDefault(false)

    /**
     * Finishes a direct-swap restore interrupted after the file rename.
     *
     * Called at startup before the app opens its database. Every step is
     * idempotent; the payload tables are the marker, and are dropped last.
     */
    fun finishInterruptedRestore(context: Context, dbFile: File): Boolean {
        if (!hasPayloadTables(dbFile)) return false
        val prepared = prepare(context, dbFile)
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            rewriteSwappedDatabase(db, prepared)
            db.execSQL("UPDATE conversations SET deleted_at=0,archived=0 WHERE deleted_at>0")
            db.execSQL("UPDATE messages SET deleted_at=0")
            apply(context, prepared, replace = true)
            dropPayloadTables(db)
        } finally {
            db.close()
        }
        return true
    }

    private fun backupHasTable(dbFile: File, name: String): Boolean = runCatching {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)
            ).use { it.moveToFirst() }
        }
    }.getOrDefault(false)

    // ---- settings JSON (pure, so it can be tested without Android) ----

    fun encodeSettings(values: Map<String, Any?>): String {
        val out = JSONObject()
        for ((key, value) in values) {
            if (!shouldBackupSetting(key)) continue
            val entry = JSONObject()
            when (value) {
                is String -> { entry.put("t", "s"); entry.put("v", value) }
                is Boolean -> { entry.put("t", "b"); entry.put("v", value) }
                is Int -> { entry.put("t", "i"); entry.put("v", value) }
                is Long -> { entry.put("t", "l"); entry.put("v", value) }
                is Float -> { entry.put("t", "f"); entry.put("v", value.toDouble()) }
                is Set<*> -> {
                    entry.put("t", "set")
                    val arr = JSONArray()
                    value.forEach { if (it is String) arr.put(it) }
                    entry.put("v", arr)
                }
                else -> continue
            }
            out.put(key, entry)
        }
        return out.toString()
    }

    fun decodeSettings(json: String): Map<String, Any?> {
        val obj = JSONObject(json)
        val out = LinkedHashMap<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val entry = obj.optJSONObject(key) ?: continue
            val value: Any? = when (entry.optString("t")) {
                "s" -> entry.optString("v")
                "b" -> entry.optBoolean("v")
                "i" -> entry.optInt("v")
                "l" -> entry.optLong("v")
                "f" -> entry.optDouble("v").toFloat()
                "set" -> {
                    val arr = entry.optJSONArray("v") ?: JSONArray()
                    val set = LinkedHashSet<String>()
                    for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotEmpty() }?.let { set.add(it) }
                    set
                }
                else -> continue
            }
            out[key] = value
        }
        return out
    }
}

/** Calls `SettingsStore.refresh()` without coupling the data layer to a store instance. */
internal object SettingsRefresh {
    fun of(context: Context) {
        runCatching {
            (context.applicationContext as com.anindra.messages.MessagesApplication).repository.settings.refresh()
        }
    }
}
