package com.anindra.messages.ui

import com.anindra.messages.data.OwnerAvatarImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #522/#523, CodeQL #527/#528: the owner avatar reads a URI supplied from
 * outside the app and copies it into the app's own files. ContentResolver
 * streams are only accepted as decoded images — the shape CodeQL's content-URI
 * resolution sanitizer recognises — and the debug probe reads its own file
 * directly instead of through ContentResolver.
 */
class OwnerAvatarUriValidationTest {

    private val main: File by lazy {
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
    }

    private fun src(name: String) =
        File(main, "java/com/anindra/messages/$name").readText()

    @Test
    fun thePickerResultIsDecodedAsAnImageBeforeStorage() {
        val screen = src("ui/ConversationsScreen.kt")
        val picker = screen.substringAfter("ownerAvatarPicker")
            .substringBefore("ownerSheetOpen = false")
        assertTrue(
            "the picker must go through the image-only reader",
            picker.contains("OwnerAvatarImage.readContent(context, picked)")
        )
        assertTrue(
            "the decoded PNG bytes are what the store keeps",
            picker.contains("ownerStore.put(it)")
        )
        assertFalse(
            "the picker must not hand a raw content stream to the store",
            picker.contains("ownerStore.set(") || picker.contains("openInputStream")
        )
    }

    @Test
    fun resolverStreamsAreDecodedByBitmapFactoryBeforeUse() {
        val image = src("data/OwnerAvatarImage.kt")
        assertTrue(
            "content URIs must be content-scheme and outside private storage",
            image.contains("\"content\".equals(uri.scheme)") &&
                image.contains("normalized.startsWith(\"/data\")") &&
                image.contains("File(uri.path ?: \"\").canonicalFile.toPath()")
        )
        assertTrue(
            "the bounds stream must be decoded directly by BitmapFactory",
            image.contains("val boundsStream = context.contentResolver.openInputStream(uri)") &&
                image.contains("BitmapFactory.decodeStream(boundsStream, null, bounds)")
        )
        assertTrue(
            "the image stream must be decoded directly by BitmapFactory",
            image.contains("val imageStream = context.contentResolver.openInputStream(uri)") &&
                image.contains("BitmapFactory.decodeStream(imageStream, null, options)")
        )
        assertTrue("the stored avatar is re-encoded as PNG", image.contains("Bitmap.CompressFormat.PNG"))
    }

    @Test
    fun theDebugProbeReadsItsConfinedFileWithoutContentResolver() {
        val activity = src("MainActivity.kt")
        val probe = activity.substringAfter("private fun applyOwnerAvatarProbe")
            .substringBefore("private fun applyTransferLogProbe")
        assertTrue("the probe lost its debug-only gate", probe.contains("FLAG_DEBUGGABLE"))
        assertTrue(
            "the probe must use the validated image reader",
            probe.contains("OwnerAvatarImage.readProbe(this, uri, filesDir)")
        )
        assertTrue(
            "the probe must store the decoded bytes through put",
            probe.contains("bytes?.let { store.put(it) }")
        )
        assertFalse(
            "the probe must not call ContentResolver on the probe URI",
            probe.contains("contentResolver.openInputStream") || probe.contains("store.set(")
        )
        val image = src("data/OwnerAvatarImage.kt")
        assertTrue(
            "probe file URIs stay under the app's files directory and read directly",
            image.contains("\"file\".equals(uri.scheme)") &&
                image.contains("File(filesDir.absolutePath).canonicalFile.toPath()") &&
                image.contains("FileInputStream(file)")
        )
    }

    @Test
    fun sampleSizeKeepsTheAvatarBounded() {
        assertEquals(1, OwnerAvatarImage.sampleSizeFor(8, 8))
        assertEquals(2, OwnerAvatarImage.sampleSizeFor(1024, 1024, maxEdge = 512))
        assertEquals(4, OwnerAvatarImage.sampleSizeFor(2048, 1024, maxEdge = 512))
        assertEquals(1, OwnerAvatarImage.sampleSizeFor(0, 100))
    }
}
