package com.anindra.messages.data

/**
 * Thread-safe LRU cache with a hard entry cap and an optional byte cap.
 *
 * Replaces the unbounded `ConcurrentHashMap`s that used to back the phone
 * caches: an entry stayed for the life of the process, so a long-running
 * process grew without limit. Eviction is least-recently-used first; a
 * single entry larger than [maxBytes] is not retained at all.
 */
class BoundedCache<K, V>(
    val maxEntries: Int,
    val maxBytes: Long = Long.MAX_VALUE,
    private val sizeOf: (K, V) -> Long = { _, _ -> 1L }
) {
    init {
        require(maxEntries >= 1) { "maxEntries must be >= 1" }
        require(maxBytes >= 1) { "maxBytes must be >= 1" }
    }

    private val entries = LinkedHashMap<K, V>(16, 0.75f, true)
    private var bytes: Long = 0L

    @Synchronized
    fun get(key: K): V? = entries[key]

    @Synchronized
    fun put(key: K, value: V) {
        val newBytes = sizeOf(key, value).coerceAtLeast(0L)
        if (newBytes > maxBytes) {
            entries.remove(key)?.let { bytes -= sizeOf(key, it).coerceAtLeast(0L) }
            return
        }
        entries.put(key, value)?.let { bytes -= sizeOf(key, it).coerceAtLeast(0L) }
        bytes += newBytes
        trimLocked()
    }

    @Synchronized
    fun remove(key: K) {
        entries.remove(key)?.let { bytes -= sizeOf(key, it).coerceAtLeast(0L) }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        bytes = 0L
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun byteSize(): Long = bytes

    @Synchronized
    fun contains(key: K): Boolean = entries.containsKey(key)

    private fun trimLocked() {
        val it = entries.entries.iterator()
        while (it.hasNext() && (entries.size > maxEntries || bytes > maxBytes)) {
            val eldest = it.next()
            bytes -= sizeOf(eldest.key, eldest.value).coerceAtLeast(0L)
            it.remove()
        }
    }
}
