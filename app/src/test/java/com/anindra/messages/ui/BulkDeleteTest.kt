package com.anindra.messages.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #610: the selection bar promised "moved to trash" and an Undo after a batch
 * delete that the permanent-delete setting had erased. The batch follows the
 * setting, so the bar's message and its Undo must follow it too.
 */
class BulkDeleteTest {

    @Test
    fun aDefaultDeleteStillGoesToTrashAndCanBeUndone() {
        assertTrue(BulkDelete.undoable(permanentDeleteEnabled = false))
    }

    @Test
    fun permanentDeleteErasesTheBatchSoThereIsNothingToUndo() {
        assertFalse(BulkDelete.undoable(permanentDeleteEnabled = true))
    }
}
