package com.musicplayer.android.core.charts

import android.content.Context
import android.content.SharedPreferences
import com.musicplayer.android.core.network.ServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal interface ChartCache {
    fun read(key: ChartKey): CachedChart?
    fun write(key: ChartKey, value: CachedChart)
    fun remove(key: ChartKey)
}

internal class ChartsRepository(
    private val cache: ChartCache,
    private val fetch: suspend (ChartKey) -> ChartSnapshot,
    private val now: () -> Long = System::currentTimeMillis
) {
    suspend fun cached(key: ChartKey): ChartSnapshot? = withContext(Dispatchers.IO) {
        staleChart(cache.read(key), key, now())
    }

    suspend fun refresh(key: ChartKey): ChartSnapshot = withContext(Dispatchers.IO) {
        try {
            val snapshot = fetch(key)
            if (!validChart(snapshot, key) || (snapshot.status != "unavailable" && !freshChartDate(snapshot, key, now()))) throw IOException("Invalid or expired chart response")
            if (snapshot.status == "unavailable") cache.remove(key)
            else if (snapshot.status == "ready") cache.write(key, CachedChart(snapshot, now()))
            // A stale response is displayable, but cannot extend the last known good cache age.
            snapshot
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            staleChart(cache.read(key), key, now()) ?: ChartSnapshot(key.region, key.kind, "unavailable", refreshFailed = true)
        }
    }
}

private val chartJson = Json { ignoreUnknownKeys = true }

private class PreferenceChartCache(
    private val prefs: SharedPreferences,
    private val server: String
) : ChartCache {
    private fun name(key: ChartKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(server.toByteArray(Charsets.UTF_8))
        val hash = digest.joinToString("") { "%02x".format(it.toInt() and 255) }
        return "snapshot:" + hash + ":" + key.region + ":" + key.kind
    }
    override fun read(key: ChartKey): CachedChart? =
        runCatching {
            prefs.getString(name(key), null)?.let { chartJson.decodeFromString<CachedChart>(it) }
        }.getOrNull()

    override fun write(key: ChartKey, value: CachedChart) {
        // Keep a fixed number of small snapshots; don't grow preferences with every country viewed.
        synchronized(cacheLock) {
            val id = name(key)
            val other = prefs.all.filterKeys { it.startsWith("snapshot:") && it != id }
                .map { (k, v) ->
                    k to (runCatching {
                        chartJson.decodeFromString<CachedChart>(v as String).receivedAtMs
                    }.getOrDefault(0L))
                }.sortedByDescending { it.second }
            val edit = prefs.edit().putString(id, chartJson.encodeToString(value))
            other.drop(11).forEach { edit.remove(it.first) }
            edit.apply()
        }
    }

    override fun remove(key: ChartKey) {
        prefs.edit().remove(name(key)).apply()
    }

    companion object { private val cacheLock = Any() }
}

internal class ChartPreferences(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("regional_charts_v1", Context.MODE_PRIVATE)
    fun region(country: String = Locale.getDefault().country): String =
        prefs.getString("region", null)?.takeIf(::isChartRegion) ?: defaultChartRegion(country)
    fun setRegion(region: String) {
        if (isChartRegion(region)) prefs.edit().putString("region", region).apply()
    }
    fun kind(): String = prefs.getString("kind", null)?.takeIf { it == "popular" || it == "viral" } ?: "popular"
    fun setKind(kind: String) {
        if (kind == "popular" || kind == "viral") prefs.edit().putString("kind", kind).apply()
    }

    fun repository(baseUrl: String): ChartsRepository {
        val url = (baseUrl.trimEnd('/') + "/").toHttpUrlOrNull()
        return ChartsRepository(PreferenceChartCache(prefs, url?.toString() ?: baseUrl),
            fetch = { key -> fetchChart(baseUrl, key) })
    }
}

// Public chart metadata never needs a session token or any third-party requests from the client.
private val chartClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .callTimeout(20, TimeUnit.SECONDS)
    .build()

private const val CHART_MAX_BYTES = 256L * 1024

internal suspend fun fetchChart(baseUrl: String, key: ChartKey): ChartSnapshot {
    val base = (baseUrl.trimEnd('/') + "/").toHttpUrlOrNull() ?: throw IOException("Invalid chart server")
    if (!ServerConfig.isSecureOrLoopbackUrl(base) || base.username.isNotEmpty() ||
        base.password.isNotEmpty() || base.query != null || base.fragment != null) throw IOException("Invalid chart server")
    val url = base.newBuilder()
        .addPathSegments("api/charts")
        .addQueryParameter("region", key.region)
        .addQueryParameter("kind", key.kind)
        .build()
    val request = Request.Builder().url(url).header("Accept", "application/json").build()
    return suspendCancellableCoroutine { continuation ->
        val call = chartClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val result = response.use {
                        if (!it.isSuccessful) throw IOException("Chart endpoint HTTP " + it.code)
                        val body = it.body ?: throw IOException("Missing chart body")
                        // Bound even chunked responses, before parsing untrusted metadata.
                        val source = body.source()
                        if (body.contentLength() > CHART_MAX_BYTES || source.request(CHART_MAX_BYTES + 1))
                            throw IOException("Chart body too large")
                        chartJson.decodeFromString<ChartSnapshot>(source.readUtf8())
                    }
                    if (continuation.isActive) continuation.resume(result)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }
}
