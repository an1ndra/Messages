package com.anindra.messages.data

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * The picture the user picked for their own avatar.
 *
 * The avatar in the top bar used to be the device profile photo or a silhouette,
 * with nothing inside the app to change either. A picked photo is copied into
 * the app's own files rather than remembered as a content URI: the photo picker
 * grants one read, so a stored URI stops opening after the process dies and the
 * avatar silently falls back to the silhouette.
 *
 * [resolve] holds the whole precedence in one place — the picked photo, then the
 * device profile photo, then the silhouette — so the avatar and its tests agree
 * on what is drawn without a screen in the way.
 */
class OwnerAvatarStore(
    private val dir: File,
    private val read: () -> String?,
    private val write: (String?) -> Unit,
) {

    /**
     * Bumped whenever the picked photo changes. `OwnerAvatar` reads it in
     * composition, so the top bar repaints on a pick without waiting for the
     * next launch — the same trick [ContactPhotoStore] uses for contact edits.
     */
    private val _revision = androidx.compose.runtime.mutableStateOf(0)
    val revision: Int get() = _revision.value

    private fun changed() {
        _revision.value += 1
    }

    /** Re-reads the stored picture after a restore changed the prefs/file. */
    fun refresh() {
        changed()
    }

    /** The stored photo, or null when the user never picked one (or it is gone). */
    fun custom(): String? {
        val path = read()?.takeIf { it.isNotBlank() } ?: return null
        if (!isOwnFile(path)) {
            // A path from anywhere else would let the avatar read outside the
            // app's storage; forget it rather than honour it.
            write(null)
            return null
        }
        return path
    }

    /**
     * Writes [bytes] as the avatar and returns its path, or null when nothing
     * could be written — the sheet then leaves the avatar alone rather than
     * showing an empty circle.
     */
    fun put(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return null
        val target = File(dir, FILE)
        runCatching {
            dir.mkdirs()
            target.writeBytes(bytes)
        }.onFailure { return null }
        write(target.absolutePath)
        changed()
        return target.absolutePath
    }

    /** Reads [source] through [open] and stores it; null when it cannot be read. */
    fun set(source: Uri, open: (Uri) -> java.io.InputStream?): String? {
        val bytes = runCatching { open(source)?.use { it.readBytes() } }.getOrNull()
            ?: return null
        return put(bytes)
    }

    /** Forgets the picked photo; the device profile photo takes over again. */
    fun clear() {
        runCatching { File(dir, FILE).delete() }
        read()?.takeIf { isOwnFile(it) }?.let { runCatching { File(it).delete() } }
        write(null)
        changed()
    }

    fun isOwnFile(path: String): Boolean = runCatching {
        File(path).canonicalFile.parentFile == dir.canonicalFile
    }.getOrDefault(false)

    companion object {
        /** One name, so a second pick replaces the first instead of piling up. */
        const val FILE = "avatar"
        private const val PREFS = "messages_owner_avatar"
        private const val KEY = "path"

        @Volatile
        private var instance: OwnerAvatarStore? = null

        /** One per process, so the sheet and the avatar read the same value. */
        fun forContext(context: Context): OwnerAvatarStore {
            instance?.let { return it }
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return synchronized(this) {
                instance ?: OwnerAvatarStore(
                    dir = File(app.filesDir, "owner"),
                    read = { prefs.getString(KEY, null) },
                    write = { path ->
                        prefs.edit().apply {
                            if (path == null) remove(KEY) else putString(KEY, path)
                        }.apply()
                    },
                ).also { instance = it }
            }
        }

        /**
         * What the avatar draws: the picked photo, else the device profile
         * photo, else null for the silhouette.
         */
        fun resolve(custom: String?, deviceProfile: String?): String? =
            custom?.takeIf { it.isNotBlank() } ?: deviceProfile?.takeIf { it.isNotBlank() }
    }
}
