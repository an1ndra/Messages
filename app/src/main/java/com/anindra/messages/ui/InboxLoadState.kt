package com.anindra.messages.ui

/**
 * When the inbox has enough information to leave the skeleton.
 *
 * The conversation flow starts with an empty emission until Room answers, so
 * `hasConversations = false` alone cannot distinguish "no chats" from "not read
 * yet". Waiting for the first real emission stops the empty-state illustration
 * from flashing for a fraction of a second on every launch when chats exist.
 */
internal object InboxLoadState {
    fun loaded(
        minSkeletonShown: Boolean,
        conversationsEmitted: Boolean,
        hasConversations: Boolean,
        readSmsAllowed: Boolean,
        syncDone: Boolean,
        syncProgress: Float?
    ): Boolean =
        minSkeletonShown &&
            conversationsEmitted &&
            (hasConversations || !readSmsAllowed || (syncDone && syncProgress == null))
}
