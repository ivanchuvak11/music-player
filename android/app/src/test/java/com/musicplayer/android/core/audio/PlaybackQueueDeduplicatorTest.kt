package com.musicplayer.android.core.audio

import com.musicplayer.android.core.viewmodel.MainPlayerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQueueDeduplicatorTest {

    @Test
    fun mixRejectsStaleConcurrentAndExhaustedPages() {
        val first = track("youtube_a", "Harbor", "Amber")
        val other = track("youtube_b", "Harbor", "Beacon")
        val duplicate = first.copy(id = "soundcloud_a")
        MixSession.start()
        assertTrue(MixSession.begin(first) == null)
        MixSession.start(listOf(first))
        val token = requireNotNull(MixSession.begin(first))
        assertTrue(MixSession.begin(first) == null)
        fun append(id: Long, page: List<AudioTrack>, next: Boolean = false, off: Boolean = true) =
            MixSession.accept(id, first, first.id, next, off, page, listOf(first))
        try {
            assertTrue(append(token, listOf(other), next = true).isEmpty())
            assertTrue(append(token, listOf(other), off = false).isEmpty())
            assertTrue(append(token, emptyList()).isEmpty())
            assertEquals(listOf(other), append(token, listOf(first, duplicate, other, other)))
            MixSession.finish(token)
            val second = requireNotNull(MixSession.begin(first))
            assertTrue(append(second, listOf(other, duplicate)).isEmpty())
            MixSession.start(listOf(first))
            assertTrue(append(second, listOf(other)).isEmpty())
            val third = requireNotNull(MixSession.begin(first))
            MixSession.invalidate()
            assertTrue(append(third, listOf(other)).isEmpty())
        } finally {
            MixSession.start()
        }
    }


    @Test
    fun endedMixAppendsOnceAndNeverFallsBackToFirst() {
        val player = FakePlaybackController(PlaybackState.REPEAT_MODE_OFF)
        val a = track("youtube_A", "Red", "Amber")
        val b = track("youtube_B", "Blue", "Amber")
        val c = track("youtube_C", "Blue", "Beacon")
        val initial = listOf(a, b)
        player.setQueue(initial, 0, true)
        MixSession.start(initial)
        try {
            player.simulateTrackEnded()
            val token = requireNotNull(MixSession.begin(b))
            player.simulateTrackEnded()
            MixSession.appendToPlayer(token, player, b, initial, listOf(a, b, c, c), true)
            MixSession.finish(token)
            assertEquals(c, player.playbackState.value.currentTrack)
            assertEquals(initial + c, player.playbackState.value.queue)
            player.simulateTrackEnded()
            val next = requireNotNull(MixSession.begin(c))
            MixSession.appendToPlayer(next, player, c, initial + c, listOf(a, b), true)
            assertTrue(player.playbackState.value.isEnded)
            assertEquals(c, player.playbackState.value.currentTrack)
            player.setQueue(listOf(a), 0, true)
            MixSession.appendToPlayer(next, player, c, initial + c, listOf(b), true)
            assertEquals(listOf(a), player.playbackState.value.queue)
        } finally {
            MixSession.start()
        }
    }

    private fun track(
        id: String,
        title: String,
        artist: String,
        durationMs: Long = 200_000L,
        isLocal: Boolean = false,
        isLiveStream: Boolean = false
    ) = AudioTrack(
        id = id,
        title = title,
        artist = artist,
        audioUrl = if (isLocal) "content://media/$id" else "https://example.invalid/$id",
        durationMs = durationMs,
        isLocal = isLocal,
        isLiveStream = isLiveStream
    )

    @Test
    fun buildSearchPlaybackQueue_preservesSelectedVersionAndExactIdWhileDroppingDuplicates() {
        val original = track("youtube_orig", "Bohemian Rhapsody", "Queen", 355_000L)
        val remaster = track("youtube_rem1", "Bohemian Rhapsody - Remastered 2011", "Queen - Topic", 355_000L)
        val clip = track("youtube_vid", "Queen - Bohemian Rhapsody (Official Video Remastered)", "Queen Official", 360_000L)
        val reupload = track("youtube_reup", "Queen – Bohemian Rhapsody [HD 1080p] | Lyrics", "7clouds", 354_000L)
        val selectedRemix = track("soundcloud_rmx", "Queen - Bohemian Rhapsody (Club Remix)", "Queen", 280_000L)
        val slowedChannel = track("youtube_slow", "Bohemian Rhapsody (Slowed + Reverb)", "Slowed + Reverb", 400_000L)
        val slowedAttributed = track("youtube_slow2", "Queen - Bohemian Rhapsody (Slowed + Reverb)", "PLAYYYPRETEND", 401_000L)
        val nextSong = track("youtube_next1", "Another One Bites the Dust", "Queen", 215_000L)
        val nextSongDup = track("soundcloud_next1", "Queen - Another One Bites the Dust (2011 Remaster)", "RockArchive", 216_000L)
        val thirdSong = track("youtube_next2", "We Will Rock You", "Queen", 122_000L)

        val searchResults = listOf(
            original, remaster, clip, reupload, selectedRemix,
            slowedChannel, slowedAttributed, nextSong, nextSongDup, thirdSong
        )

        val queue = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(searchResults, selectedRemix)

        // Original search results remain untouched; all versions stay available in search UI
        assertEquals(10, searchResults.size)
        // Queue starts at index 0 with the exact selected track version & ID
        assertEquals(0, queue.startIndex)
        assertEquals(
            listOf("soundcloud_rmx", "youtube_next1", "youtube_next2"),
            queue.tracks.map { it.id }
        )
        assertEquals(selectedRemix, queue.tracks.first())
    }

    @Test
    fun isSameComposition_matchesRemastersVideosAttributedRemixesReuploadsAndCrossScriptUkrainian() {
        val weekndOrig = track("youtube_w1", "Blinding Lights", "The Weeknd")
        val variants = listOf(
            track("youtube_w2", "Blinding Lights (Official Audio)", "TheWeekndVEVO"),
            track("youtube_w3", "The Weeknd - Blinding Lights (Tiësto Remix)", "Tiësto"),
            track("youtube_w3b", "Blinding Lights (Tiësto Remix)", "The Weeknd, Tiësto"),
            track("youtube_w4", "Blinding Lights - The Weeknd (Lyrics)", "MusicVault"),
            track("youtube_w5", "The Weeknd Blinding Lights slowed", "user_987654"),
            track("local_w6", "The Weeknd - Blinding Lights.mp3", "<unknown>", isLocal = true)
        )
        for (variant in variants) {
            assertTrue(
                "Expected same composition for ${variant.title} / ${variant.artist}",
                PlaybackQueueDeduplicator.isSameComposition(weekndOrig, variant)
            )
        }

        val oeOrig = track("youtube_oe1", "Обійми", "Океан Ельзи")
        val oeClip = track("youtube_oe2", "Обійми (Official Video)", "Okean Elzy")
        assertTrue(PlaybackQueueDeduplicator.isSameComposition(oeOrig, oeClip))

        val kazkaOrig = track("youtube_kz1", "ПЛАКАЛА", "KAZKA")
        val kazkaRmx = track("soundcloud_kz2", "Plakala (Remix)", "KAZKA")
        assertTrue(PlaybackQueueDeduplicator.isSameComposition(kazkaOrig, kazkaRmx))
    }

    @Test
    fun regression1_doesNotMergeOtherArtistSlowedOrSelfNamedRemixWithoutReliableOriginProof() {
        val amberOriginal = track("youtube_sh_amber", "Silent Harbor", "Amber", 210_000L)
        val beaconSlowed = track("soundcloud_sh_beacon_slow", "Silent Harbor (Slowed)", "Beacon", 245_000L)
        val beaconSelfRemix = track("youtube_sh_beacon_rmx", "Silent Harbor (Beacon Remix)", "Beacon", 230_000L)
        val archiveHomonym = track("youtube_sh_archive", "Silent Harbor", "Archive", 215_000L)

        assertFalse(PlaybackQueueDeduplicator.isSameComposition(amberOriginal, beaconSlowed))
        assertFalse(PlaybackQueueDeduplicator.isSameComposition(amberOriginal, beaconSelfRemix))
        assertFalse(PlaybackQueueDeduplicator.isSameComposition(amberOriginal, archiveHomonym))

        // Unattributed remix artist alone is insufficient without original artist attribution
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_bl_w", "Blinding Lights", "The Weeknd"),
                track("youtube_bl_t", "Blinding Lights (Tiësto Remix)", "Tiësto")
            )
        )

        // Genuine versions/remasters/attributed remixes of Amber's Silent Harbor MUST still collapse
        val genuineAmberVariants = listOf(
            track("youtube_sh_a_rem", "Silent Harbor (Remastered 2024)", "Amber - Topic"),
            track("youtube_sh_a_vid", "Amber - Silent Harbor (Official Video)", "AmberVEVO"),
            track("youtube_sh_a_slow", "Silent Harbor (Slowed)", "Amber"),
            track("youtube_sh_a_rmx1", "Silent Harbor (Beacon Remix)", "Amber"),
            track("soundcloud_sh_a_rmx2", "Amber - Silent Harbor (Beacon Remix)", "Beacon"),
            track("youtube_sh_a_rmx3", "Silent Harbor (Beacon Remix)", "Amber & Beacon"),
            track("youtube_sh_a_agg", "Silent Harbor (Slowed + Reverb)", "Slowed + Reverb")
        )
        for (variant in genuineAmberVariants) {
            assertTrue(
                "Expected same composition for genuine variant ${variant.title} / ${variant.artist}",
                PlaybackQueueDeduplicator.isSameComposition(amberOriginal, variant)
            )
        }

        val queueWithSlowed = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(
            listOf(amberOriginal, genuineAmberVariants[0], genuineAmberVariants[4], beaconSlowed),
            amberOriginal
        )
        assertEquals(
            listOf("youtube_sh_amber", "soundcloud_sh_beacon_slow"),
            queueWithSlowed.tracks.map { it.id }
        )

        val queueWithBeaconRemix = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(
            listOf(amberOriginal, genuineAmberVariants[1], beaconSelfRemix),
            amberOriginal
        )
        assertEquals(
            listOf("youtube_sh_amber", "youtube_sh_beacon_rmx"),
            queueWithBeaconRemix.tracks.map { it.id }
        )
    }

    @Test
    fun regression2_filterTracksAgainstExisting_keepsSourceAwareIdsDistinctAcrossProviders() {
        val yt123 = track("youtube_123", "Silent Harbor", "Amber")
        val sc123 = track("soundcloud_123", "Northern Lights", "Cedar")
        val local123 = track("local_123", "Forest Echo", "Delta", isLocal = true)

        // Different sources with the same numeric suffix and different songs must NOT collide
        val keptFromExisting = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = listOf(sc123, local123),
            existingTracks = listOf(yt123),
            excludedIds = setOf("youtube_123")
        )
        assertEquals(listOf("soundcloud_123", "local_123"), keptFromExisting.map { it.id })

        // AutoplayService.filterAutoplayCandidates must preserve soundcloud_123 when seed is youtube_123
        val keptFromAutoplay = AutoplayService.filterAutoplayCandidates(
            candidates = listOf(sc123),
            seedTrack = yt123,
            existingIds = setOf("youtube_123"),
            excludedSignatures = setOf(AutoplayService.buildTrackSignature(yt123.artist, yt123.title)),
            existingTracks = listOf(yt123)
        )
        assertEquals(listOf("soundcloud_123"), keptFromAutoplay.map { it.id })

        // Same source + same ID MUST still be excluded
        val sameSourceFiltered = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = listOf(
                track("youtube_123", "Different Title", "Different Artist"),
                sc123
            ),
            existingTracks = listOf(yt123)
        )
        assertEquals(listOf("soundcloud_123"), sameSourceFiltered.map { it.id })

        // Different sources with the SAME composition MUST still be excluded by composition identity
        val sameSongCrossSource = track("soundcloud_123", "Silent Harbor (Official Audio)", "Amber")
        val crossSourceDup = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = listOf(sameSongCrossSource),
            existingTracks = listOf(yt123)
        )
        assertTrue(crossSourceDup.isEmpty())
    }

    @Test
    fun isSameComposition_neverMergesDistinctSongsWithSameTitleOrSimilarArtist() {
        val adeleHello = track("youtube_h1", "Hello", "Adele", 295_000L)
        val lionelHello = track("youtube_h2", "Hello", "Lionel Richie", 249_000L)
        val solveigHello = track("youtube_h3", "Hello", "Martin Solveig", 281_000L)
        val adeleSlowed = track("youtube_h4", "Hello (Slowed + Reverb)", "Adele", 320_000L)
        val solveigClub = track("youtube_h5", "Hello (Club Remix)", "Martin Solveig", 310_000L)

        assertFalse(PlaybackQueueDeduplicator.isSameComposition(adeleHello, lionelHello))
        assertFalse(PlaybackQueueDeduplicator.isSameComposition(adeleHello, solveigHello))
        assertFalse(PlaybackQueueDeduplicator.isSameComposition(adeleSlowed, lionelHello))
        assertFalse(PlaybackQueueDeduplicator.isSameComposition(adeleHello, solveigClub))

        // Same title + nearly identical duration by different artists
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_m1", "Monster", "Eminem", 250_000L),
                track("youtube_m2", "Monster", "Imagine Dragons", 249_000L)
            )
        )

        // Similar artist names
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_a1", "Fire", "Sam"),
                track("youtube_a2", "Fire", "Sam Smith")
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_a3", "Stay", "Chris"),
                track("youtube_a4", "Stay", "Chris Brown")
            )
        )

        // Sequels, parts, prefixes, Ukrainian letters
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_u1", "The Unforgiven", "Metallica"),
                track("youtube_u2", "The Unforgiven II", "Metallica")
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_p1", "Another Brick in the Wall, Pt. 1", "Pink Floyd"),
                track("youtube_p2", "Another Brick in the Wall, Pt. 2", "Pink Floyd")
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("local_ua1", "Ніч над містом (Live)", "Квітка", isLocal = true),
                track("local_ua2", "Ніч над містом", "Луна", isLocal = true)
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("local_ua3", "Київ", "Ґанок", isLocal = true),
                track("local_ua4", "Киів", "Ґанок", isLocal = true)
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("youtube_o1", "Live Forever", "Oasis"),
                track("youtube_o2", "Forever", "Oasis")
            )
        )
        assertFalse(
            PlaybackQueueDeduplicator.isSameComposition(
                track("local_g1", "Track 01", "<unknown>", isLocal = true),
                track("local_g2", "Track 01", "<unknown>", isLocal = true)
            )
        )
        assertEquals("", PlaybackQueueDeduplicator.buildCompositionSignature("<unknown>", "Track 01"))
    }

    @Test
    fun autoplayBoundary_blocksDuplicatesOfSeedEarlierQueueAndBatchVariantsWhileKeepingHomonyms() {
        val firstInQueue = track("soundcloud_q1", "Blinding Lights (Slowed + Reverb)", "The Weeknd", 230_000L)
        val lastInQueue = track("youtube_q2", "Save Your Tears", "The Weeknd", 215_000L)
        val currentQueue = listOf(firstInQueue, lastInQueue)

        val candidates = listOf(
            track("youtube_ap1", "Save Your Tears (Official Music Video)", "TheWeekndVEVO", 248_000L),
            track("youtube_ap2", "Blinding Lights - Remastered 2023", "The Weeknd - Topic", 200_000L),
            track("youtube_ap3", "The Weeknd - Blinding Lights | Lyrics", "7clouds", 201_000L),
            track("youtube_ap4", "In Your Eyes", "The Weeknd", 237_000L),
            track("soundcloud_ap5", "In Your Eyes (Kenny G Remix)", "The Weeknd", 240_000L),
            track("youtube_ap6", "Hello", "Adele", 295_000L),
            track("youtube_ap7", "Hello", "Lionel Richie", 249_000L)
        )

        val filtered = AutoplayService.filterAutoplayCandidates(
            candidates = candidates,
            seedTrack = lastInQueue,
            existingIds = currentQueue.map { it.id }.toSet(),
            excludedSignatures = currentQueue.map { AutoplayService.buildTrackSignature(it.artist, it.title) }.toSet(),
            existingTracks = currentQueue
        )

        val toAppend = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = filtered,
            existingTracks = currentQueue + lastInQueue
        )

        assertEquals(
            listOf("youtube_ap4", "youtube_ap6", "youtube_ap7"),
            toAppend.map { it.id }
        )
    }

    @Test
    fun simulatedPlaybackTransition_repeatOff_preservesSearchResultsAdvancesWithoutRepeatsAndStopsAtEnd() {
        val controller = FakePlaybackController(repeatMode = PlaybackState.REPEAT_MODE_OFF)

        // Synthetic search results with multiple versions + distinct Beacon track + next distinct Amber song
        val searchResults = listOf(
            track("youtube_sh_orig", "Silent Harbor", "Amber", 210_000L),
            track("youtube_sh_rem", "Silent Harbor (Remastered 2024)", "Amber - Topic", 210_000L),
            track("youtube_sh_vid", "Amber - Silent Harbor (Official Video)", "AmberVEVO", 216_000L),
            track("soundcloud_sh_amber_rmx", "Amber - Silent Harbor (Beacon Remix)", "Beacon", 220_000L),
            track("soundcloud_sh_beacon_slow", "Silent Harbor (Slowed)", "Beacon", 240_000L),
            track("youtube_123", "Northern Lights", "Amber", 195_000L),
            track("soundcloud_nl_dup", "Northern Lights (Official Audio)", "Amber Official", 196_000L)
        )

        // Exact version selected by user: Silent Harbor (Remastered 2024)
        val selected = searchResults[1]
        val built = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(searchResults, selected)

        // All search results remain untouched for user selection
        assertEquals(7, searchResults.size)
        assertEquals(0, built.startIndex)
        assertEquals(
            listOf("youtube_sh_rem", "soundcloud_sh_beacon_slow", "youtube_123"),
            built.tracks.map { it.id }
        )

        controller.setQueue(built.tracks, built.startIndex, autoPlay = true)
        val playedIds = mutableListOf(controller.playbackState.value.currentTrack!!.id)

        // Track 0 ends -> automatically transitions to Beacon's distinct Silent Harbor (Slowed)
        controller.simulateTrackEnded()
        assertEquals("soundcloud_sh_beacon_slow", controller.playbackState.value.currentTrack?.id)
        playedIds.add(controller.playbackState.value.currentTrack!!.id)

        // Track 1 ends -> automatically transitions to Northern Lights (youtube_123)
        controller.simulateTrackEnded()
        assertEquals("youtube_123", controller.playbackState.value.currentTrack?.id)
        playedIds.add(controller.playbackState.value.currentTrack!!.id)

        // Track 2 (last in initial queue) ends with REPEAT_MODE_OFF -> autoplay boundary fires
        controller.simulateTrackEnded()
        val endState = controller.playbackState.value
        assertTrue(endState.isEnded)
        assertFalse(endState.hasNext)
        assertEquals(PlaybackState.REPEAT_MODE_OFF, endState.repeatMode)

        // Synthetic autoplay response includes duplicates/remasters + soundcloud_123 (same numeric ID as youtube_123!)
        val autoplayPool = listOf(
            track("youtube_ap_dup1", "Silent Harbor (Official Video)", "AmberVEVO", 215_000L),
            track("youtube_ap_dup2", "Northern Lights - Remastered 2024", "Amber - Topic", 195_000L),
            track("soundcloud_123", "Midnight Pine", "Cedar", 205_000L),
            track("youtube_ap_fresh2", "Cold Wave", "Delta", 202_000L),
            track("soundcloud_ap_dup3", "Cold Wave (Remix)", "Delta", 210_000L)
        )
        val existingQueue = endState.queue
        val seed = endState.currentTrack!!
        val filteredAutoplay = AutoplayService.filterAutoplayCandidates(
            candidates = autoplayPool,
            seedTrack = seed,
            existingIds = existingQueue.map { it.id }.toSet(),
            excludedSignatures = existingQueue.map { AutoplayService.buildTrackSignature(it.artist, it.title) }.toSet(),
            existingTracks = existingQueue
        )
        val toAppend = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = filteredAutoplay,
            existingTracks = existingQueue + seed
        )
        assertEquals(listOf("soundcloud_123", "youtube_ap_fresh2"), toAppend.map { it.id })

        controller.addTracksToQueue(toAppend)
        assertTrue(
            MainPlayerViewModel.shouldAutoplayAdvanceAfterAppend(
                isEnded = endState.isEnded,
                isPlaying = endState.isPlaying,
                userManuallyPaused = false
            )
        )
        controller.playNext()
        assertEquals("soundcloud_123", controller.playbackState.value.currentTrack?.id)
        playedIds.add(controller.playbackState.value.currentTrack!!.id)

        // Midnight Pine ends -> transitions to Cold Wave
        controller.simulateTrackEnded()
        assertEquals("youtube_ap_fresh2", controller.playbackState.value.currentTrack?.id)
        playedIds.add(controller.playbackState.value.currentTrack!!.id)

        // Cold Wave ends -> autoplay returns only duplicates -> no append, playback stays ended (zero repeats!)
        controller.simulateTrackEnded()
        val finalState = controller.playbackState.value
        val duplicatesOnly = PlaybackQueueDeduplicator.filterTracksAgainstExisting(
            candidates = listOf(
                track("youtube_dup_end1", "Silent Harbor", "Amber"),
                track("youtube_dup_end2", "Midnight Pine (Official Audio)", "Cedar"),
                track("youtube_dup_end3", "Cold Wave (Slowed)", "Delta")
            ),
            existingTracks = finalState.queue
        )
        assertTrue(duplicatesOnly.isEmpty())
        assertTrue(finalState.isEnded)
        assertFalse(finalState.isPlaying)
        assertEquals(
            listOf("youtube_sh_rem", "soundcloud_sh_beacon_slow", "youtube_123", "soundcloud_123", "youtube_ap_fresh2"),
            playedIds
        )
        assertEquals(playedIds.size, playedIds.toSet().size)
    }

    @Test
    fun selectingLaterDuplicateVersion_placesOtherDistinctCompositionsNext() {
        val results = listOf(
            track("youtube_h1", "Hello", "Adele"),
            track("youtube_h2", "Hello", "Lionel Richie"),
            track("youtube_h3", "Hello (Live at BBC)", "Adele"),
            track("youtube_h4", "Skyfall", "Adele")
        )

        val queue = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(results, results[2])
        assertEquals(0, queue.startIndex)
        assertEquals(
            listOf("youtube_h3", "youtube_h4", "youtube_h2"),
            queue.tracks.map { it.id }
        )
    }

    @Test
    fun radioLiveStreamsAreNotDeduplicatedAsSongs() {
        val r1 = track("radio_1", "Hit FM", "Ukraine", durationMs = 0L, isLiveStream = true)
        val r2 = track("radio_2", "Hit FM", "Ukraine", durationMs = 0L, isLiveStream = true)
        val queue = PlaybackQueueDeduplicator.buildSearchPlaybackQueue(listOf(r1, r2), r2)
        assertEquals(1, queue.startIndex)
        assertEquals(listOf("radio_1", "radio_2"), queue.tracks.map { it.id })
    }

    /** Minimal deterministic PlayerController simulating sequential playback and Repeat=OFF end state. */
    private class FakePlaybackController(repeatMode: Int) : PlayerController {
        private var tracks: MutableList<AudioTrack> = mutableListOf()
        private var currentIndex: Int = -1
        private var currentRepeatMode: Int = repeatMode
        private val _state = MutableStateFlow(PlaybackState(repeatMode = repeatMode))
        override val playbackState: StateFlow<PlaybackState> = _state.asStateFlow()

        private fun publish(isPlaying: Boolean, isEnded: Boolean) {
            val current = tracks.getOrNull(currentIndex)
            _state.value = PlaybackState(
                currentTrack = current,
                isPlaying = isPlaying,
                isEnded = isEnded,
                queue = tracks.toList(),
                hasNext = currentIndex in 0 until (tracks.size - 1),
                hasPrevious = currentIndex > 0,
                repeatMode = currentRepeatMode,
                durationMs = current?.durationMs ?: 0L,
                currentPositionMs = if (isEnded) (current?.durationMs ?: 0L) else 0L
            )
        }

        fun simulateTrackEnded() {
            if (currentIndex < 0 || tracks.isEmpty()) return
            if (currentRepeatMode == PlaybackState.REPEAT_MODE_ONE) {
                publish(isPlaying = true, isEnded = false)
                return
            }
            if (currentIndex + 1 < tracks.size) {
                currentIndex += 1
                publish(isPlaying = true, isEnded = false)
            } else if (currentRepeatMode == PlaybackState.REPEAT_MODE_ALL) {
                currentIndex = 0
                publish(isPlaying = true, isEnded = false)
            } else {
                publish(isPlaying = false, isEnded = true)
            }
        }

        override fun setQueue(tracks: List<AudioTrack>, startIndex: Int, autoPlay: Boolean, startPositionMs: Long) {
            this.tracks = tracks.toMutableList()
            this.currentIndex = if (tracks.isEmpty()) -1 else startIndex.coerceIn(0, tracks.lastIndex)
            publish(isPlaying = autoPlay && currentIndex >= 0, isEnded = false)
        }

        override fun addTracksToQueue(tracks: List<AudioTrack>) {
            this.tracks.addAll(tracks)
            publish(isPlaying = _state.value.isPlaying, isEnded = _state.value.isEnded)
        }

        override fun playNext() {
            if (currentIndex + 1 < tracks.size) {
                currentIndex += 1
                publish(isPlaying = true, isEnded = false)
            }
        }

        override fun play() = publish(isPlaying = true, isEnded = false)
        override fun pause() = publish(isPlaying = false, isEnded = _state.value.isEnded)
        override fun playPrevious() {
            if (currentIndex > 0) {
                currentIndex -= 1
                publish(isPlaying = true, isEnded = false)
            }
        }
        override fun seekTo(positionMs: Long) {}
        override fun playTrack(track: AudioTrack, startPositionMs: Long) = setQueue(listOf(track), 0, true, startPositionMs)
        override fun setShuffleMode(enabled: Boolean) {}
        override fun toggleShuffle() {}
        override fun setRepeatMode(repeatMode: Int) {
            currentRepeatMode = repeatMode
            publish(isPlaying = _state.value.isPlaying, isEnded = _state.value.isEnded)
        }
        override fun cycleRepeatMode() {}
        override fun addToQueue(track: AudioTrack) = addTracksToQueue(listOf(track))
        override fun removeFromQueue(index: Int) {}
        override fun skipToQueueItem(index: Int) {}
        override fun moveQueueItem(fromIndex: Int, toIndex: Int) {}
        override fun release() {}
    }
}
