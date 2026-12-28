package com.musicplayer.android.core.network

import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Tagged onto outgoing authenticated backend requests so [TokenRefreshAuthenticator]
 * never replays an in-flight request from one account using another account's JWT.
 */
data class SessionEpochTag(val epoch: Long)

/**
 * Token persistence bridge used by [TokenRefreshAuthenticator] so OkHttp authentication
 * can be unit tested independently of Android EncryptedSharedPreferences.
 */
interface AuthTokenStore {
    fun getAccessToken(): String?
    fun getRefreshToken(): String?
    fun saveTokens(accessToken: String, refreshToken: String?)
    fun onRefreshRejected()

    fun getSessionEpoch(): Long = 0L

    fun saveTokensIfEpochMatches(
        expectedEpoch: Long,
        accessToken: String,
        refreshToken: String?
    ): Boolean {
        saveTokens(accessToken, refreshToken)
        return true
    }
}

/**
 * Thread-safe OkHttp Authenticator implementing transparent JWT refresh via `POST /api/auth/refresh`.
 *
 * Guarantees:
 * - Never sends refresh tokens over remote cleartext HTTP
 * - Never intercepts auth endpoints (`/api/auth/login`, `register`, `refresh`, `revoke`)
 * - Prevents infinite retry loops when a refreshed token is still rejected
 * - Coalesces concurrent 401 responses under one lock AND cools down repeated failures
 * - Uses session epoch checks so stale refreshes cannot overwrite tokens after logout or account switch
 * - Preserves offline session on transient IO errors; wipes session only when backend rejects refresh
 */
class TokenRefreshAuthenticator(
    private val tokenStore: AuthTokenStore,
    private val baseUrlProvider: () -> String? = { null },
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    },
    private val refreshClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val failureCooldownMs: Long = 3_000L
) : Authenticator {

    private val refreshLock = Any()
    private val lastRejectedNotifyMs = AtomicLong(0L)

    private var lastFailureAtMs: Long = 0L
    private var lastFailureEpoch: Long = -1L
    private var lastFailedRefreshToken: String? = null

    override fun authenticate(route: Route?, response: Response): Request? {
        if (!ServerConfig.isSecureOrLoopbackUrl(response.request.url)) {
            return null
        }

        val configured = baseUrlProvider()?.trim()?.toHttpUrlOrNull()
        if (configured != null &&
            (!configured.host.equals(response.request.url.host, ignoreCase = true) ||
                configured.port != response.request.url.port)
        ) {
            return null
        }

        val path = response.request.url.encodedPath.lowercase()
        if (isAuthEndpoint(path)) {
            return null
        }

        val failedToken = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        // Already retried after refresh and still got 401 -> stop loop and expire session
        if (unauthorizedResponseCount(response) >= 2) {
            notifySessionRejectedOnce()
            return null
        }

        synchronized(refreshLock) {
            val requestEpoch = response.request.tag(SessionEpochTag::class.java)?.epoch
            val epochBeforeRefresh = tokenStore.getSessionEpoch()
            if (requestEpoch != null && requestEpoch != epochBeforeRefresh) {
                return null
            }
            val latestToken = tokenStore.getAccessToken()
            // Another concurrent request already rotated the access token -> reuse it without calling /refresh again
            if (!latestToken.isNullOrBlank() && latestToken != failedToken) {
                return response.request.newBuilder()
                    .header("Authorization", "Bearer $latestToken")
                    .build()
            }

            val refreshToken = tokenStore.getRefreshToken()
            if (refreshToken.isNullOrBlank()) {
                if (!failedToken.isNullOrBlank() || !latestToken.isNullOrBlank()) {
                    notifySessionRejectedOnce()
                }
                return null
            }

            val now = clockMs()
            if (lastFailureEpoch == epochBeforeRefresh &&
                lastFailedRefreshToken == refreshToken &&
                (now - lastFailureAtMs) in 0L until failureCooldownMs
            ) {
                return null
            }

            return executeRefreshAndRetry(response.request, refreshToken, epochBeforeRefresh)
        }
    }

    private fun recordFailure(epoch: Long, refreshToken: String) {
        lastFailureAtMs = clockMs()
        lastFailureEpoch = epoch
        lastFailedRefreshToken = refreshToken
    }

    private fun clearFailure() {
        lastFailureAtMs = 0L
        lastFailureEpoch = -1L
        lastFailedRefreshToken = null
    }

    private fun executeRefreshAndRetry(
        originalRequest: Request,
        refreshToken: String,
        epochBeforeRefresh: Long
    ): Request? {
        val refreshUrl = resolveRefreshUrl(originalRequest.url, baseUrlProvider())
        if (!ServerConfig.isSecureOrLoopbackUrl(refreshUrl)) {
            return null
        }
        val payload = json.encodeToString(
            RefreshTokenRequestDto.serializer(),
            RefreshTokenRequestDto(refreshToken = refreshToken)
        )
        val refreshRequest = Request.Builder()
            .url(refreshUrl)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            refreshClient.newCall(refreshRequest).execute().use { refreshResp ->
                if (!refreshResp.isSuccessful) {
                    recordFailure(epochBeforeRefresh, refreshToken)
                    if ((refreshResp.code == 400 || refreshResp.code == 401 || refreshResp.code == 403) &&
                        tokenStore.getSessionEpoch() == epochBeforeRefresh
                    ) {
                        notifySessionRejectedOnce()
                    }
                    return null
                }

                val bodyString = refreshResp.body?.string().orEmpty()
                if (bodyString.isBlank()) {
                    recordFailure(epochBeforeRefresh, refreshToken)
                    if (tokenStore.getSessionEpoch() == epochBeforeRefresh) {
                        notifySessionRejectedOnce()
                    }
                    return null
                }

                val authDto = json.decodeFromString(AuthResponseDto.serializer(), bodyString)
                val newAccessToken = authDto.resolvedAccessToken()
                if (newAccessToken.isNullOrBlank()) {
                    recordFailure(epochBeforeRefresh, refreshToken)
                    if (tokenStore.getSessionEpoch() == epochBeforeRefresh) {
                        notifySessionRejectedOnce()
                    }
                    return null
                }

                val rotatedRefresh = authDto.refreshToken?.takeIf { it.isNotBlank() } ?: refreshToken
                val saved = tokenStore.saveTokensIfEpochMatches(
                    expectedEpoch = epochBeforeRefresh,
                    accessToken = newAccessToken,
                    refreshToken = rotatedRefresh
                )
                if (!saved) {
                    // Logout or account switch occurred while refresh was in flight
                    return null
                }

                clearFailure()

                originalRequest.newBuilder()
                    .header("Authorization", "Bearer $newAccessToken")
                    .build()
            }
        } catch (_: IOException) {
            // Transient network failure: record cooldown and do not wipe local session offline
            recordFailure(epochBeforeRefresh, refreshToken)
            null
        } catch (_: Exception) {
            recordFailure(epochBeforeRefresh, refreshToken)
            null
        }
    }

    private fun notifySessionRejectedOnce() {
        val now = clockMs()
        val prev = lastRejectedNotifyMs.get()
        if (now - prev >= 2_000L && lastRejectedNotifyMs.compareAndSet(prev, now)) {
            tokenStore.onRefreshRejected()
        }
    }

    private fun isAuthEndpoint(path: String): Boolean {
        return path.endsWith("/api/auth/login") ||
            path.endsWith("/api/auth/register") ||
            path.endsWith("/api/auth/refresh") ||
            path.endsWith("/api/auth/revoke")
    }

    private fun unauthorizedResponseCount(response: Response): Int {
        var count = 0
        var curr: Response? = response
        while (curr != null) {
            if (curr.code == 401) {
                count++
            }
            curr = curr.priorResponse
        }
        return count
    }

    private fun resolveRefreshUrl(requestUrl: HttpUrl, configuredBaseUrl: String?): HttpUrl {
        val configured = configuredBaseUrl?.trim()?.toHttpUrlOrNull()
        if (configured != null && configured.host == requestUrl.host && configured.port == requestUrl.port) {
            val baseBuilder = configured.newBuilder().query(null).fragment(null)
            return baseBuilder.addPathSegments("api/auth/refresh").build()
        }
        return requestUrl.newBuilder()
            .encodedPath("/api/auth/refresh")
            .query(null)
            .fragment(null)
            .build()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
