package com.anindra.messages.data

/** How an inbound SMS is classified before it is stored. */
enum class InboundKind { NORMAL, BLOCKED_KEYWORD, BLOCKED_NUMBER }

/**
 * A normal message from a sender whose thread is in Trash starts a new thread.
 * The user deleted that history, so the next message must not revive it.
 *
 * Blocked traffic is the exception: its message is already soft-deleted, so it
 * belongs in the existing trash row rather than creating an active conversation
 * with a blank snippet.
 */
object InboundIngest {
    fun mayReuseTrashedConversation(kind: InboundKind): Boolean =
        kind == InboundKind.BLOCKED_KEYWORD || kind == InboundKind.BLOCKED_NUMBER

    /**
     * The one classification every inbound transport (SMS, downloaded MMS)
     * applies, in the SMS receiver's order: a blocked number wins over a
     * blocked keyword, and our own messages are never filtered.
     */
    fun classify(
        addressBlocked: Boolean,
        body: String,
        keywords: Set<String>,
        isMe: Boolean = false,
        keywordSenderAllowed: Boolean = false
    ): InboundKind = when {
        isMe -> InboundKind.NORMAL
        addressBlocked -> InboundKind.BLOCKED_NUMBER
        KeywordFilter.isBlocked(body, keywords, keywordSenderAllowed) -> InboundKind.BLOCKED_KEYWORD
        else -> InboundKind.NORMAL
    }

    fun isBlocked(kind: InboundKind): Boolean = kind != InboundKind.NORMAL
}

/**
 * Extra keys a notification action (Reply / Mark as read / Delete) must
 * carry. An address alone resolves the private chat, so a group sharing a
 * member's number acted on the wrong conversation; the conversation id and
 * the subscription the message arrived on are the exact routing, with the
 * address kept as the fallback for intents posted by an older build.
 */
object NotificationActionExtras {
    const val EXTRA_CONVERSATION_ID = "conversation_id"
    const val EXTRA_SUBSCRIPTION_ID = "subscription_id"

    /** The extra id when present, else the address lookup's answer. */
    fun resolveConversationId(extraId: Long, byAddress: Long?): Long? =
        extraId.takeIf { it > 0L } ?: byAddress

    /** The extra subscription when present, else the configured fallback. */
    fun resolveSubId(extraId: Int, fallback: Int): Int =
        extraId.takeIf { it >= 0 } ?: fallback
}

/**
 * A chat's mute is its Android notification channel being off — the app
 * keeps no second mute of its own. This is the posting side of that rule:
 * a muted chat is stored and counted, but never alerts, never wakes the
 * screen and is never re-posted after a reboot.
 */
object MutePolicy {
    fun mayNotify(channelMuted: Boolean): Boolean = !channelMuted

    fun mayWake(channelMuted: Boolean, silentRepost: Boolean): Boolean =
        !channelMuted && !silentRepost
}

/** What mark-as-unread puts back: the count the thread had, never below 1. */
object UnreadCountRestore {
    fun restoredCount(previousCount: Int): Int = previousCount.coerceAtLeast(1)

    /** Removing the newest incoming message from its notification clears the
     *  unread it contributed, without touching an older unread message (#712). */
    fun afterDeletingIncoming(previousCount: Int): Int = (previousCount - 1).coerceAtLeast(0)
}
