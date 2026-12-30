package com.anindra.messages.ui

import com.anindra.messages.data.Conversation
import com.anindra.messages.data.ConversationSearchMatch
import com.anindra.messages.hideUrls

/**
 * The conversation-list preview line. The inbox row and both home-screen
 * widgets call this, so the draft / scheduled / "You:" rules and link hiding
 * cannot drift apart.
 *
 * [redact] is injectable because [hideUrls] relies on android.text.Linkify,
 * which does nothing under local unit tests.
 */
object ConversationPreview {
    fun text(
        conversation: Conversation,
        hideLinks: Boolean,
        scheduled: String?,
        draftPrefix: String,
        scheduledPrefix: String,
        yourPrefix: String,
        /**
         * False when the user turned drafts off: the row then shows the last
         * message, which is what the list looked like before the switch existed.
         */
        draftsShown: Boolean = true,
        /** When the home search matched a message, its body replaces the
         *  conversation's latest snippet (and any draft/schedule line) so the
         *  row explains why the thread was found. */
        searchMatch: ConversationSearchMatch? = null,
        redact: (String) -> String = ::hideUrls
    ): String {
        val rawSnippet = searchMatch?.body ?: conversation.snippet
        val snippetIsMe = searchMatch?.isMe ?: conversation.isMe
        val snippet = if (hideLinks) redact(rawSnippet) else rawSnippet
        val preview = when {
            searchMatch != null ->
                if (snippetIsMe && snippet.isNotEmpty()) yourPrefix + snippet else snippet
            draftsShown && conversation.draft.isNotBlank() ->
                draftPrefix + if (hideLinks) redact(conversation.draft) else conversation.draft
            !scheduled.isNullOrBlank() -> scheduledPrefix + scheduled
            snippetIsMe && snippet.isNotEmpty() -> yourPrefix + snippet
            else -> snippet
        }
        return BidiText.isolateNumberRuns(preview).text
    }
}
