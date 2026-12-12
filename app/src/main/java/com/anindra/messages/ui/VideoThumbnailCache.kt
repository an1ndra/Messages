package com.anindra.messages.ui

import android.content.Context
import androidx.compose.ui.graphics.ImageBitmap

/**
 * A bounded access-order cache: [get] refreshes a key's recency, [put] evicts
 * the least-recently-used entry once [maxEntries] is exceeded.
 *
 * Written out instead of `android.util.LruCache` so the eviction rules are
 * the same under plain unit tests (where the platform cache is a stub) as on
 * a device, and so the dozen-odd thumbnails a chat actually shows are the
 * ones kept.
 */
internal class ThumbnailLruCache<V>(private val maxEntries: Int) {
    private val entries = object : LinkedHashMap<String, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: String): V? = entries[key]

    @Synchronized
    fun put(key: String, value: V) {
        entries[key] = value
    }

    @Synchronized
    fun clear() = entries.clear()

    @Synchronized
    fun size(): Int = entries.size

    /** Keys oldest-first; diagnostics and tests only. */
    @Synchronized
    fun keysOldestFirst(): List<String> = entries.keys.toList()
}

/**
 * Decoded first frames of MMS clips, kept across recompositions.
 *
 * The old [VideoThumbnail.frame] decoded through `MediaMetadataRetriever` on
 * every call: a chat with a dozen clips re-decoded a dozen frames on every
 * recomposition that re-entered the bubble, and a scrolling list paid it per
 * pass. The cache holds the last [MAX_ENTRIES] frames by part URI — a chat's
 * worth — keyed by the URI itself, so a part the provider replaced under the
 * same URI (it does not; part ids are never reused) could not serve a stale
 * frame. Decode happens under the cache lock so two compositions racing on
 * the same clip decode it once, not twice.
 */
internal object VideoThumbnailCache {
    const val MAX_ENTRIES = 24

    private val frames = ThumbnailLruCache<ImageBitmap>(MAX_ENTRIES)

    fun frame(context: Context, uri: String): ImageBitmap? = synchronized(frames) {
        frames.get(uri) ?: VideoThumbnail.decode(context, uri)?.also { frames.put(uri, it) }
    }

    /** Drops every cached frame; a part deleted outside the app must not linger. */
    fun invalidateAll() = frames.clear()

    fun cachedCount(): Int = frames.size()
}
