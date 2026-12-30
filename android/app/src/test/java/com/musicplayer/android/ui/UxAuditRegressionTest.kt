package com.musicplayer.android.ui

import com.musicplayer.android.SearchSourceFilter
import com.musicplayer.android.core.audio.AudioTrack
import com.musicplayer.android.core.audio.PlaybackQueueDeduplicator
import com.musicplayer.android.core.session.SessionManager
import com.musicplayer.android.core.session.SessionManager.PermissionPromptDecision
import com.musicplayer.android.core.viewmodel.SearchBatch
import com.musicplayer.android.core.viewmodel.SearchSession
import com.musicplayer.android.ui.components.NavigationTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory

class UxAuditRegressionTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `contextual permissions never prompt on startup or nag after denial and support recovery`() {
        // 1. First contextual trigger (e.g. playback started on API 33+, never prompted/dismissed)
        assertEquals(
            PermissionPromptDecision.SHOW_CONTEXTUAL_RATIONALE,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = false,
                shouldShowRationale = false,
                isRationaleDismissed = false,
                explicitUserAction = false
            )
        )

        // 2. User dismissed contextual banner ("Не зараз") -> next track & app relaunch stay silent
        assertEquals(
            PermissionPromptDecision.SUPPRESSED_AFTER_DENIAL,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = false,
                shouldShowRationale = false,
                isRationaleDismissed = true,
                explicitUserAction = false
            )
        )

        // 3. User denied Android system prompt -> next app launch stays silent (no nagging)
        assertEquals(
            PermissionPromptDecision.SUPPRESSED_AFTER_DENIAL,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = true,
                shouldShowRationale = true,
                isRationaleDismissed = false,
                explicitUserAction = false
            )
        )

        // 4. User explicitly taps "Надати дозвіл" on first attempt or when OS rationale is available
        assertEquals(
            PermissionPromptDecision.REQUEST_SYSTEM_PROMPT,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = false,
                shouldShowRationale = false,
                isRationaleDismissed = false,
                explicitUserAction = true
            )
        )
        assertEquals(
            PermissionPromptDecision.REQUEST_SYSTEM_PROMPT,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = true,
                shouldShowRationale = true,
                isRationaleDismissed = true,
                explicitUserAction = true
            )
        )

        // 5. User explicitly taps "Надати дозвіл" after permanent system denial -> guides to App Settings
        assertEquals(
            PermissionPromptDecision.OPEN_APP_SETTINGS,
            SessionManager.decidePermissionAction(
                isGranted = false,
                wasPromptedBefore = true,
                shouldShowRationale = false,
                isRationaleDismissed = true,
                explicitUserAction = true
            )
        )

        // 6. Recovery: user grants permission in Android Settings and returns (ON_RESUME)
        assertEquals(
            PermissionPromptDecision.ALREADY_GRANTED,
            SessionManager.decidePermissionAction(
                isGranted = true,
                wasPromptedBefore = true,
                shouldShowRationale = false,
                isRationaleDismissed = true,
                explicitUserAction = false
            )
        )
    }

    @Test
    fun `persistent search session preserves query filter results across minimize back and IME composition`() = runBlocking {
        val localTracks = MutableStateFlow(
            listOf(
                AudioTrack(
                    id = "local_1",
                    title = "Silent Harbor (Local FLAC)",
                    artist = "Amber",
                    audioUrl = "file:///music/silent_harbor.flac",
                    isLocal = true
                )
            )
        )
        val downloads = MutableSharedFlow<List<AudioTrack>>(replay = 1).apply {
            tryEmit(emptyList())
        }
        val ytCalls = AtomicInteger(0)
        val scCalls = AtomicInteger(0)

        val ytResults = listOf(
            AudioTrack("youtube_sh_orig", "Silent Harbor", "Amber", "yt://sh_orig", durationMs = 210_000L),
            AudioTrack("youtube_sh_rem", "Silent Harbor (Remastered 2024)", "Amber - Topic", "yt://sh_rem", durationMs = 210_000L),
            AudioTrack("youtube_sh_vid", "Amber - Silent Harbor (Official Video)", "AmberVEVO", "yt://sh_vid", durationMs = 216_000L),
            AudioTrack("youtube_nl", "Northern Lights", "Amber", "yt://nl", durationMs = 195_000L)
        )
        val scResults = listOf(
            AudioTrack("soundcloud_beacon_slow", "Silent Harbor (Slowed)", "Beacon", "sc://slow", durationMs = 238_000L),
            AudioTrack("soundcloud_cedar_rmx", "Silent Harbor (Cedar Remix)", "Cedar", "sc://rmx", durationMs = 224_000L)
        )

        val session = SearchSession(
            scope = scope,
            local = localTracks,
            downloads = downloads,
            youtube = { _, _ ->
                ytCalls.incrementAndGet()
                SearchBatch(ytResults)
            },
            soundcloud = {
                scCalls.incrementAndGet()
                SearchBatch(scResults)
            },
            suggest = { listOf("Silent Harbor") },
            debounceMs = 0L,
            suggestionDelayMs = 0L,
            timeoutMs = 3_000L
        )

        // Gboard IME composition in progress -> MainScreen passes "" so zero network queries fire prematurely
        session.update("", SearchSourceFilter.ALL, online = true)
        assertEquals(0, ytCalls.get())
        assertEquals(0, scCalls.get())

        // IME composition committed -> search executes once
        session.update("Silent Harbor", SearchSourceFilter.ALL, online = true)
        val loaded = withTimeout(4_000L) {
            session.results.first { !it.loading && it.query == "Silent Harbor" && it.onlineResults.isNotEmpty() }
        }

        assertEquals(1, ytCalls.get())
        assertEquals(1, scCalls.get())
        val savedEpoch = loaded.epoch

        // All versions remain visible in Search UI
        assertEquals(6, loaded.onlineResults.size)
        val selectedRemaster = loaded.onlineResults.first { it.id == "youtube_sh_rem" }
        assertTrue(loaded.canSelect(savedEpoch, selectedRemaster))

        // Selecting a track builds deduplicated auto-queue starting at exact ID without touching SearchSession
        val queue = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(loaded.onlineResults, selectedRemaster)
        assertEquals("youtube_sh_rem", queue.tracks[queue.startIndex].id)
        val queueIds = queue.tracks.map { it.id }
        assertFalse("Amber original duplicate filtered from auto-queue", "youtube_sh_orig" in queueIds)
        assertFalse("Amber official video duplicate filtered from auto-queue", "youtube_sh_vid" in queueIds)
        assertTrue("Distinct artist Beacon Slowed song preserved", "soundcloud_beacon_slow" in queueIds)
        assertTrue("Distinct artist Cedar Remix preserved", "soundcloud_cedar_rmx" in queueIds)
        assertTrue("Next Amber song Northern Lights preserved", "youtube_nl" in queueIds)

        // User presses Back / switches BottomNavBar tab / opens MiniPlayer -> NowPlayingSheet and returns:
        // MainScreen toggles isSearchExpanded = false -> true WITHOUT clearing query, so 0 new network calls fire!
        val afterReturn = session.results.value
        assertEquals(savedEpoch, afterReturn.epoch)
        assertEquals("Silent Harbor", afterReturn.query)
        assertEquals(SearchSourceFilter.ALL, afterReturn.filter)
        assertEquals(1, ytCalls.get())
        assertEquals(1, scCalls.get())

        // Switching to offline keeps local match without firing online calls
        session.update("Silent Harbor", SearchSourceFilter.ALL, online = false)
        val offlineState = withTimeout(4_000L) {
            session.results.first { !it.loading && !it.online && it.localTracks.isNotEmpty() }
        }
        assertEquals("local_1", offlineState.localTracks.single().id)
        assertEquals(1, ytCalls.get())
        assertEquals(1, scCalls.get())
    }

    @Test
    fun `cross platform navigation labels and string resources have zero mixed English regressions`() {
        // Verify BottomNavBar Ukrainian parity with Desktop
        assertEquals("Головна", NavigationTab.HOME.title)
        assertEquals("Радіо", NavigationTab.RADIO.title)
        assertEquals("Медіатека", NavigationTab.LIBRARY.title)
        assertEquals("Профіль", NavigationTab.PROFILE.title)

        val resDir = sequenceOf(
            File("src/main/res"),
            File("app/src/main/res"),
            File("android/app/src/main/res")
        ).firstOrNull { File(it, "values/strings.xml").isFile }
        assertTrue("Located Android res directory", resDir != null)

        fun parseStringsXml(file: File): Map<String, String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            val map = LinkedHashMap<String, String>(nodes.length)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i)
                val name = el.attributes?.getNamedItem("name")?.nodeValue ?: continue
                map[name] = el.textContent.orEmpty()
            }
            return map
        }

        val defaultStrings = parseStringsXml(File(resDir!!, "values/strings.xml"))
        val enLocaleFallbackStrings = parseStringsXml(File(resDir, "values-en/strings.xml"))

        assertEquals(
            "values/strings.xml and values-en/strings.xml must define the exact same keys",
            defaultStrings.keys,
            enLocaleFallbackStrings.keys
        )

        val bannedMixedEnglishPhrases = listOf(
            "On-device Music",
            "Curated Playlists",
            "Recently Played",
            "Account & Security",
            "My Playlists",
            "Favorite Tracks",
            "Offline Mode",
            "Search songs"
        )

        for ((localeTag, table) in listOf("values" to defaultStrings, "values-en" to enLocaleFallbackStrings)) {
            for ((key, value) in table) {
                for (banned in bannedMixedEnglishPhrases) {
                    assertFalse(
                        "Found mixed English regression '$banned' in $localeTag/strings.xml key '$key'",
                        value.contains(banned, ignoreCase = true)
                    )
                }
            }
        }
    }
}
