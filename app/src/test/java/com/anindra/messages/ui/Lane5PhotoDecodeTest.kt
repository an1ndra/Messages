package com.anindra.messages.ui

import com.anindra.messages.data.GroupAvatarStore
import com.anindra.messages.i18n.LocaleCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** L5: sampled decode arithmetic and the downscaled-frame fingerprint. */
class Lane5PhotoDecodeTest {

    @Test
    fun longestSideSamplingFitsTheCap() {
        assertEquals(1, PhotoDecode.sampleSizeForLongestSide(512, 512, 512))
        assertEquals(2, PhotoDecode.sampleSizeForLongestSide(1024, 768, 512))
        assertEquals(8, PhotoDecode.sampleSizeForLongestSide(4000, 3000, 512))
        assertEquals(1, PhotoDecode.sampleSizeForLongestSide(0, 100, 512))
        // GroupAvatarStore delegates to the same arithmetic.
        assertEquals(
            GroupAvatarStore.sampleSizeFor(4000, 3000),
            PhotoDecode.sampleSizeForLongestSide(4000, 3000, GroupAvatarStore.MAX_PX)
        )
    }

    @Test
    fun notificationDecodeNoLongerStopsOneSampleEarly() {
        // 4000 px at MAX_EDGE 1024: old loop decoded at sample 2 (2000 px);
        // the shared helper picks 4 (1000 px).
        assertEquals(4, PhotoDecode.sampleSizeForLongestSide(4000, 3000, 1024))
        val src = File(
            LocaleCatalog.repoRoot(),
            "app/src/main/java/com/anindra/messages/sms/NotificationImage.kt"
        ).readText()
        assertTrue(src.contains("PhotoDecode.sampleSizeForLongestSide"))
    }

    @Test
    fun scaledSizeNeverUpscalesAndKeepsAspect() {
        assertEquals(300 to 200, PhotoDecode.scaledSize(300, 200, 512))
        val (w, h) = PhotoDecode.scaledSize(4000, 3000, 32)
        assertEquals(32, w)
        assertTrue(h in 23..24)
        assertEquals(1, PhotoDecode.scaledSize(4000, 1, 32).second)
    }

    @Test
    fun fingerprintIsStridedDeterministicAndSensitive() {
        val a = IntArray(100) { it }
        val b = IntArray(100) { it }
        // Index 33 is (x=3, y=3): sampled at stride 3, unlike index 55 (5,5).
        val c = IntArray(100) { if (it == 33) -1 else it }
        assertEquals(
            PhotoDecode.fingerprint(a, 10, 10, 3),
            PhotoDecode.fingerprint(b, 10, 10, 3)
        )
        assertTrue(
            PhotoDecode.fingerprint(a, 10, 10, 3) != PhotoDecode.fingerprint(c, 10, 10, 3)
        )
        assertEquals(1, PhotoDecode.fingerprintStride(32, 32))
        assertEquals(4, PhotoDecode.fingerprintStride(128, 64))
        assertEquals(1, PhotoDecode.fingerprintStride(0, 0))
    }

    @Test
    fun bitmapBytesIsOverflowSafe() {
        assertEquals(108L * 108 * 4, PhotoDecode.bitmapBytes(108, 108))
        assertEquals(
            Int.MAX_VALUE.toLong() * Int.MAX_VALUE.toLong() * 4L,
            PhotoDecode.bitmapBytes(Int.MAX_VALUE, Int.MAX_VALUE)
        )
        assertEquals(0L, PhotoDecode.bitmapBytes(0, 100))
    }

    @Test
    fun groupAvatarCopiesArePruned() {
        val dir = File.createTempFile("lane5", "dir").apply { delete(); mkdirs() }
        try {
            val files = (0 until 20).map { i ->
                File(dir, "group-1-$i.jpg").apply {
                    writeBytes(byteArrayOf(1))
                    setLastModified(1_000L + i * 1000L)
                }
            }
            val keep = files.last()
            GroupAvatarStore.pruneCopies(dir, maxFiles = 4, keep = keep)
            val remaining = dir.listFiles()?.toList().orEmpty()
            assertTrue("pruned to the cap: ${remaining.size}", remaining.size <= 4)
            assertTrue("the freshly saved copy survives", keep.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
