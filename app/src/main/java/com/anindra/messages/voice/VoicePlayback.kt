package com.anindra.messages.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays one voice note at a time, app-wide.
 *
 * A chat can hold dozens of voice bubbles, and two of them playing over each
 * other is never what a tap meant. One player and one state stream also means a
 * bubble only needs to know its own URI to render correctly: everything else —
 * position, whether the audio is running — belongs to whichever note is loaded.
 *
 * The player is released when the chat closes, so a paused note does not keep an
 * audio track (and its focus) alive behind the inbox.
 */
object VoicePlayback {

    data class State(
        val uri: String = "",
        val playing: Boolean = false,
        val positionMs: Int = 0,
        val durationMs: Int = 0,
        /** Playback rate; a property of the one player, kept across notes. */
        val speed: Float = 1f
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val durations = ConcurrentHashMap<String, Int>()

    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var focus: AudioFocusRequest? = null

    /** The rate the next prepared player starts at; [cycleSpeed] moves it. */
    private var desiredSpeed = 1f

    /** A tap-to-seek that landed before its note was loaded; consumed on prepare. */
    private var pendingSeekMs = 0

    /** Rates [cycleSpeed] steps through, in order. */
    val SPEED_STEPS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

    /** The next rate after [current], wrapping at the top. Pure. */
    fun nextSpeed(current: Float): Float {
        val index = SPEED_STEPS.indexOfFirst { it >= current - 0.001f }
        return SPEED_STEPS[(index.coerceAtLeast(0) + 1) % SPEED_STEPS.size]
    }

    /** "1×", "1.25×" — the speed button's label, without a string resource. */
    fun formatSpeed(speed: Float): String {
        val trimmed = speed.toString().trimEnd('0').trimEnd('.')
        return "${trimmed.ifEmpty { "1" }}×"
    }

    /** Steps the rate (1× → 1.25× → … → 2× → 1×) and applies it live. */
    fun cycleSpeed(): Float = setSpeed(nextSpeed(desiredSpeed))

    /** Sets the rate everywhere: the stored preference and the loaded player. */
    fun setSpeed(speed: Float): Float {
        desiredSpeed = speed.coerceIn(SPEED_STEPS.first(), SPEED_STEPS.last())
        player?.let { applySpeed(it) }
        _state.value = _state.value.copy(speed = desiredSpeed)
        return desiredSpeed
    }

    private fun applySpeed(mediaPlayer: MediaPlayer) {
        runCatching {
            mediaPlayer.playbackParams = mediaPlayer.playbackParams.setSpeed(desiredSpeed)
        }.onFailure { Log.w(TAG, "could not set playback speed $desiredSpeed: ${it.message}") }
    }

    /**
     * Moves the loaded note to [positionMs], clamped to its length. Returns
     * false when [uri] is not the loaded note — [seekOrStart] is the entry
     * point a bubble that does not know which note is loaded should use.
     */
    fun seekTo(uri: String, positionMs: Int): Boolean {
        val current = player ?: return false
        if (_state.value.uri != uri) return false
        val duration = _state.value.durationMs
        val target = positionMs.coerceAtLeast(0).let { if (duration > 0) it.coerceAtMost(duration) else it }
        return runCatching {
            current.seekTo(target)
            _state.value = _state.value.copy(positionMs = target)
            true
        }.getOrDefault(false)
    }

    /** Seeks if [uri] is loaded; otherwise loads it and starts at [positionMs]. */
    fun seekOrStart(context: Context, uri: String, positionMs: Int) {
        if (!seekTo(uri, positionMs)) {
            pendingSeekMs = positionMs.coerceAtLeast(0)
            toggle(context, uri)
            // toggle() on the already-loaded note resumed it instead of
            // loading fresh; the seek below lands either way once prepared.
            if (_state.value.uri == uri && player != null) seekTo(uri, positionMs)
        }
    }

    /** Play, pause or switch to [uri]. */
    fun toggle(context: Context, uri: String) {
        val app = context.applicationContext
        val current = player
        if (current != null && _state.value.uri == uri) {
            if (current.isPlaying) {
                current.pause()
                _state.value = _state.value.copy(playing = false, positionMs = current.currentPosition)
                stopTicker()
            } else if (requestFocus(app)) {
                applySpeed(current)
                current.start()
                _state.value = _state.value.copy(playing = true)
                startTicker(current)
            }
            return
        }
        release()
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        _state.value = State(uri = uri, speed = desiredSpeed)
        try {
            mediaPlayer.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mediaPlayer.setDataSource(app, Uri.parse(uri))
            mediaPlayer.setOnPreparedListener { prepared ->
                applySpeed(prepared)
                durations[uri] = prepared.duration
                val seekTarget = pendingSeekMs
                pendingSeekMs = 0
                val startAt = if (prepared.duration > 0) {
                    seekTarget.coerceIn(0, prepared.duration)
                } else {
                    seekTarget.coerceAtLeast(0)
                }
                if (startAt > 0) runCatching { prepared.seekTo(startAt) }
                _state.value = State(
                    uri = uri,
                    playing = false,
                    positionMs = startAt,
                    durationMs = prepared.duration.coerceAtLeast(0),
                    speed = desiredSpeed
                )
                if (requestFocus(app)) {
                    prepared.start()
                    _state.value = _state.value.copy(playing = true)
                    startTicker(prepared)
                }
            }
            mediaPlayer.setOnCompletionListener { finished ->
                _state.value = _state.value.copy(
                    playing = false,
                    positionMs = finished.duration.coerceAtLeast(0)
                )
                stopTicker()
            }
            mediaPlayer.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "playback failed what=$what extra=$extra")
                release()
                true
            }
            mediaPlayer.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "could not open $uri: ${t.message}")
            release()
        }
    }

    /** Stops and releases the player without changing what the UI believes. */
    fun release() {
        stopTicker()
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
        abandonFocus()
        _state.value = _state.value.copy(playing = false, positionMs = 0)
    }

    /** A duration already measured for [uri], or 0. */
    fun cachedDuration(uri: String): Int = durations[uri] ?: 0

    /**
     * Reads a note's length without playing it, so its bubble can show `0:07`
     * before it is ever tapped. Kept off the main thread; the result is cached.
     */
    suspend fun measureDuration(context: Context, uri: String): Int {
        durations[uri]?.let { return it }
        val measured = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            val fromRetriever = try {
                retriever.setDataSource(context.applicationContext, Uri.parse(uri))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()?.toInt()
            } catch (t: Throwable) {
                Log.w(TAG, "could not read the length of $uri: ${t.message}")
                null
            } finally {
                runCatching { retriever.release() }
            }
            val measured = if (fromRetriever != null && fromRetriever > 0) {
                fromRetriever
            } else {
                extractorDurationMs(context, uri)
            }
            if (measured != null && measured > 0) {
                measured
            } else {
                MediaDuration.measureBlocking(context.applicationContext, uri)
            }
        } ?: return 0
        durations[uri] = measured
        return measured
    }

    /** Some devices (and the headless test runner) stub MediaMetadataRetriever
     *  while MediaExtractor still reports the track's container duration. */
    private fun extractorDurationMs(context: Context, uri: String): Int? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context.applicationContext, Uri.parse(uri), null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true &&
                    format.containsKey(MediaFormat.KEY_DURATION)
                ) {
                    val us = format.getLong(MediaFormat.KEY_DURATION)
                    if (us > 0L) return (us / 1000L).toInt()
                }
            }
            null
        } catch (t: Throwable) {
            Log.w(TAG, "could not extract the length of $uri: ${t.message}")
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun startTicker(mediaPlayer: MediaPlayer) {
        stopTicker()
        ticker = scope.launch {
            while (true) {
                delay(TICK_MS)
                if (!_state.value.playing) break
                val position = runCatching { mediaPlayer.currentPosition }.getOrDefault(0)
                _state.value = _state.value.copy(positionMs = position)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    private fun requestFocus(context: Context): Boolean {
        appContext = context.applicationContext
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    player?.let { if (it.isPlaying) it.pause() }
                    _state.value = _state.value.copy(playing = false)
                    stopTicker()
                }
            }
            .build()
            .also { focus = it }
        return manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val request = focus ?: return
        val manager = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        manager?.abandonAudioFocusRequest(request)
        focus = null
    }

    /** Only used to hand audio focus back; an application context cannot leak. */
    private var appContext: Context? = null

    private const val TAG = "VoicePlayback"
    private const val TICK_MS = 100L
}
