package com.anindra.messages.data

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/**
 * Clipboard writes for message bodies, links, numbers and reports.
 *
 * Android 13+ shows copied text in the clipboard preview and can leak it to
 * other apps' recent-clipboard reads. Marking a clip sensitive
 * ([ClipDescription.EXTRA_IS_SENSITIVE], API 26+) asks the system to treat it
 * as a password: no preview, no autofill suggestion.
 *
 * Integrator call sites: replace each raw
 * `setPrimaryClip(ClipData.newPlainText(label, text))` with [copySensitive]
 * for message/report text, and [copy] with `sensitive = false` only for
 * values the user is meant to paste elsewhere (e.g. a link they asked to copy
 * as a link — still sensitive by default unless there is a reason not to).
 */
object SensitiveClipboard {

    /** A clip carrying [EXTRA_IS_SENSITIVE], for callers that set it themselves. */
    fun sensitiveClip(label: String, text: CharSequence): ClipData =
        ClipData.newPlainText(label, text).apply {
            description.setExtras(PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            })
        }

    /** Plain clip for non-sensitive values; see class doc for when that is right. */
    fun plainClip(label: String, text: CharSequence): ClipData =
        ClipData.newPlainText(label, text)

    fun copy(context: Context, label: String, text: CharSequence, sensitive: Boolean = true): Boolean {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return false
        manager.setPrimaryClip(if (sensitive) sensitiveClip(label, text) else plainClip(label, text))
        return true
    }

    fun copySensitive(context: Context, label: String, text: CharSequence): Boolean =
        copy(context, label, text, sensitive = true)
}
