package com.anindra.messages.data

import com.anindra.messages.i18n.LocaleCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** L5: every in-process cache must be bounded and evict least-recently-used. */
class Lane5BoundedCacheTest {

    @Test
    fun entryCapEvictsTheEldest() {
        val cache = BoundedCache<String, Int>(maxEntries = 3)
        cache.put("a", 1); cache.put("b", 2); cache.put("c", 3); cache.put("d", 4)
        assertEquals(3, cache.size())
        assertNull(cache.get("a"))
        assertEquals(4, cache.get("d"))
    }

    @Test
    fun aGetPromotesSoHotEntriesSurvive() {
        val cache = BoundedCache<String, Int>(maxEntries = 3)
        cache.put("a", 1); cache.put("b", 2); cache.put("c", 3)
        cache.get("a")
        cache.put("d", 4)
        assertNull("b was least recently used", cache.get("b"))
        assertEquals(1, cache.get("a"))
    }

    @Test
    fun byteCapEvictsUntilTheBudgetFitsAndDropsOversizeEntries() {
        val cache = BoundedCache<String, String>(
            maxEntries = 100, maxBytes = 10L,
            sizeOf = { _, v -> v.length.toLong() }
        )
        cache.put("a", "12345"); cache.put("b", "12345")
        assertEquals(10L, cache.byteSize())
        cache.put("c", "12345")
        assertEquals(10L, cache.byteSize())
        assertNull(cache.get("a"))
        cache.put("huge", "x".repeat(11))
        assertNull("an entry bigger than the whole budget is not retained", cache.get("huge"))
        assertTrue(cache.byteSize() <= 10L)
    }

    @Test
    fun replacingAKeyDoesNotGrowTheCache() {
        val cache = BoundedCache<String, Int>(maxEntries = 2)
        cache.put("a", 1); cache.put("a", 2)
        assertEquals(1, cache.size())
        assertEquals(2, cache.get("a"))
        assertEquals(1L, cache.byteSize())
    }

    @Test
    fun contactNameCacheIsBounded() {
        val cache = ContactNameCache(ttlMs = 60_000L, clock = { 0L }, maxEntries = 3)
        for (i in 0 until 10) cache.getOrResolve("addr$i") { "name$i" }
        assertEquals(3, cache.size())
        assertTrue(cache.size() <= ContactNameCache.DEFAULT_MAX_ENTRIES)
    }

    @Test
    fun phoneNumberCachesReportBoundedCounts() {
        PhoneNumberUtils.toE164("+15551234567", "US")
        PhoneNumberUtils.displayFor("+15551234567", "US")
        val counts = PhoneNumberUtils.cacheEntryCounts()
        assertEquals(PhoneNumberUtils.MAX_E164_ENTRIES, 2048)
        for ((name, count) in counts) {
            assertTrue("$name=$count exceeds its cap", count <= 2048)
        }
        assertTrue("e164 cache holds the parsed number", counts.getValue("e164") >= 1)
    }

    @Test
    fun phoneNumberUtilsCompilesNoRegexPerCall() {
        val src = File(
            LocaleCatalog.repoRoot(),
            "app/src/main/java/com/anindra/messages/data/PhoneNumberUtils.kt"
        ).readText()
        assertTrue(src.contains("cleanedDigitsPlus"))
        assertTrue(
            "a Regex must not be constructed inside a call",
            !Regex("""replace\(Regex\(""").containsMatchIn(src)
        )
        assertTrue(src.contains("BoundedCache<String, String>(MAX_E164_ENTRIES)"))
    }

    @Test
    fun contactIndexBucketsByTrailingDigits() {
        fun entry(number: String, id: String) = ContactLookup.IndexEntry(
            number = number,
            digits = ContactLookup.digitsOnly(number),
            name = null, id = id, photoUri = null, photoId = null
        )
        val entries = listOf(
            entry("+46701234567", "1"),
            entry("0701234567", "1"),
            entry("+15551234567", "2")
        )
        val buckets = ContactLookup.bucketByTail(entries)
        // tailKey is the last MIN_MATCH_DIGITS (7) digits - the same key
        // match() looks up - and all three spellings share 1234567.
        assertEquals(3, buckets["1234567"]?.size)
        assertEquals("1234567", ContactLookup.tailKey("46701234567"))
        assertTrue(ContactLookup.MAX_INDEX_ENTRIES in 512..65536)
    }

    @Test
    fun trailingDigitsMatchesTheOldFilterSemantics() {
        assertEquals("1234567", ContactLookup.trailingDigits("+1 (555) 123-4567"))
        assertEquals("12", ContactLookup.trailingDigits("a1b2"))
        assertEquals("", ContactLookup.trailingDigits("no digits"))
        assertTrue(ContactLookup.compareDigits("+46701234567", "0701234567"))
        assertTrue("short codes never match", !ContactLookup.compareDigits("112", "112"))
    }
}
