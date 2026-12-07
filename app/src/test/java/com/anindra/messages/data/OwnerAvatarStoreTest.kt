package com.anindra.messages.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * The owner's picked avatar, and what it takes precedence over.
 *
 * The point of the store is that the picture survives the process (a picker URI
 * does not) and that it cannot be pointed at a file outside the app's own
 * directory. Both are unit-testable because the store takes its folder and its
 * preference accessors as parameters.
 */
class OwnerAvatarStoreTest {

    private lateinit var dir: File
    private var stored: String? = null

    private fun store() = OwnerAvatarStore(
        dir = dir,
        read = { stored },
        write = { stored = it },
    )

    @Before
    fun setUp() {
        dir = File.createTempFile("owner", "avatar").let { file ->
            file.delete()
            File(file.absolutePath).also { it.mkdirs() }
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun nothingPickedReadsAsNoPhoto() {
        assertNull(store().custom())
    }

    @Test
    fun aPickedPhotoIsWrittenAndRemembered() {
        val path = store().put(byteArrayOf(1, 2, 3))
        assertEquals(File(dir, OwnerAvatarStore.FILE).absolutePath, path)
        assertTrue(File(path!!).isFile)
        assertEquals(path, store().custom())
    }

    @Test
    fun aSecondPickReplacesTheFirst() {
        val store = store()
        val first = store.put(byteArrayOf(1))
        val second = store.put(byteArrayOf(2, 2))
        assertEquals(first, second)
        assertEquals(2, File(second!!).readBytes().size)
    }

    @Test
    fun anEmptyPickChangesNothing() {
        val store = store()
        val path = store.put(byteArrayOf(7))
        assertNull(store.put(ByteArray(0)))
        assertEquals(path, store.custom())
    }

    @Test
    fun removingForgetsTheFileAndThePath() {
        val store = store()
        val path = store.put(byteArrayOf(4, 5))!!
        store.clear()
        assertFalse(File(path).exists())
        assertNull(store.custom())
        assertNull(stored)
    }

    @Test
    fun aPathOutsideTheAppsFolderIsRefusedAndForgotten() {
        val outside = File.createTempFile("elsewhere", ".png").apply { writeBytes(byteArrayOf(1)) }
        stored = outside.absolutePath
        try {
            assertNull("a stored path from anywhere else must not be honoured", store().custom())
            assertNull("and it must be forgotten rather than retried", stored)
        } finally {
            outside.delete()
        }
    }

    @Test
    fun aNeighbouringFileWithTheSamePrefixIsStillOutside() {
        val sibling = File(dir.parentFile, "${dir.name}-other")
        sibling.writeBytes(byteArrayOf(1))
        stored = sibling.absolutePath
        try {
            assertNull(store().custom())
        } finally {
            sibling.delete()
        }
    }

    @Test
    fun changingThePhotoBumpsTheRevisionTheAvatarReads() {
        val store = store()
        val before = store.revision
        store.put(byteArrayOf(9))
        assertTrue(store.revision > before)
        val afterPut = store.revision
        store.clear()
        assertTrue(store.revision > afterPut)
    }

    @Test
    fun thePickedPhotoWinsOverTheDeviceOne() {
        assertEquals(
            "picked",
            OwnerAvatarStore.resolve(custom = "picked", deviceProfile = "device")
        )
    }

    @Test
    fun theDevicePhotoShowsWhenNothingWasPicked() {
        assertEquals(
            "device",
            OwnerAvatarStore.resolve(custom = null, deviceProfile = "device")
        )
        assertEquals("device", OwnerAvatarStore.resolve(custom = "", deviceProfile = "device"))
    }

    @Test
    fun withNeitherTheSilhouetteIsDrawn() {
        assertNull(OwnerAvatarStore.resolve(custom = null, deviceProfile = null))
        assertNull(OwnerAvatarStore.resolve(custom = " ", deviceProfile = ""))
    }
}
