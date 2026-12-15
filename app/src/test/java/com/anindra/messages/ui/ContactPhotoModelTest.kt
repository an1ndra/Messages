package com.anindra.messages.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The avatar's Coil model has to change when a contact edit bumps the store
 * revision; otherwise Coil's memory cache would answer with the old picture
 * even after the provider cache was cleared.
 */
class ContactPhotoModelTest {

    @Test
    fun theRevisionIsPartOfTheKey() {
        assertEquals(
            "content://contacts/20/photo#v=58-r1",
            contactPhotoModel(null, "content://contacts/20/photo", "58", revision = 1)
        )
        assertEquals(
            "content://contacts/20/photo#v=58-r2",
            contactPhotoModel(null, "content://contacts/20/photo", "58", revision = 2)
        )
    }

    @Test
    fun aPhotoWithoutAVersionStillKeysOnTheRevision() {
        assertEquals(
            "content://contacts/20/photo",
            contactPhotoModel(null, "content://contacts/20/photo", null, revision = 3)
        )
    }

    @Test
    fun aGroupPictureIsUsedAsIs() {
        assertEquals(
            "file:///avatar.png",
            contactPhotoModel("file:///avatar.png", "content://contacts/20/photo", "58", 1)
        )
        assertNull(contactPhotoModel(null, null, null, revision = 1))
    }
}
