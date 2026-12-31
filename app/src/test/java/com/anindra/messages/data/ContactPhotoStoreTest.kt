package com.anindra.messages.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The persisted avatar value is `uri|photoId|at`. The two consumers split it
 * differently -- the list takes the URI and the photo id (to bust the disk
 * cache), the store parses the timestamp (to expire) -- so one test pins both
 * halves, including the negative entry for a contact without a photo.
 */
class ContactPhotoStoreTest {

    @Test
    fun aPhotoRoundTripsUriAndVersion() {
        val encoded = ContactPhotoStore.encode(
            "content://com.android.contacts/contacts/20/photo", 58L, 1_700_000_000_000L
        )
        assertEquals(
            "content://com.android.contacts/contacts/20/photo", ContactPhotoStore.uriOf(encoded)
        )
        assertEquals("58", ContactPhotoStore.versionOf(encoded))
    }

    @Test
    fun aContactWithoutAPhotoHasNoUriButKeepsTheNegativeEntry() {
        val encoded = ContactPhotoStore.encode(null, null, 1_700_000_000_000L)
        assertNull(ContactPhotoStore.uriOf(encoded))
        assertNull(ContactPhotoStore.versionOf(encoded))
    }

    @Test
    fun aUriWithoutAPhotoIdStillParses() {
        val encoded = ContactPhotoStore.encode("content://contacts/20/photo", null, 1L)
        assertEquals("content://contacts/20/photo", ContactPhotoStore.uriOf(encoded))
        assertNull(ContactPhotoStore.versionOf(encoded))
    }

    @Test
    fun aTimestampOnlyChangeDoesNotReloadThePhoto() {
        val first = ContactPhotoStore.encode("content://contacts/20/photo", 58L, 1_700_000_000_000L)
        val later = ContactPhotoStore.encode("content://contacts/20/photo", 58L, 1_700_000_600_000L)
        val newVersion = ContactPhotoStore.encode("content://contacts/20/photo", 59L, 1_700_000_600_000L)
        val negative = ContactPhotoStore.encode(null, null, 1_700_000_000_000L)
        val negativeLater = ContactPhotoStore.encode(null, null, 1_700_000_600_000L)
        org.junit.Assert.assertTrue(ContactPhotoStore.samePhoto(first, later))
        org.junit.Assert.assertFalse(ContactPhotoStore.samePhoto(first, newVersion))
        org.junit.Assert.assertTrue(ContactPhotoStore.samePhoto(negative, negativeLater))
    }
}
