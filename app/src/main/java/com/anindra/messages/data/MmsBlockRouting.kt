package com.anindra.messages.data

/**
 * Where an inbound MMS goes. SMS has always filtered blocked numbers and
 * blocked keywords before storing; a downloaded MMS skipped both, landed
 * in the inbox with an unread badge and posted a notification. This is the
 * same decision for the MMS import path, kept pure so the wiring in the
 * repository and the download receiver cannot drift from the SMS rule.
 */
object MmsBlockRouting {

    enum class Decision { DELIVER, BLOCKED_NUMBER, BLOCKED_KEYWORD }

    fun decide(
        isMe: Boolean,
        addressBlocked: Boolean,
        body: String,
        keywords: Set<String>,
        keywordSenderAllowed: Boolean = false
    ): Decision = when (
        InboundIngest.classify(addressBlocked, body, keywords, isMe, keywordSenderAllowed)
    ) {
        InboundKind.BLOCKED_NUMBER -> Decision.BLOCKED_NUMBER
        InboundKind.BLOCKED_KEYWORD -> Decision.BLOCKED_KEYWORD
        InboundKind.NORMAL -> Decision.DELIVER
    }

    /** Only a delivered message earns a notification and an unread badge. */
    fun shouldNotify(decision: Decision): Boolean = decision == Decision.DELIVER

    fun shouldCountUnread(decision: Decision): Boolean = decision == Decision.DELIVER

    /** The Spam & blocked marker a keyword hit stores, mirroring SMS rows. */
    fun blockedReason(decision: Decision): String? = when (decision) {
        Decision.BLOCKED_KEYWORD -> TrashReason.BLOCKED_KEYWORD
        else -> null
    }
}
