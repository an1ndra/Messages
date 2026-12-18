package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #522/#523: the owner avatar copies the bytes behind a URI into the app's
 * own files, so neither entry point may open a URI that reaches private
 * storage. The picker result is validated inline where it is opened, and
 * the debug probe — which a script drives with a file staged in the app's
 * own files directory — is confined to content URIs outside /data and to
 * that directory.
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
    fun thePickerResultIsValidatedBeforeItIsOpened() {
        val screen = src("ui/ConversationsScreen.kt")
        val picker = screen.substringAfter("ownerAvatarPicker")
            .substringBefore("ownerSheetOpen = false")
        assertTrue(
            "the pick is opened without a scheme check",
            picker.contains("\"content\".equals(picked.scheme)")
        )
        assertTrue(
            "the pick's path is not canonicalized before the /data check",
            picker.contains("java.io.File(picked.path ?: \"\").canonicalFile.toPath()")
        )
        assertTrue(
            "a pick into private storage is opened",
            picker.contains("!normalized.startsWith(\"/data\")") &&
                picker.contains("ownerStore.set(picked)")
        )
    }

    @Test
    fun theDebugProbeIsConfinedAndStillStamped() {
        val activity = src("MainActivity.kt")
        val probe = activity.substringAfter("private fun applyOwnerAvatarProbe")
            .substringBefore("private fun applyTransferLogProbe")
        assertTrue(
            "the probe lost its debug-only gate",
            probe.contains("FLAG_DEBUGGABLE")
        )
        assertTrue(
            "the probe opens a URI without canonicalizing its path",
            probe.contains("java.io.File(uri.path ?: \"\").canonicalFile.toPath()")
        )
        assertTrue(
            "the probe accepts a content URI into private storage",
            probe.contains("\"content\".equals(uri.scheme)") &&
                probe.contains("!normalized.startsWith(\"/data\")")
        )
        assertTrue(
            "the probe accepts a file URI outside the app's own files directory",
            probe.contains("\"file\".equals(uri.scheme)") &&
                probe.contains("java.io.File(filesDir.absolutePath).canonicalFile.toPath()")
        )
        assertTrue(
            "an untrusted probe URI still reaches the store",
            probe.contains("if (!trusted)")
        )
    }
}
