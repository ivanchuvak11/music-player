package com.musicplayer.android.core.audio

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.util.TreeSet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import com.musicplayer.android.core.download.TrackDownloadManager
import com.musicplayer.android.core.lyrics.AndroidAudioEnvelopeReader

/**
 * LRU [CacheEvictor] whose byte ceiling can be updated dynamically at runtime
 * and immediately evicts oldest spans when lowered.
 */
@OptIn(UnstableApi::class)
internal class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {

    private val lock = Any()
    private val maxBytesRef = AtomicLong(initialMaxBytes.coerceAtLeast(1L))
    private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
        val timestampCmp = lhs.lastTouchTimestamp.compareTo(rhs.lastTouchTimestamp)
        if (timestampCmp != 0) return@TreeSet timestampCmp
        val keyCmp = lhs.key.compareTo(rhs.key)
        if (keyCmp != 0) return@TreeSet keyCmp
        lhs.position.compareTo(rhs.position)
    }

    @Volatile
    private var currentSize: Long = 0L

    val maxBytes: Long
        get() = maxBytesRef.get()

    val trackedSizeBytes: Long
        get() = currentSize

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() {
        // No-op
    }

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
            evictCache(cache, length)
        }
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        synchronized(lock) {
            if (leastRecentlyUsed.add(span)) {
                currentSize += span.length
            }
        }
        evictCache(cache, 0L)
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        synchronized(lock) {
            if (leastRecentlyUsed.remove(span)) {
                currentSize = (currentSize - span.length).coerceAtLeast(0L)
            }
        }
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        synchronized(lock) {
            if (leastRecentlyUsed.remove(oldSpan)) {
                currentSize = (currentSize - oldSpan.length).coerceAtLeast(0L)
            }
            if (leastRecentlyUsed.add(newSpan)) {
                currentSize += newSpan.length
            }
        }
    }

    fun updateMaxBytes(cache: Cache?, newMaxBytes: Long) {
        maxBytesRef.set(newMaxBytes.coerceAtLeast(1L))
        if (cache != null) {
            evictCache(cache, 0L)
        }
    }

    private fun evictCache(cache: Cache, requiredSpace: Long) {
        val limit = maxBytesRef.get()
        while (true) {
            val oldest = synchronized(lock) {
                if (currentSize + requiredSpace <= limit || leastRecentlyUsed.isEmpty()) {
                    null
                } else {
                    leastRecentlyUsed.first().also { span ->
                        leastRecentlyUsed.remove(span)
                        currentSize = (currentSize - span.length).coerceAtLeast(0L)
                    }
                }
            } ?: break
            // Call into SimpleCache OUTSIDE our monitor to prevent AB-BA deadlocks.
            runCatching { cache.removeSpan(oldest) }
        }
    }
}

/**
 * Manages ExoPlayer SimpleCache for caching online audio streams and tracks locally.
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {
    private const val PREFS_NAME = "music_player_cache_prefs"
    private const val KEY_MAX_CACHE_MB = "max_cache_mb"
    private const val KEY_SC_LEGACY_PURGE_V1 = "sc_poisoned_cache_purged_v1"
    const val DEFAULT_CACHE_LIMIT_MB = 128
    val CACHE_LIMIT_OPTIONS_MB = listOf(50, 128, 256)

    private val cacheMaintenanceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AudioCacheMaintenance").apply { isDaemon = true }
    }

    private val LOCAL_SCHEMES = setOf("file", "content", "asset", "android.resource")

    internal fun shouldBypassCache(uriScheme: String?, key: String?, flags: Int): Boolean {
        val scheme = uriScheme?.lowercase()
        if (scheme in LOCAL_SCHEMES) return true
        if (key?.startsWith("radio_", ignoreCase = true) == true) return true
        if ((flags and DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN) != 0) return true
        return false
    }

    internal fun shouldBypassCache(dataSpec: DataSpec): Boolean =
        shouldBypassCache(dataSpec.uri.scheme, dataSpec.key, dataSpec.flags)

    private class RoutingCacheDataSource(
        private val upstream: DataSource,
        private val cached: DataSource
    ) : DataSource {
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
            cached.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val target = if (shouldBypassCache(dataSpec)) upstream else cached
            active = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return active?.read(buffer, offset, length) ?: -1
        }

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            val toClose = active
            active = null
            toClose?.close()
        }
    }

    @Volatile
    private var simpleCache: SimpleCache? = null
    @Volatile
    private var activeCacheDir: File? = null
    @Volatile
    private var activeEvictor: DynamicLruCacheEvictor? = null

    fun getMaxCacheLimitMb(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val stored = prefs.getInt(KEY_MAX_CACHE_MB, DEFAULT_CACHE_LIMIT_MB)
        return if (stored in CACHE_LIMIT_OPTIONS_MB) stored else DEFAULT_CACHE_LIMIT_MB
    }

    fun setMaxCacheLimitMb(context: Context, limitMb: Int) {
        val safeMb = if (limitMb in CACHE_LIMIT_OPTIONS_MB) limitMb else DEFAULT_CACHE_LIMIT_MB
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_MAX_CACHE_MB, safeMb).apply()
        val (cacheSnapshot, evictorSnapshot) = synchronized(this) { simpleCache to activeEvictor }
        val newLimitBytes = safeMb.toLong() * 1024L * 1024L
        if (evictorSnapshot != null) {
            cacheMaintenanceExecutor.execute {
                evictorSnapshot.updateMaxBytes(cacheSnapshot, newLimitBytes)
            }
        }
    }

    fun getOfflineTracksSizeBytes(context: Context): Long {
        val appContext = context.applicationContext
        return try {
            val dirs = buildList {
                add(TrackDownloadManager.getOfflineTracksDirectory(appContext))
                add(TrackDownloadManager.getOfflineCoversDirectory(appContext))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC)?.let { add(it) }
                }
            }.distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }

            dirs.sumOf { dir ->
                if (dir.exists()) {
                    dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.sumOf { it.length() }
                } else 0L
            }
        } catch (_: Exception) {
            0L
        }
    }

    fun cleanupOrphanTmpFiles(context: Context) {
        val appContext = context.applicationContext
        try {
            TrackDownloadManager.cleanupOrphanTempFiles(appContext)
            AndroidAudioEnvelopeReader.cleanupOrphanScanFiles(appContext)
        } catch (_: Throwable) {
            // Non-fatal
        }
    }

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        val appContext = context.applicationContext
        if (simpleCache == null) {
            val cacheDir = File(appContext.cacheDir, "media_cache")
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val maxCacheBytes = getMaxCacheLimitMb(appContext).toLong() * 1024L * 1024L
            val evictor = DynamicLruCacheEvictor(maxCacheBytes)
            val databaseProvider = StandaloneDatabaseProvider(appContext)
            try {
                simpleCache = SimpleCache(cacheDir, evictor, databaseProvider)
                activeCacheDir = cacheDir
                activeEvictor = evictor
            } catch (e: Exception) {
                e.printStackTrace()
                if (SimpleCache.isCacheFolderLocked(cacheDir)) {
                    val altCacheDir = File(appContext.cacheDir, "media_cache_alt")
                    if (!altCacheDir.exists()) altCacheDir.mkdirs()
                    simpleCache = SimpleCache(altCacheDir, evictor, databaseProvider)
                    activeCacheDir = altCacheDir
                    activeEvictor = evictor
                } else {
                    throw e
                }
            }
        }
        return simpleCache!!
    }

    fun buildCacheDataSourceFactory(context: Context): DataSource.Factory {
        val appContext = context.applicationContext
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)

        val defaultDataSourceFactory = DefaultDataSource.Factory(appContext, httpDataSourceFactory)

        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(getCache(appContext))
            .setUpstreamDataSourceFactory(defaultDataSourceFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return DataSource.Factory {
            RoutingCacheDataSource(
                upstream = defaultDataSourceFactory.createDataSource(),
                cached = cacheDataSourceFactory.createDataSource()
            )
        }
    }

    fun isTrackCached(context: Context, audioUrl: String): Boolean {
        return try {
            val cache = getCache(context.applicationContext)
            cache.getCachedSpans(audioUrl).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun dirSizeBytes(dir: File): Long =
        if (dir.exists()) dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L

    fun getCacheSizeBytes(context: Context): Long {
        val appContext = context.applicationContext
        val primaryDir = File(appContext.cacheDir, "media_cache")
        val altDir = File(appContext.cacheDir, "media_cache_alt")
        return try {
            val cache = simpleCache
            if (cache != null) {
                val inactiveDir = if (activeCacheDir?.name == "media_cache_alt") primaryDir else altDir
                cache.cacheSpace.coerceAtLeast(0L) + dirSizeBytes(inactiveDir)
            } else {
                dirSizeBytes(primaryDir) + dirSizeBytes(altDir)
            }
        } catch (_: Exception) {
            dirSizeBytes(primaryDir) + dirSizeBytes(altDir)
        }
    }

    @Synchronized
    fun clearCache(context: Context) {
        val appContext = context.applicationContext
        val primaryDir = File(appContext.cacheDir, "media_cache")
        val altDir = File(appContext.cacheDir, "media_cache_alt")
        try {
            val cache = simpleCache
            if (cache != null) {
                val keys = cache.keys.toList()
                for (key in keys) {
                    try { cache.removeResource(key) } catch (e: Exception) { e.printStackTrace() }
                }
                val inactiveDir = if (activeCacheDir?.name == "media_cache_alt") primaryDir else altDir
                if (inactiveDir.exists()) inactiveDir.deleteRecursively()
            } else {
                if (primaryDir.exists()) primaryDir.deleteRecursively()
                if (altDir.exists()) altDir.deleteRecursively()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    @Synchronized
    fun evictKey(context: Context, key: String) {
        if (key.isBlank()) return
        runCatching {
            val cache = getCache(context.applicationContext)
            cache.removeResource(key)
        }
    }

    /**
     * One-time legacy cleanup for stale `#EXTM3U` entries written under `soundcloud_*` keys
     * by older app versions. Subsequent service restarts skip this to preserve valid cached audio.
     */
    @Synchronized
    fun evictSoundCloudPoisonedCache(context: Context) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SC_LEGACY_PURGE_V1, false)) {
            return
        }
        runCatching {
            val cache = getCache(appContext)
            val scKeys = cache.keys.filter { it.startsWith("soundcloud_") }
            for (key in scKeys) {
                runCatching { cache.removeResource(key) }
            }
            prefs.edit().putBoolean(KEY_SC_LEGACY_PURGE_V1, true).apply()
        }
    }

    @Synchronized
    fun releaseCache() {
        simpleCache?.release()
        simpleCache = null
        activeCacheDir = null
        activeEvictor = null
    }
}

internal fun deferredAudioSource(build: () -> DataSource.Factory): DataSource.Factory {
    val delegate by lazy(build)
    return DataSource.Factory { delegate.createDataSource() }
}
