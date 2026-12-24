package com.anindra.messages.ci

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-Droid shows `featureGraphic.png` as the banner above the app description,
 * but only when fdroidserver finds it in the en-US fallback folder, and it
 * publishes whatever it reads there — no resize, no crop, and a file it cannot
 * decode is dropped without a build failure. The banner therefore has to be
 * landscape and sane-sized at commit time, which is what this test holds.
 */
class FeatureGraphicTest {

    private val graphic: File by lazy {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "fastlane/metadata/android/en-US/images") }
            .firstOrNull { it.isDirectory }
            ?: error("fastlane images directory not found")
        File(dir, "featureGraphic.png")
    }

    @Test
    fun theBannerSitsInTheFallbackLocale() {
        assertTrue(
            "F-Droid reads the banner from en-US/images/featureGraphic.png: $graphic",
            graphic.isFile
        )
    }

    @Test
    fun theBannerIsALandscapePng() {
        val header = graphic.readBytes()
        assertTrue("${graphic.name} is not a PNG", header.size > 24 && header.startsWithPng())
        assertEquals("${graphic.name} must be the 1024x500 client banner", 1024 to 500, header.pngSize())
    }

    @Test
    fun theBannerStaysLean() {
        // It ships in the metadata repo next to the description, not in the APK,
        // but every mirror carries it, so keep it a few tens of KB.
        assertTrue("${graphic.name} is ${graphic.length()} bytes", graphic.length() < 256_000)
    }

    private fun ByteArray.startsWithPng() =
        this[0] == 0x89.toByte() && this[1] == 'P'.code.toByte() &&
            this[2] == 'N'.code.toByte() && this[3] == 'G'.code.toByte()

    private fun ByteArray.pngSize(): Pair<Int, Int> = intAt(16) to intAt(20)

    private fun ByteArray.intAt(at: Int): Int =
        (this[at].toInt() and 0xFF shl 24) or (this[at + 1].toInt() and 0xFF shl 16) or
            (this[at + 2].toInt() and 0xFF shl 8) or (this[at + 3].toInt() and 0xFF)
}
