package com.anindra.messages.data

/**
 * TTL cache for phone-number to contact-name lookups.
 *
 * Every name hit goes through the phone_lookup provider, so the conversation
 * list cannot query per row. Entries therefore expire, and [invalidate] drops
 * them the moment the Contacts provider reports a change, which is what lets a
 * renamed, added or deleted contact reach the list without waiting for the next
 * app resume.
 *
 * Bounded ([maxEntries], eldest evicted) and the provider [resolve] runs
 * outside the lock, so one slow lookup no longer blocks every other row.
 */
class ContactNameCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private data class Entry(val name: String?, val at: Long)

    private val entries = LinkedHashMap<String, Entry>()
    private val lock = Any()

    // Bumped by invalidate() so a resolve that started before the drop cannot
    // resurrect the entry it was replacing.
    private var generation = 0

    /** The cached name for [address], or a fresh [resolve] when absent/expired. */
    fun getOrResolve(address: String, resolve: (String) -> String?): String? {
        val gen: Int
        synchronized(lock) {
            val now = clock()
            entries[address]?.let { if (now - it.at < ttlMs) return it.name }
            gen = generation
        }
        // resolve() queries the Contacts provider, so it runs unlocked: holding
        // the monitor across it let a background batch starve the main thread
        // into an ANR (#640).
        val name = resolve(address)
        synchronized(lock) {
            if (generation == gen) {
                entries[address] = Entry(name, clock())
                while (entries.size > maxEntries) {
                    val eldest = entries.keys.iterator().next()
                    entries.remove(eldest)
                }
            }
        }
        return name
    }

    /** Forgets every entry, so the next lookup re-reads the provider. */
    fun invalidate() {
        synchronized(lock) {
            generation++
            entries.clear()
        }
    }

    /** Live entry count, for tests and Diagnostics. */
    fun size(): Int = synchronized(lock) { entries.size }

    companion object {
        /** How long a resolved name is trusted before it is re-read. */
        const val DEFAULT_TTL_MS = 5 * 60 * 1000L

        /** Hard cap; far above any one screen's working set of addresses. */
        const val DEFAULT_MAX_ENTRIES = 1024
    }
}
