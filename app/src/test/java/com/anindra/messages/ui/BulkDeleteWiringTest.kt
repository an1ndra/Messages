package com.anindra.messages.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #610 both conversation lists carried the same unconditional "moved to trash"
 * snackbar, so the fix has to land in both. Reading the source keeps a rename
 * from silently restoring the lie on one of them.
 */
class BulkDeleteWiringTest {

    private fun read(path: String): String {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }
            .firstOrNull { File(it, "java").isDirectory }
            ?: error("app/src/main not found")
        return File(main, "java/com/anindra/messages/ui/$path").readText()
    }

    private fun selectionBody(source: String): String =
        Regex("fun trashSelection\\(\\) \\{([\\s\\S]*?)\\n    \\}")
            .find(source)?.groupValues?.get(1)
            ?: error("trashSelection not found")

    @Test
    fun theRedesignedListDecidesBeforePromisingAnUndo() {
        val body = selectionBody(read("ConversationsScreen.kt"))
        assertTrue("bulk delete must ask BulkDelete", body.contains("BulkDelete.undoable("))
        assertTrue(
            "an erased batch must not be called a Trash move",
            body.contains("R.string.convo_deleted_count") &&
                body.contains("R.string.convo_moved_to_trash_count")
        )
    }

    @Test
    fun theLegacyListDecidesBeforePromisingAnUndo() {
        val body = selectionBody(read("legacy/LegacyConversationsScreen.kt"))
        assertTrue("bulk delete must ask BulkDelete", body.contains("BulkDelete"))
        assertTrue(
            "an erased batch must not be called a Trash move",
            body.contains("R.string.convo_deleted_count") &&
                body.contains("R.string.convo_moved_to_trash_count")
        )
    }
}
