package com.anindra.messages.data

/**
 * What a forward should hand to the SMS framework for a given source message.
 * Text stays an SMS; a message carrying an attachment — a picture, a voice
 * note or a clip — is re-sent as MMS carrying that attachment, not as an SMS
 * with an (often empty) caption.
 */
sealed interface ForwardPlan {

    data class Sms(val body: String) : ForwardPlan

    data class Mms(
        val mediaUri: String,
        val caption: String,
        /** The source message's `media_type`, so a voice note stays a voice note
         *  and is not re-sent as a picture. */
        val mediaType: String = MEDIA_IMAGE
    ) : ForwardPlan

    companion object {
        private const val MEDIA_IMAGE = "image"
        private const val MEDIA_AUDIO = "audio"
        private const val MEDIA_VIDEO = "video"

        /**
         * The kinds this app both stores and can send back out. A clip used to
         * be missing here, so forwarding one sent its (usually empty) caption
         * as a bare SMS and dropped the clip the user meant to pass on — the
         * send path carries video as happily as pictures, it was only this
         * list that refused.
         */
        private val FORWARDABLE = setOf(MEDIA_IMAGE, MEDIA_AUDIO, MEDIA_VIDEO)

        /** [body] has already had links hidden if the "hide links" setting is on. */
        fun of(msg: Message, body: String): ForwardPlan =
            if (msg.mediaType in FORWARDABLE && msg.mediaUri.isNotBlank()) {
                Mms(msg.mediaUri, body, msg.mediaType)
            } else {
                Sms(body)
            }
    }
}
