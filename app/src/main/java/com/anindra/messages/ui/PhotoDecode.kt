package com.anindra.messages.ui

object PhotoDecode {
    /** Power-of-two downsample so the decoded image is about 2x the requested size. */
    fun sampleSize(width: Int, height: Int, reqPx: Int): Int {
        if (width <= 0 || height <= 0 || reqPx <= 0) return 1
        var sample = 1
        while (width / sample > reqPx * 2 || height / sample > reqPx * 2) sample *= 2
        return sample
    }

    /** Power-of-two sample so the longest decoded side is at most [maxPx]. */
    fun sampleSizeForLongestSide(width: Int, height: Int, maxPx: Int): Int {
        if (width <= 0 || height <= 0 || maxPx <= 0) return 1
        var sample = 1
        while (maxOf(width, height) / sample > maxPx) sample *= 2
        return sample
    }

    /** Size [width]x[height] scaled so the longest side is at most [maxPx]. */
    fun scaledSize(width: Int, height: Int, maxPx: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxPx <= 0) return width to height
        val longest = maxOf(width, height)
        if (longest <= maxPx) return width to height
        val scale = maxPx.toFloat() / longest
        return (width * scale).toInt().coerceAtLeast(1) to
            (height * scale).toInt().coerceAtLeast(1)
    }

    /** Pixel stride that shrinks a [width]x[height] image to about [targetMaxPx]. */
    fun fingerprintStride(width: Int, height: Int, targetMaxPx: Int = 32): Int {
        if (width <= 0 || height <= 0 || targetMaxPx <= 0) return 1
        val longest = maxOf(width, height)
        return ((longest + targetMaxPx - 1) / targetMaxPx).coerceAtLeast(1)
    }

    /**
     * Deterministic hash over every [stride]-th pixel of a row-major ARGB
     * buffer. Fingerprinting a downscaled frame (or a strided view of one)
     * avoids allocating and hashing the full-resolution pixel array.
     */
    fun fingerprint(pixels: IntArray, width: Int, height: Int, stride: Int = 1): Int {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return java.util.Arrays.hashCode(pixels)
        }
        val step = stride.coerceAtLeast(1)
        var result = width * 31 + height
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                result = 31 * result + pixels[y * width + x]
                x += step
            }
            y += step
        }
        return result
    }

    /** Bytes occupied by a [width]x[height] bitmap, overflow-safe. */
    fun bitmapBytes(width: Int, height: Int, bytesPerPixel: Int = 4): Long {
        if (width <= 0 || height <= 0 || bytesPerPixel <= 0) return 0L
        return width.toLong() * height.toLong() * bytesPerPixel.toLong()
    }
}
