package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The image fetchers are only worth having when they take over exactly the two
 * slow URIs and leave every other URI to Coil's defaults. A pattern that is too
 * broad would bypass Coil's file/network fetchers; one that is too narrow would
 * silently leave avatars and MMS parts on the provider path this change exists
 * to remove.
 */
class MessageImageFetcherTest {

    @Test
    fun mmsPartsAreClaimed() {
        assertTrue(MessageImageFetcher.isMmsPart("content://mms/part/3"))
        assertTrue(MessageImageFetcher.isMmsPart("content://mms/part/12345"))
        assertFalse(MessageImageFetcher.isMmsPart("content://mms/part"))
        assertFalse(MessageImageFetcher.isMmsPart("content://mms/3"))
        assertFalse(MessageImageFetcher.isMmsPart("content://mms-sms/conversations/3"))
        assertFalse(MessageImageFetcher.isMmsPart("file:///tmp/part/3"))
    }

    @Test
    fun contactPhotosAreClaimed() {
        assertTrue(
            MessageImageFetcher.isContactPhoto("content://com.android.contacts/contacts/20/photo")
        )
        assertTrue(
            MessageImageFetcher.isContactPhoto("content://com.android.contacts.work/contacts/7/photo")
        )
        assertFalse(
            MessageImageFetcher.isContactPhoto("content://com.android.contacts/contacts/20")
        )
        assertFalse(
            MessageImageFetcher.isContactPhoto("content://com.android.contacts/contacts/20/photo/1")
        )
        assertFalse(
            MessageImageFetcher.isContactPhoto("content://media/external/images/media/20")
        )
    }

    @Test
    fun theMmsCacheFileIsPerPart() {
        val dir = File("/tmp/cache")
        assertEquals(
            File(File(dir, "image_source"), "mms_part_3"),
            MessageImageFetcher.mmsCacheFile(dir, "3")
        )
    }

    @Test
    fun theContactCacheFileFollowsThePhotoId() {
        val dir = File("/tmp/cache")
        assertEquals(
            File(File(dir, "image_source"), "contact_20_58"),
            MessageImageFetcher.contactCacheFile(dir, "20", "58")
        )
        assertEquals(
            File(File(dir, "image_source"), "contact_20_0"),
            MessageImageFetcher.contactCacheFile(dir, "20", null)
        )
    }

    @Test
    fun pruningDropsTheOldestFilesFirst() {
        val dir = File.createTempFile("image-cache", "").apply {
            delete()
            mkdirs()
        }
        try {
            val old = File(dir, "old").apply { writeBytes(ByteArray(10)) }
            old.setLastModified(1_000)
            val middle = File(dir, "middle").apply { writeBytes(ByteArray(10)) }
            middle.setLastModified(2_000)
            val fresh = File(dir, "fresh").apply { writeBytes(ByteArray(10)) }
            fresh.setLastModified(3_000)

            MessageImageFetcher.pruneCache(dir, maxBytes = 20)

            assertFalse("the oldest file survived the prune", old.exists())
            assertTrue("the middle file was pruned before it had to be", middle.exists())
            assertTrue("the newest file was pruned", fresh.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
