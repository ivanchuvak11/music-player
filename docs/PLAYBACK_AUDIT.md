# Playback and mix verification

Local working tree based on 450bfa2. All playback inputs were invented. No network music, playback on a device or audio quality evaluation.

| Entry or state | Windows | Android | Expected end with repeat off |
|---|---|---|---|
| Home personal mix and similar tracks | Home + React provider fixture, simulated ended event | HomeScreen to playMix reviewed, JVM session tests | Only eligible, unseen candidates with autoplay enabled, otherwise stop |
| Curated and genre mixes, song radio | Home handlers reviewed, shared refill tested | OnlinePlaylistsManager and SimilarTracksDialog routes reviewed, shared filters tested | Same continuous policy |
| Search | TopGlassPill and real provider with mock audio | Search queue builder JVM tests and UI call review | Stop even with autoplay enabled |
| Favorites, playlists, local files, station lists | MediaView click through last item for each tab | Library and radio handlers reviewed, shared transport tested | Stop, no music refill from live stations |
| History, artist pages and album lists where available | Call review | Call review | Respect supplied order. No separate album player identified |
| Charts | Compact Home fixture and link handler review | Repository tests and link handler review | Open metadata link, leave queue alone |
| Next, Previous, seek, shuffle, repeat | Provider transitions with mocked media, island and browser actions | QueueTransport with simulated Media3 next/previous order | Manual navigation preserved, repeat one/all remain explicit |
| Manual edits, clear and stale async results | Add, move, remove, play next, clear and cancellation fixtures | Session tokens, exclusion and changed-queue tests, controller call review | Discard stale results |
| Resume | Saved last item in mounted provider | Persistence and recovery tests, cold widget transport | Restored queue is finite until a fresh mix starts |
| Failure, timeout, repeated page, concurrent end | Mocked provider, timers, error and pause during refill | Session admission and recovery JVM tests, coroutine timeout reviewed | Never fall back to a played track |

Windows production frontend built. 42 tests passed across mixSequence, playbackQueue, playbackTransition, homeCompact, homeRecommendationFeed, homeRecommendations and chartsApi. Browser fixture counts of 728 compact checks across six runs, 17 Home feed checks and 52 transition checks are nested assertions.

Android offline assembleDebug succeeded. 43 tests passed and one optional chart file replay skipped. Selected suites were MixSequenceTest, QueueTransportTest, PlaybackQueueDeduplicatorTest, PlaybackRecoveryAndQueuePersistenceTest, the filterAutoplayCandidates case in AutoplayAndSimilarTracksTest, MusicPlayerServiceSecurityTest, ChartsRepositoryTest and HomeShelfLayoutTest.

The 11 paired synthetic order checks cover declared genre versus title, Ukrainian jazz, artist aliases and versions, genre drift, weak metadata, artist variety, explicit mood tags, current artist, mixed scripts, accidental substrings and a sparse original seed. This measures agreement with predefined examples only. Script does not establish vocal language. The algorithm does not measure audio, tempo or mood. Initial curated pools and direct related results can have weaker evidence than strict refill searches. Ties retain source order.

Before release test installed Windows and Android clients with authorized synthetic media. Check real Media3 shuffle and repeat, notification, Bluetooth, widget after process death, foreground/background handoff during refill, native global shortcuts, 3D controls and interruptions during buffering. Verify candidate relevance separately with permitted representative metadata and human review.
