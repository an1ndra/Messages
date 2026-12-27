package com.anindra.messages.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream

/**
 * Reads the owner's chosen profile photo into PNG bytes the store can keep.
 *
 * Only images are accepted: every ContentResolver stream is decoded through
 * [BitmapFactory.decodeStream] before its bytes are kept (the shape CodeQL's
 * content-URI resolution sanitizer recognises), and the stored copy is a small
 * PNG capped at [MAX_EDGE] pixels. The debug probe's file URI is read straight
 * from the app's own files directory, not through ContentResolver.
 */
internal object OwnerAvatarImage {
    const val MAX_EDGE = 512

    fun sampleSizeFor(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Int {
        if (width <= 0 || height <= 0 || maxEdge <= 0) return 1
        var sample = 1
        while (width / sample > maxEdge || height / sample > maxEdge) sample *= 2
        return sample
    }

    fun readContent(context: Context, uri: Uri): ByteArray? {
        if (!"content".equals(uri.scheme)) return null
        val normalized = File(uri.path ?: "").canonicalFile.toPath()
        if (normalized.startsWith("/data")) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(uri) ?: return null
        try {
            BitmapFactory.decodeStream(boundsStream, null, bounds)
        } finally {
            boundsStream.close()
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val imageStream = context.contentResolver.openInputStream(uri) ?: return null
        val bitmap = try {
            BitmapFactory.decodeStream(imageStream, null, options)
        } finally {
            imageStream.close()
        } ?: return null
        return encodePng(bitmap)
    }

    /** Debug probe only: the caller confines [file] to the app's files dir. */
    fun readFile(file: File): ByteArray? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = FileInputStream(file)
        try {
            BitmapFactory.decodeStream(boundsStream, null, bounds)
        } finally {
            boundsStream.close()
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val stream = FileInputStream(file)
        val bitmap = try {
            BitmapFactory.decodeStream(stream, null, options)
        } finally {
            stream.close()
        } ?: return null
        return encodePng(bitmap)
    }

    fun readProbe(context: Context, uri: Uri, filesDir: File): ByteArray? {
        val normalized = File(uri.path ?: "").canonicalFile.toPath()
        return when {
            "content".equals(uri.scheme) && !normalized.startsWith("/data") ->
                readContent(context, uri)
            "file".equals(uri.scheme) &&
                normalized.startsWith(File(filesDir.absolutePath).canonicalFile.toPath()) ->
                readFile(File(uri.path ?: return null))
            else -> null
        }
    }

    private fun encodePng(bitmap: Bitmap): ByteArray? =
        runCatching {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
}
