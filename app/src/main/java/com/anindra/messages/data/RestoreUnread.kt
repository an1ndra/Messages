package com.anindra.messages.data

/**
 * How many unread messages a merge should add to a conversation it already had
 * (#604).
 *
 * The database has no per-message read flag: read state lives in one number per
 * conversation, `unread_count`, and the messages it covers are that thread's
 * newest incoming ones. So a backup's read state is that number, and it must be
 * carried — not re-derived by marking every restored message unread, which is
 * what turned an 80-message thread into 80 unread after a restore.
 */
object RestoreUnread {

    /**
     * @param conversationCreated the row was inserted from the backup, so it
     *   already carries the backup's `unread_count` verbatim and needs nothing
     *   added.
     * @param backupUnread the conversation's `unread_count` in the backup.
     * @param incomingAdded incoming messages this merge actually inserted;
     *   some of the backup's unread ones may already have been on this device.
     *
     * A merge can only add what the backup could still account for: at most its
     * unread count, and at most the messages it actually inserted.
     */
    fun toAdd(conversationCreated: Boolean, backupUnread: Int, incomingAdded: Int): Int =
        if (conversationCreated) 0
        else minOf(backupUnread.coerceAtLeast(0), incomingAdded.coerceAtLeast(0))
}
