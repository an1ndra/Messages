package com.anindra.messages.ui

/**
 * What deleting a multi-conversation selection actually does (#610).
 *
 * The batch goes through the same view-model call as a single chat's delete, so
 * it follows the permanent-delete setting. The selection bar must not promise a
 * Trash move and an Undo it cannot deliver, which is what it did while this
 * decision lived only in the snackbar code.
 */
object BulkDelete {

    /** True when the batch can still be restored from Trash afterwards. */
    fun undoable(permanentDeleteEnabled: Boolean): Boolean = !permanentDeleteEnabled
}
