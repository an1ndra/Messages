package com.anindra.messages.data

import android.content.Context
import java.io.File

/**
 * The contact photo URI resolved for a number, kept across process starts.
 *
 * Resolving one avatar costs a Contacts `phone_lookup` query, and the
 * conversation list runs that query per visible row. On a phone the app is
 * killed often, so an in-memory cache only helped within one process and every
 * cold start showed the silhouettes while the provider answered. Persisting the
 * URI lets Coil start the image request on the first frame instead.
 *
 * The value carries the contacts provider's `photo_id` and the time it was
 * written: `uri|photoId|at`. [invalidate] drops everything when Contacts
 * reports a change, and [TTL_MS] refreshes entries written before a change the
 * app never saw.
 */
object ContactPhotoStore {

    private const val PREFS = "messages_contact_photos"
    private const val TTL_MS = 6 * 60 * 60 * 1000L

    private val memory = HashMap<String, String>()

    /**
     * Bumped by [invalidate]. `PersonAvatar` reads it in composition, so a
     * contact edit repaints the avatars already on screen instead of waiting
     * for the next scroll or restart.
     */
    private val _revision = androidx.compose.runtime.mutableStateOf(0)
    val revision: Int get() = _revision.value

    @Synchronized
    fun get(context: Context, address: String): String? {
        val cached = memory[address]
        if (cached != null) {
            if (fresh(cached)) return cached
            memory.remove(address)
        }
        val stored = prefs(context).getString(address, null) ?: return null
        if (!fresh(stored)) {
            prefs(context).edit().remove(address).apply()
            return null
        }
        memory[address] = stored
        return stored
    }

    @Synchronized
    fun put(context: Context, address: String, value: String?) {
        val encoded = value ?: ""
        val existing = memory[address] ?: prefs(context).getString(address, null)
        if (existing != null && samePhoto(existing, encoded)) {
            memory[address] = existing
            return
        }
        memory[address] = encoded
        prefs(context).edit().putString(address, encoded).apply()
    }

    /**
     * One write for a whole list of conversations, so a batch resolve bumps the
     * revision once instead of once per address. Entries whose URI and photo id
     * did not change keep their old value: a timestamp bump alone used to bump
     * the revision and reload every avatar on screen.
     */
    @Synchronized
    fun putAll(context: Context, values: Map<String, String>) {
        if (values.isEmpty()) return
        val changed = LinkedHashMap<String, String>()
        val prefs = prefs(context)
        for ((address, value) in values) {
            val existing = memory[address] ?: prefs.getString(address, null)
            if (existing != null && samePhoto(existing, value)) continue
            changed[address] = value
        }
        if (changed.isEmpty()) return
        memory.putAll(changed)
        prefs.edit().apply {
            changed.forEach { (address, value) -> putString(address, value) }
        }.apply()
        _revision.value++
    }

    /**
     * Forgets every resolved URI but keeps the thumbnail files: a resume forces
     * a fresh lookup (so an edit made while the app was closed is picked up)
     * while an unchanged photo is still served from disk. The revision makes
     * the avatars re-resolve without flashing the silhouette.
     */
    @Synchronized
    fun expire(context: Context) {
        memory.clear()
        prefs(context).edit().clear().apply()
        _revision.value++
    }

    /** Drops the URIs and their downloaded thumbnails (Contacts changed). */
    @Synchronized
    fun invalidate(context: Context) {
        expire(context)
        File(context.cacheDir, "image_source")
            .listFiles { file -> file.name.startsWith("contact_") }
            ?.forEach { it.delete() }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun fresh(value: String): Boolean {
        val at = value.substringAfterLast('|', "").toLongOrNull() ?: return false
        return System.currentTimeMillis() - at < TTL_MS
    }

    /** `uri|photoId|now`, or `|now` when the contact has no photo. */
    fun encode(uri: String?, photoId: Long?, now: Long): String =
        listOf(uri ?: "", photoId?.toString() ?: "", now.toString()).joinToString("|")

    fun uriOf(value: String?): String? =
        value?.substringBefore('|')?.takeIf { it.isNotBlank() }

    fun versionOf(value: String?): String? {
        val parts = value?.split('|') ?: return null
        return parts.getOrNull(1)?.takeIf { it.isNotBlank() }
    }

    /** True when two persisted entries describe the same picture (ignoring `at`). */
    internal fun samePhoto(a: String, b: String): Boolean =
        uriOf(a) == uriOf(b) && versionOf(a) == versionOf(b)
}
