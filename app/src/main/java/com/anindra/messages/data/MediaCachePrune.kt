package com.anindra.messages.data

import java.io.File

/**
 * Prunes a cache directory's files: old ones first, then oldest-first until
 * the total is under a byte cap.
 *
 * The MMS staging file is the motivating case — the platform writes a
 * downloaded PDU into it from another process, and a process death between
 * the write and the read-back leaves the file behind forever. Nothing in the
 * app owned deleting those orphans: each one was released only by the exact
 * path that created it, so a build that crashed mid-download accumulated
 * them for the life of the install.
 *
 * The planner ([staleNames]) is pure — names, ages and sizes in, names to
 * delete out — so the keep/age/total rules are pinned by unit tests against
 * synthetic entries. [prune] is the thin file-system shell around it.
 */
object MediaCachePrune {

    /** One file as the planner sees it; [lastModified] is epoch millis. */
    data class Entry(
        val name: String,
        val lastModified: Long,
        val sizeBytes: Long,
    )

    /**
     * Names to delete from [entries]:
     *
     * 1. everything not in [keepNames] and older than [maxAgeMs] at [now];
     * 2. then, if what remains still exceeds [maxTotalBytes], the oldest
     *     unkept entries until the total fits — kept names are never deleted,
     *     however old or large, because a caller keeping a name is saying a
     *     transfer may still be using that file.
     *
     * A non-positive [maxAgeMs] disables the age pass and a non-positive
     * [maxTotalBytes] disables the size pass; either alone still prunes.
     */
    fun staleNames(
        entries: List<Entry>,
        keepNames: Set<String>,
        now: Long,
        maxAgeMs: Long,
        maxTotalBytes: Long,
    ): Set<String> {
        val stale = linkedSetOf<String>()
        if (maxAgeMs > 0L) {
            for (entry in entries) {
                if (entry.name !in keepNames && now - entry.lastModified > maxAgeMs) {
                    stale += entry.name
                }
            }
        }
        if (maxTotalBytes > 0L) {
            var total = entries.filter { it.name !in stale }.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            if (total > maxTotalBytes) {
                val evictable = entries
                    .filter { it.name !in keepNames && it.name !in stale }
                    .sortedBy { it.lastModified }
                for (entry in evictable) {
                    if (total <= maxTotalBytes) break
                    stale += entry.name
                    total -= entry.sizeBytes.coerceAtLeast(0L)
                }
            }
        }
        return stale
    }

    /**
     * Deletes the stale files in [dir] among those matching [nameFilter] and
     * returns how many were removed. Names in [keepNames] are never touched.
     * A missing or unreadable directory prunes nothing.
     */
    fun prune(
        dir: File,
        nameFilter: (String) -> Boolean,
        keepNames: Set<String> = emptySet(),
        now: Long = System.currentTimeMillis(),
        maxAgeMs: Long,
        maxTotalBytes: Long,
    ): Int {
        val files = dir.listFiles()?.filter { it.isFile && nameFilter(it.name) } ?: return 0
        if (files.isEmpty()) return 0
        val stale = staleNames(
            entries = files.map { Entry(it.name, it.lastModified(), it.length()) },
            keepNames = keepNames,
            now = now,
            maxAgeMs = maxAgeMs,
            maxTotalBytes = maxTotalBytes,
        )
        var removed = 0
        for (file in files) {
            if (file.name in stale && runCatching { file.delete() }.getOrDefault(false)) {
                removed++
            }
        }
        return removed
    }
}
