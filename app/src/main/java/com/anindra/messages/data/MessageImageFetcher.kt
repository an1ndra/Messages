package com.anindra.messages.data

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/**
 * Coil fetchers for the two provider-backed images the app shows (#596
 * follow-up).
 *
 * Neither is a file or a network response, so Coil's default
 * [coil3.fetch.ContentUriFetcher] re-reads and re-decodes them on every cold
 * start and every memory-cache eviction:
 *
 *  - a contact's `photo_uri` is the **full-size** photo blob; the Contacts
 *    provider re-encodes it for each open. Reading [ContactsContract.Contacts.openContactPhotoInputStream]
 *    with `preferHighRes = false` gets the provider's thumbnail instead.
 *  - `content://mms/part/<id>` lives in the system MMS provider. The part never
 *    changes once written, so its bytes are copied to the app cache the first
 *    time and served from there afterwards.
 *
 * Both paths log `ImageFetch` with the kind and whether the bytes came from the
 * cache, so a regression script can assert the wiring without a screenshot.
 */
internal object MessageImageFetcher : Fetcher.Factory<CoilUri> {

    const val TAG = "ImageFetch"

    override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
        val uri = data.toAndroidUri()
        return when {
            // Only pictures belong in the image cache: a video or audio part
            // would be a whole file copied to disk for a frame that is decoded
            // by MediaMetadataRetriever/MediaPlayer, not by Coil.
            isMmsPart(uri.toString()) &&
                options.context.contentResolver.getType(uri)?.startsWith("image/") == true ->
                MmsPartFetcher(uri, options)
            isContactPhoto(uri.toString()) -> ContactPhotoFetcher(uri, options)
            // No-network pin-out: this app has no INTERNET permission and no
            // network fetcher may be on the loader's classpath (see the
            // Lane 1 integrator note on excluding coil-network-okhttp). A
            // remote model must fail here rather than fall through to any
            // default fetcher a future dependency might register.
            uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true) -> NetworkBlockedFetcher
            else -> null
        }
    }

    /** Refuses remote models outright; never opens a socket. */
    private object NetworkBlockedFetcher : Fetcher {
        override suspend fun fetch(): FetchResult? = null
    }

    /** `content://mms/part/<id>` — immutable once the part exists. */
    internal fun isMmsPart(uri: String): Boolean {
        val parsed = runCatching { java.net.URI(uri) }.getOrNull() ?: return false
        val segments = parsed.path?.trim('/')?.split('/') ?: return false
        return parsed.scheme == "content" &&
            parsed.authority == "mms" &&
            segments.firstOrNull() == "part" &&
            segments.size >= 2
    }

    /** `content://<contacts authority>/contacts/<id>/photo`. */
    internal fun isContactPhoto(uri: String): Boolean {
        val parsed = runCatching { java.net.URI(uri) }.getOrNull() ?: return false
        val segments = parsed.path?.trim('/')?.split('/') ?: return false
        return parsed.scheme == "content" &&
            segments.size == 3 &&
            segments[0] == "contacts" &&
            segments[1].toLongOrNull() != null &&
            segments[2] == "photo"
    }

    internal fun mmsCacheFile(cacheDir: File, partId: String): File =
        File(File(cacheDir, "image_source"), "mms_part_$partId")

    /** `contact_<contactId>_<photoId>`, so a new photo is a new cache entry. */
    internal fun contactCacheFile(cacheDir: File, contactId: String, version: String?): File =
        File(File(cacheDir, "image_source"), "contact_${contactId}_${version ?: "0"}")

    /** Old parts are not needed once the message is read; keep the folder bounded. */
    internal fun pruneCache(dir: File, maxBytes: Long = MAX_CACHE_BYTES) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes) break
            total -= file.length()
            file.delete()
        }
    }

    private const val MAX_CACHE_BYTES = 64L * 1024 * 1024

    private class MmsPartFetcher(
        private val uri: Uri,
        private val options: Options
    ) : Fetcher {

        override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
            val context = options.context
            val partId = uri.pathSegments.getOrNull(1) ?: return@withContext null
            val file = mmsCacheFile(context.cacheDir, partId)
            val started = System.currentTimeMillis()
            val cached = file.isFile && file.length() > 0
            if (!cached) {
                file.parentFile?.mkdirs()
                val temp = File.createTempFile("mms_part_$partId", ".tmp", file.parentFile)
                try {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: return@withContext null
                    stream.use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
                    temp.renameTo(file)
                } finally {
                    temp.delete()
                }
                pruneCache(file.parentFile ?: return@withContext null)
            }
            if (!file.isFile || file.length() == 0L) return@withContext null
            android.util.Log.d(
                TAG,
                "kind=mms part=$partId cached=$cached bytes=${file.length()} " +
                    "ms=${System.currentTimeMillis() - started}"
            )
            SourceFetchResult(
                source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
                mimeType = context.contentResolver.getType(uri),
                dataSource = DataSource.DISK
            )
        }
    }

    private class ContactPhotoFetcher(
        private val uri: Uri,
        private val options: Options
    ) : Fetcher {

        override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
            val context = options.context
            val started = System.currentTimeMillis()
            val file = contactCacheFile(
                context.cacheDir,
                uri.pathSegments[1],
                // The fragment also carries the store revision (`58-r3`) so
                // Coil's key changes on a contacts edit; the disk file is keyed
                // by the provider's photo id alone, so a resume reuses it.
                uri.fragment?.removePrefix("v=")?.substringBefore("-r")
            )
            val cached = file.isFile && file.length() > 0
            if (!cached) {
                val thumbnail = runCatching {
                    ContactsContract.Contacts.openContactPhotoInputStream(
                        context.contentResolver,
                        contactUri(uri),
                        false
                    )
                }.getOrNull()
                val stream = thumbnail ?: runCatching {
                    context.contentResolver.openInputStream(uri)
                }.getOrNull()
                    ?: return@withContext null
                file.parentFile?.mkdirs()
                val temp = File.createTempFile("contact_", ".tmp", file.parentFile)
                try {
                    stream.use { input -> temp.outputStream().use { out -> input.copyTo(out) } }
                    temp.renameTo(file)
                } finally {
                    temp.delete()
                }
                pruneCache(file.parentFile ?: return@withContext null)
            }
            if (!file.isFile || file.length() == 0L) return@withContext null
            android.util.Log.d(
                TAG,
                "kind=contact cached=$cached bytes=${file.length()} " +
                    "ms=${System.currentTimeMillis() - started}"
            )
            SourceFetchResult(
                source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
                mimeType = "image/*",
                dataSource = DataSource.DISK
            )
        }

        /** `contacts/<id>/photo` -> `contacts/<id>`, keeping the URI's authority. */
        private fun contactUri(photoUri: Uri): Uri = Uri.Builder()
            .scheme("content")
            .authority(photoUri.authority)
            .appendPath("contacts")
            .appendPath(photoUri.pathSegments[1])
            .build()
    }
}
