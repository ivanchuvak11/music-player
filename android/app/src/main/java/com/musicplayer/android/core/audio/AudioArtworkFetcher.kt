package com.musicplayer.android.core.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.Dimension
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * High-performance Coil Fetcher for local audio artwork thumbnails.
 *
 * Prevents UI jank, thread starvation, and decoder thrashing by:
 * 1. Fast-checking a thread-safe cache for audio files without artwork.
 * 2. Utilizing hardware-accelerated [android.content.ContentResolver.loadThumbnail] on Android 10+ (API 29+).
 * 3. Falling back safely to [MediaMetadataRetriever] for ID3 embedded pictures.
 * 4. Supplying a transparent 1x1 bitmap placeholder that Coil caches in [coil.memory.MemoryCache],
 *    guaranteeing 0ms memory hits on subsequent fast scrolls and flings.
 */
class AudioArtworkFetcher(
    private val context: Context,
    private val data: Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val uriKey = data.toString()

        // 1. Fast-path: Already confirmed to have no artwork -> return cached transparent bitmap
        if (isCachedAsMissing(uriKey)) {
            return@withContext DrawableResult(
                drawable = BitmapDrawable(context.resources, transparentBitmap),
                isSampled = false,
                dataSource = DataSource.MEMORY
            )
        }

        var bitmap: Bitmap? = null
        var wasSampled = false
        var hadTransientReadError = false
        val reqWidth = (options.size.width as? Dimension.Pixels)?.px ?: 256
        val reqHeight = (options.size.height as? Dimension.Pixels)?.px ?: 256
        val reqSize = maxOf(reqWidth, reqHeight).coerceIn(144, 960)

        // 2. Hardware-accelerated thumbnail on Android 10+ (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && data.scheme == "content") {
            try {
                // If it's a MediaStore media uri, loadThumbnail extracts/retrieves cached thumbnail
                if (!uriKey.contains("albumart")) {
                    bitmap = context.contentResolver.loadThumbnail(data, Size(reqSize, reqSize), null)
                    wasSampled = reqSize < 960
                }
            } catch (_: Exception) {
                bitmap = null
            }
        }

        // 2b. Legacy albumart content uri attempt (bounded read)
        if (bitmap == null && uriKey.contains("albumart")) {
            try {
                val rawBytes = context.contentResolver.openInputStream(data)?.use { stream ->
                    com.musicplayer.android.core.network.BoundedHttpReader.readBytesLimited(
                        stream,
                        MAX_ARTWORK_INPUT_BYTES
                    )
                }
                if (rawBytes != null) {
                    val (decoded, sampled) = decodeSampledBitmap(rawBytes, reqSize)
                    bitmap = decoded
                    wasSampled = sampled
                }
            } catch (e: Exception) {
                if (e !is java.io.FileNotFoundException) {
                    hadTransientReadError = true
                }
                bitmap = null
            }
        }

        // 3. Fallback: MediaMetadataRetriever guarded by a semaphore to avoid disk/decoder thrashing on fast flings
        if (bitmap == null) {
            retrieverSemaphore.withPermit {
                val retriever = MediaMetadataRetriever()
                try {
                    if (data.scheme == "content") {
                        retriever.setDataSource(context, data)
                    } else if (data.scheme == "file" || data.path != null) {
                        retriever.setDataSource(data.path)
                    }
                    val rawPicture = retriever.embeddedPicture
                    if (rawPicture != null) {
                        val (decoded, sampled) = decodeSampledBitmap(rawPicture, reqSize)
                        bitmap = decoded
                        wasSampled = sampled
                    }
                } catch (_: Exception) {
                    hadTransientReadError = true
                    bitmap = null
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        // 4. Return result
        if (bitmap != null) {
            DrawableResult(
                drawable = BitmapDrawable(context.resources, bitmap),
                isSampled = wasSampled,
                dataSource = DataSource.DISK
            )
        } else {
            // Only cache confirmed-absent artwork; transient read/IO errors must stay retryable
            recordMissingIfConfirmed(uriKey, hadTransientReadError)
            DrawableResult(
                drawable = BitmapDrawable(context.resources, transparentBitmap),
                isSampled = false,
                dataSource = DataSource.MEMORY
            )
        }
    }

    private fun decodeSampledBitmap(rawBytes: ByteArray, reqSize: Int): Pair<Bitmap?, Boolean> {
        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOptions)

        val inSample = computeInSampleSize(boundsOptions.outWidth, boundsOptions.outHeight, reqSize)

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = inSample
            inPreferredConfig = if (reqSize <= 256) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOptions) to (inSample > 1)
    }

    class Factory(private val context: Context) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (!isAudioMediaUri(data)) return null
            return AudioArtworkFetcher(context, data, options)
        }

        private fun isAudioMediaUri(uri: Uri): Boolean {
            val scheme = uri.scheme ?: return false
            val uriStr = uri.toString()

            if (scheme == "content") {
                val authority = uri.authority.orEmpty()
                return (authority == "media" || authority.contains("media")) &&
                    (uriStr.contains("audio") || uriStr.contains("albumart"))
            }

            if (scheme == "file") {
                val path = uri.path?.lowercase().orEmpty()
                return path.endsWith(".mp3") ||
                    path.endsWith(".m4a") ||
                    path.endsWith(".flac") ||
                    path.endsWith(".ogg") ||
                    path.endsWith(".opus") ||
                    path.endsWith(".wav") ||
                    path.endsWith(".aac") ||
                    path.endsWith(".wma")
            }

            return false
        }
    }

    companion object {
        private val retrieverSemaphore = Semaphore(2)
        private const val MAX_MISSING_CACHE_SIZE = 500
        private const val MAX_ARTWORK_INPUT_BYTES = 8L * 1024L * 1024L
        private const val CONFIRMED_MISSING_TTL_MS = 10L * 60L * 1000L
        private val missingArtworkCache = ConcurrentHashMap<String, Long>()

        private val transparentBitmap: Bitmap by lazy {
            Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8)
        }

        internal fun isCachedAsMissing(uriKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            val expiresAt = missingArtworkCache[uriKey] ?: return false
            if (expiresAt > nowMs) return true
            missingArtworkCache.remove(uriKey, expiresAt)
            return false
        }

        internal fun recordMissingIfConfirmed(
            uriKey: String,
            hadTransientError: Boolean,
            nowMs: Long = System.currentTimeMillis()
        ) {
            if (hadTransientError) return
            if (missingArtworkCache.size >= MAX_MISSING_CACHE_SIZE) {
                missingArtworkCache.entries.removeIf { it.value <= nowMs }
                if (missingArtworkCache.size >= MAX_MISSING_CACHE_SIZE) {
                    missingArtworkCache.clear()
                }
            }
            missingArtworkCache[uriKey] = nowMs + CONFIRMED_MISSING_TTL_MS
        }

        internal fun computeInSampleSize(outWidth: Int, outHeight: Int, reqSize: Int): Int {
            if (outWidth <= 0 || outHeight <= 0 || reqSize <= 0) return 1
            var inSample = 1
            val maxTargetDim = reqSize * 2
            while (
                ((outHeight / 2) / inSample >= reqSize && (outWidth / 2) / inSample >= reqSize) ||
                (outWidth / inSample > maxTargetDim) ||
                (outHeight / inSample > maxTargetDim)
            ) {
                inSample *= 2
            }
            return inSample
        }

        fun clearCache() {
            missingArtworkCache.clear()
        }
    }
}
