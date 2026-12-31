package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The conversation list shows the name stored on the conversation row, which is
 * only rewritten from a phone_lookup result. #317: a contact renamed in the
 * phone book kept the old name for 20 minutes to 2 hours because nothing
 * re-resolved it until a resume cleared a 5-minute gate.
 */
class ContactNameCacheTest {

    private var now = 1_000L
    private val cache = ContactNameCache(ttlMs = 5_000L, clock = { now })

    @Test
    fun aResolvedNameIsReusedWithinTheTtl() {
        var lookups = 0
        val resolve: (String) -> String? = { lookups++; "Alice" }
        assertEquals("Alice", cache.getOrResolve("+15551230001", resolve))
        assertEquals("Alice", cache.getOrResolve("+15551230001", resolve))
        assertEquals("one provider hit inside the TTL", 1, lookups)
    }

    @Test
    fun anEntryIsReResolvedAfterTheTtl() {
        var name: String? = "Alice"
        val resolve: (String) -> String? = { name }
        assertEquals("Alice", cache.getOrResolve("+15551230001", resolve))
        name = "Alicia"
        now += 6_000L
        assertEquals("Alicia", cache.getOrResolve("+15551230001", resolve))
    }

    @Test
    fun invalidateForcesAFreshLookupAndForgetsADeletedContact() {
        var name: String? = "Alice"
        val resolve: (String) -> String? = { name }
        assertEquals("Alice", cache.getOrResolve("+15551230001", resolve))
        name = null
        cache.invalidate()
        assertNull(
            "a deleted contact must stop resolving to its old name immediately",
            cache.getOrResolve("+15551230001", resolve)
        )
    }

    @Test
    fun aBlockedResolveDoesNotBlockOtherAddressesOrInvalidate() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = Thread {
            cache.getOrResolve("slow") {
                started.countDown()
                release.await(30, TimeUnit.SECONDS)
                "Slow"
            }
        }
        slow.start()
        assertTrue(started.await(10, TimeUnit.SECONDS))

        val done = CountDownLatch(1)
        var other: String? = null
        Thread {
            other = cache.getOrResolve("fast") { "Fast" }
            cache.invalidate()
            done.countDown()
        }.start()
        assertTrue(
            "lookup and invalidate blocked behind an in-flight resolve (#640)",
            done.await(5, TimeUnit.SECONDS)
        )
        assertEquals("Fast", other)
        release.countDown()
        slow.join(10_000)
    }

    @Test
    fun aResolveStartedBeforeInvalidateDoesNotCacheItsResult() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = Thread {
            cache.getOrResolve("+15551230007") {
                started.countDown()
                release.await(30, TimeUnit.SECONDS)
                "Stale"
            }
        }
        slow.start()
        assertTrue(started.await(10, TimeUnit.SECONDS))
        val invalidated = CountDownLatch(1)
        Thread {
            cache.invalidate()
            invalidated.countDown()
        }.start()
        assertTrue(
            "invalidate() blocked behind an in-flight resolve (#640)",
            invalidated.await(5, TimeUnit.SECONDS)
        )
        release.countDown()
        slow.join(10_000)

        var lookups = 0
        assertEquals("Fresh", cache.getOrResolve("+15551230007") { lookups++; "Fresh" })
        assertEquals("value resolved before invalidate() must not be cached", 1, lookups)
        assertEquals("Fresh", cache.getOrResolve("+15551230007") { lookups++; "Other" })
        assertEquals(1, lookups)
    }

    @Test
    fun aMissingNameIsCachedTooSoTheProviderIsNotHammered() {
        var lookups = 0
        val resolve: (String) -> String? = { lookups++; null }
        assertNull(cache.getOrResolve("+15551230009", resolve))
        assertNull(cache.getOrResolve("+15551230009", resolve))
        assertEquals("an unsaved number must not query on every render", 1, lookups)
    }
}
