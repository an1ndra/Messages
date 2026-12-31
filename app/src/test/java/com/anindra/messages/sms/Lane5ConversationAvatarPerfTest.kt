package com.anindra.messages.sms

import com.anindra.messages.i18n.LocaleCatalog
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** L5: the notification avatar decodes sampled and caches byte-bounded. */
class Lane5ConversationAvatarPerfTest {

    private val src: String by lazy {
        File(
            LocaleCatalog.repoRoot(),
            "app/src/main/java/com/anindra/messages/sms/ConversationAvatar.kt"
        ).readText()
    }

    @Test
    fun contactPhotoIsBoundsDecodedAtThumbnailResolution() {
        assertTrue(src.contains("inJustDecodeBounds = true"))
        assertTrue(src.contains("PhotoDecode.sampleSize(bounds.outWidth, bounds.outHeight, SIZE_PX)"))
        assertTrue(
            "the full-size blob must not be requested",
            Regex("""openContactPhotoInputStream\([\s\S]{0,120}false\s*\)""")
                .containsMatchIn(src)
        )
        assertTrue("no full-resolution decodeStream remains", !src.contains("decodeStream(it) }"))
    }

    @Test
    fun theBitmapCacheIsEntryAndByteBounded() {
        assertTrue(src.contains("BoundedCache<String, Entry>("))
        assertTrue(
            ConversationAvatar.MAX_CACHE_ENTRIES in 1..512
        )
        assertTrue(ConversationAvatar.MAX_CACHE_BYTES in (1L * 1024 * 1024)..(64L * 1024 * 1024))
        assertTrue("the TTL expiry still applies", src.contains("TTL_MS"))
    }

    @Test
    fun theFingerprintRunsOnADownscaledCopy() {
        assertTrue(src.contains("PhotoDecode.scaledSize(bitmap.width, bitmap.height, FINGERPRINT_MAX_PX)"))
        assertTrue(src.contains("PhotoDecode.fingerprint(buffer, small.width, small.height)"))
        assertTrue(
            "the full-size hashCode allocation is gone",
            !src.contains("Arrays.hashCode(buffer)")
        )
    }
}
