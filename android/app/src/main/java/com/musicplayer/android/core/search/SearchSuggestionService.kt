package com.musicplayer.android.core.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Provides real-time intelligent search suggestions (autocomplete) like Spotify / YouTube Music.
 * Uses locale-aware Google/YouTube Suggest API and cross-language fallback when results are sparse.
 */
object SearchSuggestionService {
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank() || q.length < 2) return@withContext emptyList()

        val locale = Locale.getDefault()
        val hl = locale.language.takeIf { it.length in 2..3 }?.lowercase(Locale.ROOT) ?: "uk"
        val gl = locale.country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "UA"

        val primary = fetchRawSuggestions(q, hl, gl) ?: return@withContext emptyList()
        if (primary.size >= 3) {
            return@withContext primary.take(7)
        }

        val fallbackQuery = MultilingualSearchHelper.buildOnlineFallbackQueries(q).firstOrNull()
        if (fallbackQuery.isNullOrBlank()) {
            return@withContext primary.take(7)
        }

        currentCoroutineContext().ensureActive()
        val extra = fetchRawSuggestions(fallbackQuery, hl, gl).orEmpty()
        return@withContext (primary + extra)
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(7)
    }

    private suspend fun fetchRawSuggestions(query: String, hl: String, gl: String): List<String>? {
        val encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
        val url = "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&hl=$hl&gl=$gl&q=$encodedQuery"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Android; Mobile)")
            .build()
        val body = readSuggestionBody(client.newCall(request)) ?: return null
        val items = try {
            JSONArray(body).optJSONArray(1)
        } catch (_: JSONException) {
            null
        } ?: return null
        return buildList {
            for (i in 0 until items.length()) {
                val item = items.optString(i)
                if (item.isNotBlank()) add(item)
            }
        }
    }

    // Keep cancellation connected to the call until the entire body has been read.
    internal suspend fun readSuggestionBody(call: Call): String? = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

            override fun onResponse(call: Call, response: Response) {
                val body = try {
                    response.use { if (it.isSuccessful) it.body?.string() else null }
                } catch (_: IOException) {
                    null
                }
                continuation.resume(body)
            }
        })
    }
}
