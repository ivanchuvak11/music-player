package com.musicplayer.android.core.network

import android.content.SharedPreferences
import com.musicplayer.android.core.session.SessionManager
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.AEADBadTagException

class TokenRefreshAndSessionSecurityTest {

    private class FakeTokenStore(
        initialAccess: String?,
        initialRefresh: String?
    ) : AuthTokenStore {
        @Volatile var access: String? = initialAccess
        @Volatile var refresh: String? = initialRefresh
        val epoch = AtomicLong(1L)
        val rejectedCalls = AtomicInteger(0)

        override fun getAccessToken(): String? = access
        override fun getRefreshToken(): String? = refresh
        override fun getSessionEpoch(): Long = epoch.get()

        override fun saveTokens(accessToken: String, refreshToken: String?) {
            access = accessToken
            if (!refreshToken.isNullOrBlank()) refresh = refreshToken
        }

        @Synchronized
        override fun saveTokensIfEpochMatches(
            expectedEpoch: Long,
            accessToken: String,
            refreshToken: String?
        ): Boolean {
            if (epoch.get() != expectedEpoch || access == null) return false
            access = accessToken
            if (!refreshToken.isNullOrBlank()) refresh = refreshToken
            return true
        }

        override fun onRefreshRejected() {
            rejectedCalls.incrementAndGet()
        }
    }

    @Test
    fun stale_refresh_after_logout_does_not_overwrite_tokens() {
        val server = MockWebServer()
        val store = FakeTokenStore("old-access", "old-refresh")
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    // Simulate logout happening while /api/auth/refresh is in flight
                    store.epoch.incrementAndGet()
                    store.access = null
                    store.refresh = null
                    return MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"token":"late-access","refreshToken":"late-refresh","expiresIn":7200}""")
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val baseUrl = "http://127.0.0.1:${server.port}/"
            val auth = TokenRefreshAuthenticator(store, baseUrlProvider = { baseUrl })
            val client = OkHttpClient.Builder().authenticator(auth).build()

            val originalReq = Request.Builder()
                .url("${baseUrl}api/playlists")
                .header("Authorization", "Bearer old-access")
                .build()
            val response401 = okhttp3.Response.Builder()
                .request(originalReq)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .build()

            val retried = auth.authenticate(null, response401)
            assertNull(retried)
            assertNull(store.access)
            assertNull(store.refresh)
            assertNotNullOrUnused(client)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun stale_refresh_after_account_switch_does_not_overwrite_new_account_tokens() {
        val server = MockWebServer()
        val store = FakeTokenStore("acctA-access", "acctA-refresh")
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    // Simulate switching to Account B while Account A refresh is in flight
                    store.epoch.incrementAndGet()
                    store.access = "acctB-access"
                    store.refresh = "acctB-refresh"
                    return MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"token":"acctA-new-access","refreshToken":"acctA-new-refresh","expiresIn":7200}""")
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val baseUrl = "http://127.0.0.1:${server.port}/"
            val auth = TokenRefreshAuthenticator(store, baseUrlProvider = { baseUrl })

            val originalReq = Request.Builder()
                .url("${baseUrl}api/favorites/tracks")
                .header("Authorization", "Bearer acctA-access")
                .build()
            val response401 = okhttp3.Response.Builder()
                .request(originalReq)
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(401)
                .message("Unauthorized")
                .build()

            val retried = auth.authenticate(null, response401)
            assertNull(retried)
            assertEquals("acctB-access", store.access)
            assertEquals("acctB-refresh", store.refresh)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun five_concurrent_401s_on_refresh_failure_trigger_only_one_refresh_request() {
        val server = MockWebServer()
        val refreshCount = AtomicInteger(0)
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    refreshCount.incrementAndGet()
                    Thread.sleep(60)
                    return MockResponse().setResponseCode(503).setBody("down")
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val baseUrl = "http://127.0.0.1:${server.port}/"
            val store = FakeTokenStore("expired-access", "valid-refresh")
            val auth = TokenRefreshAuthenticator(
                tokenStore = store,
                baseUrlProvider = { baseUrl },
                failureCooldownMs = 3_000L
            )

            val executor = Executors.newFixedThreadPool(5)
            val startLatch = CountDownLatch(1)
            val futures = (1..5).map {
                executor.submit<Request?> {
                    startLatch.await()
                    val req = Request.Builder()
                        .url("${baseUrl}api/playlists")
                        .header("Authorization", "Bearer expired-access")
                        .build()
                    val resp401 = okhttp3.Response.Builder()
                        .request(req)
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(401)
                        .message("Unauthorized")
                        .build()
                    auth.authenticate(null, resp401)
                }
            }
            startLatch.countDown()
            val results = futures.map { it.get(5, TimeUnit.SECONDS) }
            executor.shutdown()

            assertTrue(results.all { it == null })
            assertEquals(1, refreshCount.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sessionManager_preserves_encrypted_store_on_transient_keystore_error() {
        val fakePlain = java.lang.reflect.Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, _, _ -> null } as SharedPreferences

        var deleted = false
        val (_, encrypted1) = SessionManager.openEncryptedPrefsSafely(
            openEncrypted = { throw KeyStoreException("Keystore temporarily locked") },
            deleteEncryptedStore = { deleted = true },
            fallbackPlainPrefs = { fakePlain }
        )
        assertFalse(encrypted1)
        assertFalse("Transient Keystore error must NOT delete encrypted prefs", deleted)

        var deletedOnCorruption = false
        var attempt = 0
        val (_, encrypted2) = SessionManager.openEncryptedPrefsSafely(
            openEncrypted = {
                attempt++
                if (attempt == 1) throw AEADBadTagException("Signature/MAC verification failed")
                fakePlain
            },
            deleteEncryptedStore = { deletedOnCorruption = true },
            fallbackPlainPrefs = { fakePlain }
        )
        assertTrue(deletedOnCorruption)
        assertTrue(encrypted2)
    }

    @Test
    fun stale_request_with_old_session_epoch_tag_is_never_replayed_or_rejected() {
        val store = FakeTokenStore("acctB-access", "acctB-refresh")
        store.epoch.set(2L)
        val auth = TokenRefreshAuthenticator(store, baseUrlProvider = { "https://api.example.com/" })

        val requestFromAccountA = Request.Builder()
            .url("https://api.example.com/api/playlists")
            .header("Authorization", "Bearer acctA-access")
            .tag(SessionEpochTag::class.java, SessionEpochTag(1L))
            .build()
        val response401 = okhttp3.Response.Builder()
            .request(requestFromAccountA)
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(401)
            .message("Unauthorized")
            .build()

        val retried = auth.authenticate(null, response401)
        assertNull(retried)
        assertEquals("acctB-access", store.access)
        assertEquals(0, store.rejectedCalls.get())
    }

    @Test
    fun boundedHttpReader_returns_null_when_stream_exceeds_limit() {
        val small = BoundedHttpReader.readBytesLimited(ByteArrayInputStream(ByteArray(100)), 100)
        assertEquals(100, small?.size)

        val tooLarge = BoundedHttpReader.readBytesLimited(ByteArrayInputStream(ByteArray(101)), 100)
        assertNull(tooLarge)
    }

    private fun assertNotNullOrUnused(@Suppress("UNUSED_PARAMETER") ignored: Any) {}
}
