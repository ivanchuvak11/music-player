package com.musicplayer.android.core.charts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ChartsRepositoryTest {
    private val ua = ChartKey("UA", "popular")
    private val global = ChartKey("GLOBAL", "popular")
    private val viral = ChartKey("UA", "viral")
    private val now = java.time.Instant.parse("2026-12-30T23:00:00Z").toEpochMilli()

    private fun fixture(key: ChartKey = ua) = ChartSnapshot(
        key.region, key.kind, "ready", "fixture-ua-popular-001", "2026-12-30T22:00:00Z",
        "Fixture provider", listOf(
            ChartEntry(1, "North Star", "Fixture Artist A", "https://www.youtube.com/watch?v=abcdefghijk", "Fixture provider"),
            ChartEntry(3, "City Lights", "Fixture Artist B", "https://www.tiktok.com/music/city-lights-12345", "Fixture provider")
        )
    )

    private class FakeCache : ChartCache {
        val snapshots = mutableMapOf<ChartKey, CachedChart>()
        override fun read(key: ChartKey) = snapshots[key]
        override fun write(key: ChartKey, value: CachedChart) { snapshots[key] = value }
        override fun remove(key: ChartKey) { snapshots.remove(key) }
    }

    @Test
    fun commonFixtureKeepsIdentityAndGaps() = runBlocking {
        val cache = FakeCache()
        val repository = ChartsRepository(cache, { fixture(it) }, { now })
        val result = repository.refresh(ua)
        assertEquals("fixture-ua-popular-001", result.snapshotId)
        assertEquals(listOf(1, 3), result.items.map { it.rank })
        assertEquals(listOf("North Star", "City Lights"), result.items.map { it.title })
        assertEquals(listOf("Fixture Artist A", "Fixture Artist B"), result.items.map { it.artist })
        assertEquals("stale", repository.cached(ua)?.status)
    }

    @Test
    fun errorStalenessIsBoundedAndIsolatedByCountryAndKind() = runBlocking {
        val cache = FakeCache()
        cache.write(ua, CachedChart(fixture(), now - 1000))
        val repository = ChartsRepository(cache, { throw IOException("fixture outage") }, { now })
        assertEquals("stale", repository.refresh(ua).status)
        val failed = repository.refresh(global)
        assertEquals("unavailable", failed.status)
        assertEquals(true, failed.refreshFailed)
        assertEquals("unavailable", repository.refresh(viral).status)
        cache.write(ua, CachedChart(fixture(), now - CHART_CACHE_AGE_MS - 1))
        assertEquals("unavailable", repository.refresh(ua).status)
    }

    @Test
    fun explicitUnavailableClearsTheCachedSnapshotAndStaleDoesNotExtendIt() = runBlocking {
        val cache = FakeCache()
        cache.write(ua, CachedChart(fixture(), now - 1000))
        var response = fixture().copy(status = "stale")
        val repo = ChartsRepository(cache, { response }, { now })
        assertEquals("stale", repo.refresh(ua).status)
        assertEquals(now - 1000, cache.read(ua)?.receivedAtMs)
        response = ChartSnapshot("UA", "popular", "unavailable")
        val empty = repo.refresh(ua)
        assertEquals("unavailable", empty.status)
        assertEquals(false, empty.refreshFailed)
        assertNull(cache.read(ua))
    }

    @Test
    fun refusesMismatchedOrCorruptSnapshotWithoutRenumbering() = runBlocking {
        val cache = FakeCache()
        cache.write(ua, CachedChart(fixture(), now - 1000))
        for (bad in listOf(
            fixture(global), fixture(viral), fixture().copy(status = "unknown"),
            fixture().copy(updatedAt = null), fixture().copy(items = fixture().items.reversed()),
            fixture().copy(items = fixture().items.map { it.copy(rank = 1) }),
            fixture().copy(items = emptyList())
        )) {
            val repo = ChartsRepository(cache, { bad }, { now })
            assertEquals("stale", repo.refresh(ua).status)
            assertEquals(fixture(), cache.read(ua)?.snapshot)
        }
    }

    @Test
    fun cancellationDoesNotTurnIntoUnavailable() = runBlocking {
        val cache = FakeCache()
        val repo = ChartsRepository(cache, { throw CancellationException("region changed") }, { now })
        var cancelled = false
        try { repo.refresh(ua) } catch (_: CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertTrue(cache.snapshots.isEmpty())
    }

    @Test
    fun sourceDateLimitsViralAndPopularIndependentlyOfNewReceipt() = runBlocking {
        val old = "2026-12-26T22:00:00Z"
        val cache = FakeCache()
        val viralSnapshot = fixture(viral).copy(updatedAt = old)
        val popularSnapshot = fixture().copy(updatedAt = old)
        cache.write(viral, CachedChart(viralSnapshot, now))
        cache.write(ua, CachedChart(popularSnapshot, now))
        val repo = ChartsRepository(cache, { if (it.kind == "viral") viralSnapshot else popularSnapshot }, { now })
        assertNull(repo.cached(viral))
        assertEquals("unavailable", repo.refresh(viral).status)
        assertEquals("stale", repo.cached(ua)?.status)
        assertEquals("ready", repo.refresh(ua).status)
        assertFalse(freshChartDate(popularSnapshot.copy(updatedAt = "2026-12-01T00:00:00Z"), ua, now))
        assertFalse(freshChartDate(popularSnapshot.copy(updatedAt = "2026-12-31T00:00:00Z"), ua, now))
    }
    @Test
    fun regionUsesCountryNotLanguageAndFallbackIsUA() {
        assertEquals("UA", defaultChartRegion(""))
        assertEquals("PL", defaultChartRegion("pl"))
        assertEquals("UA", defaultChartRegion("ZZ"))
        assertTrue(isChartRegion("GLOBAL"))
        assertTrue(isChartRegion("JP"))
        assertFalse(isChartRegion("ZZ"))
        assertFalse(isChartRegion("https://evil.example"))
    }

    @Test
    fun onlyExplicitOfficialTrackLinksAreClickable() {
        val accepted = listOf(
            "https://www.youtube.com/watch?v=abcdefghijk", "https://youtu.be/abcdefghijk",
            "https://music.youtube.com/watch?v=abcdefghijk", "https://www.youtube.com/shorts/abcdefghijk",
            "https://www.tiktok.com/music/example-12345", "https://open.spotify.com/track/1234567890123456789012",
            "https://music.apple.com/ua/song/title/1234", "https://music.apple.com/ua/album/title/1234?i=5678",
            "https://soundcloud.com/fake_artist/fixture", "https://audius.co/art/track",
            "https://www.jamendo.com/track/1234/fixture", "https://www.last.fm/music/Fake+Artist/_/Track",
            "https://musicbrainz.org/recording/00000000-0000-0000-0000-000000000001"
        )
        accepted.forEach { assertEquals(it, safeChartLink(it)) }
        listOf(
            "http://www.youtube.com/watch?v=abcdefghijk", "https://youtube.com.evil.example/watch?v=abcdefghijk",
            "https://evil.example/track", "https://attacker@youtube.com/watch?v=abcdefghijk",
            "https://www.youtube.com:444/watch?v=abcdefghijk", "https://www.youtube.com:443/watch?v=abcdefghijk",
            "intent://track", "file:///data/local/tmp/fixture.apk", "https://www.youtube.com/redirect?q=https://evil.example",
            "https://www.youtube.com/watch?v=abcdefghijk&next=https://evil.example",
            "https://www.youtube.com/watch?v=abcdefghijk#other", "https://www.tiktok.com/music/no-id",
            "https://soundcloud.com/download/payload", "https://soundcloud.com/a/%2e%2e",
            "https://soundcloud.com/a/%2fetc", "https://soundcloud.com/a/%252fetc",
            "https://music.apple.com/ua/album/title/12?i=1&redirect=evil", "https://youtube.com\\@evil.example/watch?v=abcdefghijk"
        ).forEach { assertNull(it, safeChartLink(it)) }
    }

    // Optional local contract smoke. Replay a server response without network access.
    @Test
    fun replayGlobalSnapshot() = runBlocking {
        val path = System.getenv("CHART_SMOKE_FILE")
        org.junit.Assume.assumeTrue(!path.isNullOrBlank())
        val payload = java.io.File(requireNotNull(path)).readText()
        MockWebServer().use { server ->
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            server.enqueue(MockResponse().setBody(payload))
            val chart = fetchChart("http://127.0.0.1:" + server.port, global)
            assertTrue(validChart(chart, global))
            assertTrue(freshChartDate(chart, global, System.currentTimeMillis()))
            assertEquals("ready", chart.status)
            assertTrue(chart.items.all { safeChartLink(it.url) != null })
            println("GLOBAL snapshot=" + chart.snapshotId + " count=" + chart.items.size)
        }
    }

    @Test
    fun networkOnlyCallsPublicEndpointWithExactRegionAndKind() = runBlocking {
        MockWebServer().use { server ->
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val loopback = "http://127.0.0.1:" + server.port
            server.enqueue(MockResponse().setBody("""{"region":"UA","kind":"viral","status":"unavailable","items":[]}"""))
            val result = fetchChart(loopback + "/base/", viral)
            val request = server.takeRequest()
            assertEquals("/base/api/charts?region=UA&kind=viral", request.path)
            assertNull(request.getHeader("Authorization"))
            assertEquals("unavailable", result.status)
        }
    }

    @Test
    fun oldServer404FallsBackAndRedirectsAreNotFollowed() = runBlocking {
        MockWebServer().use { server ->
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val loopback = "http://127.0.0.1:" + server.port
            server.enqueue(MockResponse().setResponseCode(404))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/other"))
            val cache = FakeCache().apply { write(ua, CachedChart(fixture(), now - 1000)) }
            val repo = ChartsRepository(cache, { fetchChart(loopback + "/", it) }, { now })
            assertEquals("stale", repo.refresh(ua).status)
            assertEquals("stale", repo.refresh(ua).status)
            assertEquals(2, server.requestCount)
        }
    }
}
