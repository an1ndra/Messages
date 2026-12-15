package com.anindra.messages.data

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * The text part of read-aloud, kept free of Android so it is unit-testable:
 * whitespace is collapsed, and long messages are split into speak-sized
 * chunks at sentence boundaries where the text offers them.
 */
object ReadAloudText {

    const val MAX_CHUNK_CHARS = 500
    const val MAX_TOTAL_CHARS = 4000

    /** The message as it should be heard, or null when there is nothing to say. */
    fun prepare(body: String?): String? {
        val collapsed = body?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (collapsed.isEmpty()) return null
        return collapsed.take(MAX_TOTAL_CHARS)
    }

    fun chunks(prepared: String, maxChunkChars: Int = MAX_CHUNK_CHARS): List<String> {
        if (prepared.isEmpty()) return emptyList()
        val limit = maxChunkChars.coerceAtLeast(1)
        if (prepared.length <= limit) return listOf(prepared)
        val out = mutableListOf<String>()
        var rest = prepared
        while (rest.length > limit) {
            val cut = sentenceCut(rest, limit)
            out += rest.substring(0, cut).trim()
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out.filter { it.isNotEmpty() }
    }

    private fun sentenceCut(text: String, limit: Int): Int {
        val window = text.substring(0, limit)
        val sentence = window.lastIndexOfAny(charArrayOf('.', '!', '?', '\n'))
        if (sentence >= limit / 2) return sentence + 1
        val space = window.lastIndexOf(' ')
        return if (space >= 1) space + 1 else limit
    }
}

/**
 * Reads a message aloud with the device's text-to-speech engine.
 *
 * Degrades silently: no engine on the device, an engine that never
 * finishes initialising, or empty text all make [speak] return false
 * instead of failing, so a caller can offer the action unconditionally
 * and simply do nothing when speech is unavailable.
 */
class ReadAloud(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ready = false

    val isReady: Boolean get() = ready && tts != null

    /** Whether speech is currently producing sound. */
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    init {
        tts = runCatching {
            TextToSpeech(context.applicationContext, this)
        }.getOrNull()
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                onSpeakingChanged?.invoke(false)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                onSpeakingChanged?.invoke(false)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                onSpeakingChanged?.invoke(false)
            }
        })
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            ready = false
            return
        }
        val engine = tts ?: return
        val applied = runCatching { engine.setLanguage(Locale.getDefault()) }.getOrDefault(-1)
        ready = applied != TextToSpeech.LANG_MISSING_DATA &&
            applied != TextToSpeech.LANG_NOT_SUPPORTED
    }

    /** Speaks [body]. False when speech is unavailable or there is nothing to say. */
    fun speak(body: String?): Boolean {
        val engine = tts ?: return false
        if (!ready) return false
        val prepared = ReadAloudText.prepare(body) ?: return false
        val parts = ReadAloudText.chunks(prepared)
        if (parts.isEmpty()) return false
        val first = runCatching {
            engine.speak(parts.first(), TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
        }.getOrDefault(TextToSpeech.ERROR)
        if (first == TextToSpeech.ERROR) return false
        parts.drop(1).forEachIndexed { index, part ->
            runCatching {
                engine.speak(part, TextToSpeech.QUEUE_ADD, null, "$UTTERANCE_ID-$index")
            }
        }
        onSpeakingChanged?.invoke(true)
        return true
    }

    fun stop() {
        runCatching { tts?.stop() }
        onSpeakingChanged?.invoke(false)
    }

    fun shutdown() {
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ready = false
    }

    private companion object {
        const val UTTERANCE_ID = "read-aloud"
    }
}
