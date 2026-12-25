package com.anindra.messages.voice

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Last-resort duration reader for the stripped MediaMetadataRetriever /
 * MediaExtractor environments (headless runners and a few vendor ROMs) that
 * still expose the file bytes. Parses the common containers used for voice
 * notes and MMS audio directly.
 */
internal object MediaDuration {
    private const val MAX_BYTES = 4 * 1024 * 1024

    suspend fun measure(context: Context, uri: String): Int =
        withContext(Dispatchers.IO) { measureBlocking(context, uri) }

    fun measureBlocking(context: Context, uri: String): Int =
        readBytes(context, uri)?.let { parse(it) } ?: 0

    internal fun readBytes(context: Context, uri: String): ByteArray? = runCatching {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (total < MAX_BYTES) {
                val read = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - total))
                if (read < 0) break
                out.write(buffer, 0, read)
                total += read
            }
            out.toByteArray()
        }
    }.getOrNull()

    internal fun parse(bytes: ByteArray): Int? =
        parseMp4(bytes) ?: parseWav(bytes) ?: parseMp3(bytes)

    private fun parseMp4(bytes: ByteArray): Int? {
        if (bytes.size < 16) return null
        if (!tag(bytes, 4, "ftyp") && !tag(bytes, 4, "moov") && !tag(bytes, 4, "free") && !tag(bytes, 4, "wide")) return null
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val size32 = readBEInt(bytes, pos).toLong() and 0xFFFFFFFFL
            val type = String(bytes, pos + 4, 4, StandardCharsets.US_ASCII)
            val header: Int
            val boxSize: Long
            when {
                size32 == 1L -> {
                    if (pos + 16 > bytes.size) return null
                    boxSize = readBELong(bytes, pos + 8)
                    header = 16
                }
                size32 == 0L -> {
                    boxSize = (bytes.size - pos).toLong()
                    header = 8
                }
                else -> {
                    boxSize = size32
                    header = 8
                }
            }
            if (boxSize < header) return null
            val end = (pos + boxSize).coerceAtMost(bytes.size.toLong()).toInt()
            if (type == "moov") return findMvhd(bytes, pos + header, end)
            val next = (pos + boxSize).toInt()
            if (next <= pos) break
            pos = next
        }
        return null
    }

    private fun findMvhd(bytes: ByteArray, start: Int, end: Int): Int? {
        var pos = start
        while (pos + 8 <= end) {
            val size = readBEInt(bytes, pos).toLong() and 0xFFFFFFFFL
            val type = String(bytes, pos + 4, 4, StandardCharsets.US_ASCII)
            val boxSize = if (size == 0L) (end - pos).toLong() else size
            if (boxSize < 8 || pos + boxSize > end) return null
            if (type == "mvhd") {
                val content = pos + 8
                val version = bytes[content].toInt() and 0xFF
                val timescale: Long
                val duration: Long
                if (version == 1) {
                    if (content + 32 > pos + boxSize) return null
                    timescale = readBEInt(bytes, content + 20).toLong() and 0xFFFFFFFFL
                    duration = readBELong(bytes, content + 24)
                } else {
                    if (content + 20 > pos + boxSize) return null
                    timescale = readBEInt(bytes, content + 12).toLong() and 0xFFFFFFFFL
                    duration = readBEInt(bytes, content + 16).toLong() and 0xFFFFFFFFL
                }
                if (timescale > 0 && duration > 0) {
                    return ((duration * 1000) / timescale).toInt().coerceAtLeast(1)
                }
                return null
            }
            pos += boxSize.toInt()
        }
        return null
    }

    private fun parseWav(bytes: ByteArray): Int? {
        if (bytes.size < 12 || !tag(bytes, 0, "RIFF") || !tag(bytes, 8, "WAVE")) return null
        var pos = 12
        var byteRate = 0L
        var dataSize = 0L
        while (pos + 8 <= bytes.size) {
            val size = readLEInt(bytes, pos + 4).toLong() and 0xFFFFFFFFL
            val chunk = String(bytes, pos, 4, StandardCharsets.US_ASCII)
            val body = pos + 8
            if (chunk == "fmt " && body + 16 <= bytes.size) {
                byteRate = readLEInt(bytes, body + 8).toLong() and 0xFFFFFFFFL
            } else if (chunk == "data") {
                dataSize = if (size > 0) size.coerceAtMost((bytes.size - body).toLong()) else (bytes.size - body).toLong()
                break
            }
            val next = body + size + (size and 1L)
            if (next <= pos) break
            pos = next.toInt().coerceAtMost(bytes.size)
        }
        if (byteRate > 0 && dataSize > 0) {
            return ((dataSize * 1000) / byteRate).toInt().coerceAtLeast(1)
        }
        return null
    }

    private fun parseMp3(bytes: ByteArray): Int? {
        var start = 0
        while (start + 10 <= bytes.size && tag(bytes, start, "ID3")) {
            val size = ((bytes[start + 6].toInt() and 0x7F) shl 21) or
                ((bytes[start + 7].toInt() and 0x7F) shl 14) or
                ((bytes[start + 8].toInt() and 0x7F) shl 7) or
                (bytes[start + 9].toInt() and 0x7F)
            start += 10 + size
        }
        if (start >= bytes.size) return null
        var frame = start
        while (frame + 4 <= bytes.size) {
            val b0 = bytes[frame].toInt() and 0xFF
            val b1 = bytes[frame + 1].toInt() and 0xFF
            val b2 = bytes[frame + 2].toInt() and 0xFF
            val b3 = bytes[frame + 3].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                val parsed = parseMp3Frame(bytes, frame, b1, b2, b3)
                if (parsed != null) return parsed
            }
            frame++
        }
        return null
    }

    private fun parseMp3Frame(bytes: ByteArray, frame: Int, b1: Int, b2: Int, b3: Int): Int? {
        val versionBits = (b1 shr 3) and 3
        val layerBits = (b1 shr 1) and 3
        val bitrateIndex = (b2 shr 4) and 0xF
        val sampleRateIndex = (b2 shr 2) and 3
        if (versionBits == 1 || layerBits == 0 || bitrateIndex == 0 || bitrateIndex == 0xF || sampleRateIndex == 3) return null
        val mpeg1 = versionBits == 3
        val layer = when (layerBits) {
            3 -> 1
            2 -> 2
            else -> 3
        }
        val bitratesMpeg1 = when (layer) {
            1 -> intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448)
            2 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
            else -> intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
        }
        val bitratesMpeg2 = when (layer) {
            1 -> intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
            else -> intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        }
        val bitrate = (if (mpeg1) bitratesMpeg1 else bitratesMpeg2)[bitrateIndex]
        if (bitrate <= 0) return null
        val sampleRates = when (versionBits) {
            3 -> intArrayOf(44100, 48000, 32000)
            2 -> intArrayOf(22050, 24000, 16000)
            0 -> intArrayOf(11025, 12000, 8000)
            else -> return null
        }
        val sampleRate = sampleRates[sampleRateIndex]
        val samplesPerFrame = when (layer) {
            1 -> 384
            2 -> 1152
            else -> if (mpeg1) 1152 else 576
        }
        val padding = (b2 shr 1) and 1
        val frameLength = when (layer) {
            1 -> (12 * bitrate * 1000 / sampleRate + padding) * 4
            2 -> 144 * bitrate * 1000 / sampleRate + padding
            else -> (if (mpeg1) 144 else 72) * bitrate * 1000 / sampleRate + padding
        }.coerceAtLeast(1)
        val protectionBit = b1 and 1
        val channelMode = (b3 shr 6) and 3
        val sideInfo = when {
            layer != 3 -> 0
            mpeg1 -> if (channelMode == 3) 17 else 32
            else -> if (channelMode == 3) 9 else 17
        }
        val xingPos = frame + 4 + (if (protectionBit == 0) 2 else 0) + sideInfo
        if (xingPos + 12 <= bytes.size) {
            val marker = String(bytes, xingPos, 4, StandardCharsets.US_ASCII)
            if (marker == "Xing" || marker == "Info") {
                val flags = readBEInt(bytes, xingPos + 4)
                if ((flags and 1) != 0) {
                    val frames = readBEInt(bytes, xingPos + 8).toLong() and 0xFFFFFFFFL
                    if (frames > 0) {
                        return ((frames * samplesPerFrame * 1000) / sampleRate).toInt().coerceAtLeast(1)
                    }
                }
            }
        }
        var end = bytes.size
        if (end >= 128 && tag(bytes, end - 128, "TAG")) end -= 128
        val audioBytes = end - frame
        if (audioBytes <= 0) return null
        return ((audioBytes.toLong() * 8) / bitrate).toInt().coerceAtLeast(1)
    }

    private fun tag(bytes: ByteArray, offset: Int, value: String): Boolean {
        if (offset < 0 || offset + value.length > bytes.size) return false
        for (i in value.indices) {
            if ((bytes[offset + i].toInt() and 0xFF) != value[i].code) return false
        }
        return true
    }

    private fun readBEInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun readBELong(bytes: ByteArray, offset: Int): Long =
        ((readBEInt(bytes, offset).toLong() and 0xFFFFFFFFL) shl 32) or
            (readBEInt(bytes, offset + 4).toLong() and 0xFFFFFFFFL)

    private fun readLEInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
