package com.anindra.messages.data

/**
 * The newest message in a conversation that matched a home-list search. The
 * result row previews this instead of the conversation's latest snippet, so
 * the text under the contact is the hit the user searched for.
 */
data class ConversationSearchMatch(
    val messageId: Long,
    val body: String,
    val isMe: Boolean
)

data class Conversation(
    val id: Long,
    val address: String,
    val name: String,
    val snippet: String,
    val timestamp: Long,
    val unreadCount: Int,
    val isMe: Boolean,
    val archived: Boolean = false,
    val blocked: Boolean = false,
    val pinned: Boolean = false,
    val draft: String = "",
    val draftDate: Long = 0,
    val deletedAt: Long = 0,
    val display: String = address,
    val deletedReason: String = TrashReason.MANUAL,
    /** Set once a conversation has more than one recipient; blank otherwise. */
    val groupTitle: String = "",
    /**
     * A picture the user chose for a group, as an absolute path inside this
     * app's files directory (#448 follow-up). Blank means the generated
     * initial-based avatar.
     */
    val groupAvatar: String = "",
    /**
     * Inbox tab this thread belongs to, as an [com.anindra.messages.data.InboxCategory]
     * key. Blank until the inbox first classifies it; it is written once and a
     * later message never moves it.
     */
    val category: String = "",
    /**
     * A group's recipients, in the order their names build [name] — the order
     * `conversation_recipients` was written in. Empty for a 1:1: its avatar is
     * the contact's own photo, not a composite.
     */
    val members: List<String> = emptyList()
)

data class Message(
    val id: Long,
    val conversationId: Long,
    val body: String,
    val timestamp: Long,
    val isMe: Boolean,
    val status: String,
    val mediaType: String = "text",
    val mediaUri: String = "",
    val reactions: Map<String, Int> = emptyMap(),
    val locked: Boolean = false,
    val subId: Int = -1,
    val transport: String = "sms",
    val deliveredAt: Long = 0,
    /** Who sent it. Blank means the conversation's own address. */
    val address: String = "",
    /** Bookmarked by the user (#394). Local only; the provider has no column. */
    val starred: Boolean = false,
    /**
     * The provider MMS this row came from, or 0 for an SMS or a local message.
     *
     * A multi-picture MMS is one provider row stored as one message row per
     * attachment, so the id is what tells the chat that several rows are one
     * message and must share a bubble (#398).
     */
    val sysId: Long = 0
)

/**
 * One attachment row for the contact gallery (#669): a picture, video or voice
 * note exchanged with a chat, newest first. Text and contact cards are not
 * media and stay out of the grid.
 */
data class ConversationAttachment(
    val messageId: Long,
    val mediaType: String,
    val mediaUri: String,
    val timestamp: Long,
    val isMe: Boolean,
    val caption: String = ""
)

/** A bookmarked message, with the chat it came from (#394). */
data class StarredMessage(
    val messageId: Long,
    val conversationId: Long,
    val body: String,
    val timestamp: Long,
    val isMe: Boolean,
    val chatName: String,
    val address: String,
    val locked: Boolean,
    val archived: Boolean = false
)

data class BlockedNumber(
    val id: Long = 0,
    val number: String,
    val timestamp: Long = System.currentTimeMillis()
)

/** A keyword-blocked SMS parked in the "Spam & blocked" folder. */
data class BlockedMessage(
    val id: Long,
    val conversationId: Long,
    val address: String,
    val name: String,
    val body: String,
    val timestamp: Long,
    val blockedReason: String
)

/** A manually deleted message kept in Trash (message-level soft delete). */
data class TrashedMessage(
    val id: Long,
    val conversationId: Long,
    val address: String,
    val name: String,
    val body: String,
    val timestamp: Long,
    val deletedAt: Long
)

data class ScheduledMessage(
    val id: Long = 0,
    val address: String,
    val body: String,
    val timestamp: Long,
    val conversationId: Long,
    val subId: Int = -1
)

/**
 * Everything a conversation's notification channel is built from (#339),
 * resolved in one query so the poster and the settings reconciliation can never
 * title or classify a channel differently.
 *
 * [display] is the locale-formatted address and [recipients] the member count;
 * together with [name] they are what [com.anindra.messages.ui.ContactDetails]
 * needs to label the chat and [NotificationCategory] to pick its category.
 */
data class ConversationChannelTarget(
    val conversationId: Long,
    val address: String,
    val name: String,
    val display: String,
    val groupTitle: String,
    val recipients: Int
)
