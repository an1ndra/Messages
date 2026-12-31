package com.anindra.messages.data

import kotlin.math.abs

/**
 * Whether a provider-row id recorded in `message_provider_ids` still points at
 * the same message.
 *
 * Another SMS app restoring a backup can reuse the provider's `_id` values for
 * different rows. Treating the mapping as authoritative then skips the new
 * incoming rows forever; a mapping whose body, direction or date no longer
 * agree with the provider row is stale and must be rebuilt (#780).
 */
object ProviderLinkage {
    data class Stored(
        val body: String,
        val timestamp: Long,
        val isMe: Boolean
    )

    private const val SAME_MESSAGE_WINDOW_MS = 24L * 60L * 60L * 1000L

    fun isStale(
        stored: Stored,
        body: String,
        timestamp: Long,
        isMe: Boolean
    ): Boolean =
        stored.body != body ||
            stored.isMe != isMe ||
            abs(stored.timestamp - timestamp) > SAME_MESSAGE_WINDOW_MS
}
