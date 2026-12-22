package com.anindra.messages.sms

import com.anindra.messages.data.VibrationPattern

/**
 * Which notification channel an incoming message belongs to.
 *
 * Distinct channels are the only way an app can offer per-category alert
 * control: a channel's sound/vibration/importance become user-owned knobs in
 * system settings as soon as it exists, and the app cannot change them
 * afterwards.
 */
enum class NotificationCategory {
    DIRECT,
    GROUP,
    UNKNOWN;

    companion object {
        /**
         * Group wins over [UNKNOWN]: a group of strangers is still a group.
         * [UNKNOWN] covers alphanumeric/short-code senders (not [replyable]) and
         * numbers that are not in Contacts ([knownContact] false).
         */
        fun resolve(isGroup: Boolean, knownContact: Boolean, replyable: Boolean): NotificationCategory =
            when {
                isGroup -> GROUP
                !knownContact || !replyable -> UNKNOWN
                else -> DIRECT
            }

        /** Stable per-category preference key, independent of the enum name. */
        fun keyOf(category: NotificationCategory): String = when (category) {
            NotificationCategory.DIRECT -> "direct"
            NotificationCategory.GROUP -> "group"
            NotificationCategory.UNKNOWN -> "unknown"
        }
    }
}

/**
 * Channel ids, in one place so the poster, the settings screen and Diagnostics
 * cannot drift apart.
 *
 * A channel's sound cannot be changed once the channel exists, and it belongs to
 * the user from then on: the app seeds the system default once and never moves
 * the id again. Only the receive-sound switch needs a second id, because
 * Android gives an app no way to mute a channel it already created. The per-tone
 * ids the app used to mint are kept in [SOUND_SUFFIXES] only so a sweep can
 * delete them.
 */
object NotificationChannels {
    const val PREFIX = "messages"

    /**
     * The two download notices (#613), kept apart from the message categories so
     * each can be switched off on its own in Android's notification settings.
     *
     * The ids predate this class and are kept verbatim: a user who already
     * quieted the spinner owns a channel under this id, and a rename would hand
     * it back at full importance with a second entry beside it.
     */
    const val MMS_DOWNLOAD = "mms_download"
    const val MMS_DOWNLOAD_FAILED = "mms_download_failed"

    /** "default" is the audible channel; "silent" is the receive-sound-off case. */
    const val SUFFIX_DEFAULT = "default"
    const val SUFFIX_SILENT = "silent"

    /** Every suffix an id has carried, live and retired, for the cleanup sweep. */
    private val SOUND_SUFFIXES = listOf(SUFFIX_DEFAULT, SUFFIX_SILENT, "app", "dragon", "uf09", "uf062")

    private fun categoryPrefix(category: NotificationCategory): String = when (category) {
        NotificationCategory.DIRECT -> "${PREFIX}_direct"
        NotificationCategory.GROUP -> "${PREFIX}_group"
        NotificationCategory.UNKNOWN -> "${PREFIX}_unknown"
    }

    /** The live channel for a category. */
    fun forCategory(category: NotificationCategory, soundOn: Boolean): String =
        "${categoryPrefix(category)}_${if (soundOn) SUFFIX_DEFAULT else SUFFIX_SILENT}"

    /** Every id a category could own, so the stale ones can be cleaned up. */
    fun categoryVariants(category: NotificationCategory): List<String> =
        categoryPrefix(category).let { p -> SOUND_SUFFIXES.map { "${p}_$it" } }

    /**
     * The channel a message posts to: a conversation's own channel when it has
     * one, otherwise its category's. A chat gets a channel only when the user
     * opts in for it, so the category channel covers every other case — and it
     * is also the fallback when a chat's channel has been removed.
     */
    fun forMessage(
        category: NotificationCategory,
        soundOn: Boolean,
        conversationId: Long?,
        customChannelOn: Boolean,
        vibrationPattern: String = ""
    ): String =
        if (conversationId != null && customChannelOn) {
            forConversation(conversationId, vibrationPattern)
        } else {
            forCategory(category, soundOn)
        }

    fun conversationPrefix(conversationId: Long): String = "${PREFIX}_convo_$conversationId"

    /**
     * A conversation's channel id. The base id is stable for the chat's
     * lifetime when it keeps Android's default vibration; a custom vibration
     * pattern (#676) adds a suffix because the platform keeps a channel's
     * vibration after creation, so changing the pattern needs a fresh id.
     * The tone stays outside the id: it belongs to the system once created.
     */
    fun forConversation(conversationId: Long, vibrationPattern: String = ""): String {
        val base = conversationPrefix(conversationId)
        val suffix = VibrationPattern.channelSuffix(vibrationPattern)
        return if (suffix.isEmpty()) base else "${base}_$suffix"
    }

    /**
     * Ids the per-chat channels used to carry (one per tone). Deleted on sight:
     * they are the scheme that let the app and Android disagree about a chat's
     * sound, and no new channel is ever created under them.
     */
    fun legacyConversationVariants(conversationId: Long): List<String> =
        conversationPrefix(conversationId).let { p -> SOUND_SUFFIXES.map { "${p}_$it" } }

    /** Every id one conversation could own, so all of them can be pruned. */
    fun conversationVariants(conversationId: Long): List<String> =
        listOf(forConversation(conversationId)) + legacyConversationVariants(conversationId)

    /**
     * Whether an id is one of the old per-tone channels. Those were created for
     * every recent chat rather than at the user's request, so the launch pass
     * deletes them instead of re-creating them under the stable id. Pattern
     * suffixes (`vpshort`, `vpc…`) are current channels, not legacy ones.
     */
    fun isLegacyConversationChannel(channelId: String): Boolean {
        val suffix = channelId.substringAfterLast('_', "")
        return conversationIdOf(channelId) != null && suffix in SOUND_SUFFIXES
    }

    /**
     * The conversation a channel id belongs to, or null for a category or
     * legacy channel. Used to reconcile and prune channels against the database,
     * so the id is the only thing that has to round-trip. Both the current and
     * the old per-tone form are recognised, so old channels still get pruned.
     */
    fun conversationIdOf(channelId: String): Long? =
        Regex("^${PREFIX}_convo_(\\d+)(?:_[a-z0-9]+)?$")
            .find(channelId)
            ?.groupValues
            ?.get(1)
            ?.toLongOrNull()

    /** The system-settings display name for the notice a download posts. */
    fun downloadTitleRes(failed: Boolean): Int = if (failed) {
        com.anindra.messages.R.string.notification_channel_mms_download_failed_title
    } else {
        com.anindra.messages.R.string.notification_channel_mms_download_title
    }

    /** The system-settings description for the notice a download posts. */
    fun downloadDescRes(failed: Boolean): Int = if (failed) {
        com.anindra.messages.R.string.notification_channel_mms_download_failed_desc
    } else {
        com.anindra.messages.R.string.notification_channel_mms_download_desc
    }

    /** The system-settings display name for a category channel. */
    fun titleRes(category: NotificationCategory): Int = when (category) {
        NotificationCategory.DIRECT -> com.anindra.messages.R.string.notification_channel_direct_title
        NotificationCategory.GROUP -> com.anindra.messages.R.string.notification_channel_group_title
        NotificationCategory.UNKNOWN -> com.anindra.messages.R.string.notification_channel_unknown_title
    }

    /**
     * The single-channel ids used before categories existed. They are deleted
     * once the category channels are in place; none of them is reused (every
     * category id carries a category segment), so a stale one can never shadow a
     * new channel.
     */
    val LEGACY_VARIANTS = listOf(
        "${PREFIX}_default",
        "${PREFIX}_app",
        "${PREFIX}_dragon",
        "${PREFIX}_uf09",
        "${PREFIX}_uf062",
        "${PREFIX}_silent",
        PREFIX
    )
}
