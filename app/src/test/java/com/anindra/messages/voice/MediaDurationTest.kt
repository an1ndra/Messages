package com.anindra.messages.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaDurationTest {
    @Test
    fun readsMp3DurationWithoutMediaExtractor() {
        val bytes = ByteArray(64_000) { 0 }
        bytes[0] = 0xFF.toByte()
        bytes[1] = 0xFB.toByte()
        bytes[2] = 0x50.toByte()
        bytes[3] = 0xC0.toByte()
        assertEquals(8000, MediaDuration.parse(bytes))
    }

    @Test
    fun skipsId3TagBeforeMp3Frames() {
        val bytes = ByteArray(64_000) { 0 }
        bytes[0] = 'I'.code.toByte()
        bytes[1] = 'D'.code.toByte()
        bytes[2] = '3'.code.toByte()
        val frame = 20
        bytes[frame] = 0xFF.toByte()
        bytes[frame + 1] = 0xFB.toByte()
        bytes[frame + 2] = 0x50.toByte()
        bytes[frame + 3] = 0xC0.toByte()
        assertEquals((64_000 - frame) / 8, MediaDuration.parse(bytes))
    }

    @Test
    fun readsMp4MvhdDuration() {
        val timescale = 1000
        val duration = 4280
        val mvhd = ByteBuffer.allocate(8 + 24).order(ByteOrder.BIG_ENDIAN)
            .putInt(32).put("mvhd".toByteArray())
            .putInt(0).putInt(0).putInt(0).putInt(timescale).putInt(duration)
            .array()
        val moov = ByteBuffer.allocate(8 + mvhd.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(8 + mvhd.size).put("moov".toByteArray())
            .put(mvhd)
            .array()
        val ftyp = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
            .putInt(12).put("ftyp".toByteArray()).putInt(0x4D344120)
            .array()
        val bytes = ftyp + moov
        assertEquals(4280, MediaDuration.parse(bytes))
    }

    @Test
    fun readsWavDuration() {
        val byteRate = 16_000
        val data = 4_000
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
            .put("fmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(byteRate).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(data)
            .array()
        val bytes = header + ByteArray(data)
        assertEquals(250, MediaDuration.parse(bytes))
    }

    @Test
    fun rejectsUnrecognisedBytes() {
        assertNull(MediaDuration.parse("not audio".toByteArray()))
    }
}
