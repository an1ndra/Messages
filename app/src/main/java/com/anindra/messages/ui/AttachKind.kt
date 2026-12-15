package com.anindra.messages.ui

import com.anindra.messages.R

/**
 * What a tray tile promises to send.
 *
 * Each picker is already launched with a filter — the photo picker with
 * `ImageOnly` or `VideoOnly`, the document picker restricted to audio — but the
 * filter is a request, and a provider is free to hand back something else (a
 * document provider that ignores the hint, a file named `.mp4` that is really
 * audio). The check on the way back is what makes the tile's promise true
 * rather than likely.
 */
internal enum class AttachKind(val prefix: String, val rejection: Int) {
    IMAGE("image/", R.string.attach_wrong_image),
    VIDEO("video/", R.string.attach_wrong_video),
    AUDIO("audio/", R.string.attach_wrong_audio);

    /**
     * Whether a picked file is the kind this tile sends.
     *
     * A null type is accepted: some providers do not report one for a document
     * URI, and rejecting on "unknown" would drop files the user can see are
     * right. A reported type that disagrees is rejected.
     */
    fun accepts(mimeType: String?): Boolean {
        val type = mimeType?.trim()?.lowercase().orEmpty()
        if (type.isEmpty()) return true
        return type.startsWith(prefix)
    }
}
