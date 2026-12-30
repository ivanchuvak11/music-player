import React, { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import {
  addFavoriteRadio,
  addFavoriteTrack,
  addTrackToServerPlaylist,
  checkHealth,
  createServerPlaylist,
  deleteServerPlaylist,
  getFavoriteRadios,
  getFavoriteTracks,
  getPopularRadio,
  getUserPlaylists,
  login as apiLogin,
  mapRadioStationToTrack,
  register as apiRegister,
  removeFavoriteRadio,
  removeFavoriteTrack,
  removeTrackFromServerPlaylist,
  revokeToken,
  searchSoundCloud,
  searchYouTube,
} from '../api/musicApi';
import { getServerUrl, loadAuthSession, onAuthExpired, saveAuthSession } from '../api/client';
import { fetchLyrics } from '../api/lyricsApi';
import { audioEngine } from '../audio/audioEngine';
import {
  getIslandHostHealth,
  isLocalLauncherRuntime,
  isTauriRuntime,
  pushIslandStateToHost,
  registerToggleShortcutInTauri,
  subscribeHostActions,
  toggleIslandOnHost,
} from '../bridge/tauriBridge';
import {
  applyThemeToDocument,
  artworkPaletteForSeed,
  DEFAULT_ACCENT_HEX,
  DEFAULT_BACKGROUND_HEX,
  extractColorsFromArtwork,
} from '../theme/appearance';
import type {
  AmbientLevel,
  AppRoute,
  AuthSession,
  LrcLine,
  MediaTab,
  RadioStation,
  RepeatMode,
  UnifiedTrack,
  UserPlaylist,
} from '../types/music';
import { matchesBind, prettyBind } from '../utils/format';
import {
  buildTitleKey,
  buildTrackSignature,
  fetchSimilarAndAutoplayTracks,
  isQualitySong,
} from '../utils/musicDiscovery';
import { filterAutoplayTracksAgainstExisting } from '../utils/playbackQueue';

export const EQ_PRESETS: Record<string, number[]> = {
  Flat: [0, 0, 0, 0, 0],
  'Bass & Crisp': [6, 3, -2, 2, 5],
  Вокал: [-2, 1, 5, 4, 1],
  'Чіткі високі': [-5, -2, 4, 6, 3],
  Underwater: [4, 2, -6, -7, -8],
  Клуб: [7, 4, -1, 3, 6],
};

export const DEFAULT_TOGGLE_ISLAND_BIND = 'Alt+Q';

const STORAGE_KEY = 'mp_pc_app_state_v1';
const POS_STORAGE_KEY = 'mp_pc_playback_pos_v1';
const MAX_SIMILAR_CACHE = 60;

const HOME_FEED_PAIRS: Array<{ sc: string; yt: string }> = [
  { sc: 'ukrainian pop hits', yt: 'українські хіти 2025 official' },
  { sc: 'ukrainian rock indie', yt: 'Океан Ельзи Бумбокс Антитіла official' },
  { sc: 'phonk drift', yt: 'phonk drift Kordhell DVRST' },
  { sc: 'pop hits 2025', yt: 'pop hits official music video' },
  { sc: 'chill lofi beats', yt: 'lofi hip hop chill beat track' },
  { sc: 'synthwave retrowave', yt: 'synthwave retrowave night drive track' },
];

const LOCAL_AUDIO_EXT_RE = /\.(mp3|flac|wav|ogg|opus|m4a|aac|webm|weba|wma)$/i;

function isSyncableRemoteTrack(t: UnifiedTrack): boolean {
  return t.source !== 'local';
}

function loadSavedPosition(trackUid: string | null | undefined): number {
  if (!trackUid) return 0;
  try {
    const raw = localStorage.getItem(POS_STORAGE_KEY);
    if (!raw) return 0;
    const parsed = JSON.parse(raw) as { uid?: string; sec?: number };
    if (parsed?.uid === trackUid && typeof parsed.sec === 'number' && Number.isFinite(parsed.sec) && parsed.sec > 0) {
      return parsed.sec;
    }
  } catch {
    // ignore
  }
  return 0;
}

function savePlaybackPosition(uid: string | null, sec: number) {
  try {
    if (!uid) {
      localStorage.removeItem(POS_STORAGE_KEY);
      return;
    }
    localStorage.setItem(POS_STORAGE_KEY, JSON.stringify({ uid, sec: Math.max(0, Math.floor(sec)) }));
  } catch {
    // ignore
  }
}

interface PersistedState {
  bgHex: string;
  accentHex: string;
  ambientLevel: AmbientLevel;
  likedTracks: UnifiedTrack[];
  recentTracks: UnifiedTrack[];
  playlists: UserPlaylist[];
  favRadioIds: string[];
  favoriteRadios: RadioStation[];
  searchHistory: string[];
  eqEnabled: boolean;
  eqBands: number[];
  eqPreset: string;
  savedCustomEqBands: number[];
  autoPreamp: boolean;
  bassBoost: boolean;
  loudness: boolean;
  volume: number;
  shuffle: boolean;
  repeatMode: RepeatMode;
  autoplayEnabled: boolean;
  lastTrack: UnifiedTrack | null;
  lastPositionSec: number;
  savedQueue: UnifiedTrack[];
  toggleIslandBind: string;
}

function loadPersisted(): PersistedState {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (raw) {
      const p = JSON.parse(raw) as Partial<PersistedState> & { binds?: { toggleIsland?: string } };
      const migratedBind = p.toggleIslandBind || p.binds?.toggleIsland || DEFAULT_TOGGLE_ISLAND_BIND;
      const eqBands = Array.isArray(p.eqBands) && p.eqBands.length === 5 ? p.eqBands : [4, 2, -2, 3, 5];
      const savedCustomEqBands =
        Array.isArray(p.savedCustomEqBands) && p.savedCustomEqBands.length === 5 ? p.savedCustomEqBands : eqBands;
      const lastTrack = p.lastTrack && p.lastTrack.source !== 'local' ? p.lastTrack : null;
      const separatePos = loadSavedPosition(lastTrack?.uid);
      const fallbackPos = typeof p.lastPositionSec === 'number' && p.lastPositionSec > 0 ? p.lastPositionSec : 0;
      const sanitizedPlaylists = Array.isArray(p.playlists)
        ? p.playlists.map((pl) => ({
            ...pl,
            tracks: Array.isArray(pl.tracks) ? pl.tracks.filter(isSyncableRemoteTrack) : [],
          }))
        : [];
      return {
        bgHex: p.bgHex || DEFAULT_BACKGROUND_HEX,
        accentHex: p.accentHex || DEFAULT_ACCENT_HEX,
        ambientLevel: p.ambientLevel || 'soft',
        likedTracks: Array.isArray(p.likedTracks) ? p.likedTracks.filter(isSyncableRemoteTrack) : [],
        recentTracks: Array.isArray(p.recentTracks) ? p.recentTracks.filter(isSyncableRemoteTrack) : [],
        playlists: sanitizedPlaylists,
        favRadioIds: Array.isArray(p.favRadioIds) ? p.favRadioIds : [],
        favoriteRadios: Array.isArray(p.favoriteRadios) ? p.favoriteRadios : [],
        searchHistory: Array.isArray(p.searchHistory) ? p.searchHistory : ['Kalush Stefania', 'Lofi', 'Radio Jazz'],
        eqEnabled: p.eqEnabled ?? true,
        eqBands,
        eqPreset: p.eqPreset || 'Custom',
        savedCustomEqBands,
        autoPreamp: p.autoPreamp ?? true,
        bassBoost: p.bassBoost ?? true,
        loudness: p.loudness ?? false,
        volume: typeof p.volume === 'number' ? p.volume : 74,
        shuffle: Boolean(p.shuffle),
        repeatMode:
          typeof p.autoplayEnabled !== 'boolean'
            ? 'off'
            : p.repeatMode === 'one' || p.repeatMode === 'all' || p.repeatMode === 'off'
              ? p.repeatMode
              : 'off',
        autoplayEnabled: typeof p.autoplayEnabled === 'boolean' ? p.autoplayEnabled : true,
        lastTrack,
        lastPositionSec: separatePos > 0 ? separatePos : fallbackPos,
        savedQueue: Array.isArray(p.savedQueue) ? p.savedQueue.filter(isSyncableRemoteTrack).slice(0, 40) : [],
        toggleIslandBind: migratedBind,
      };
    }
  } catch {
    // ignore storage errors
  }
  return {
    bgHex: DEFAULT_BACKGROUND_HEX,
    accentHex: DEFAULT_ACCENT_HEX,
    ambientLevel: 'soft',
    likedTracks: [],
    recentTracks: [],
    playlists: [],
    favRadioIds: [],
    favoriteRadios: [],
    searchHistory: ['Kalush Stefania', 'Lofi', 'Radio Jazz'],
    eqEnabled: true,
    eqBands: [4, 2, -2, 3, 5],
    eqPreset: 'Custom',
    savedCustomEqBands: [4, 2, -2, 3, 5],
    autoPreamp: true,
    bassBoost: true,
    loudness: false,
    volume: 74,
    shuffle: false,
    repeatMode: 'off',
    autoplayEnabled: true,
    lastTrack: null,
    lastPositionSec: 0,
    savedQueue: [],
    toggleIslandBind: DEFAULT_TOGGLE_ISLAND_BIND,
  };
}

export interface PlayerContextValue {
  route: AppRoute;
  canGoBack: boolean;
  canGoForward: boolean;
  navigate: (route: AppRoute) => void;
  goBack: () => void;
  goForward: () => void;

  serverHealthy: boolean | null;
  session: AuthSession | null;
  signIn: (email: string, password: string) => Promise<void>;
  signUp: (username: string, email: string, password: string) => Promise<void>;
  signOut: () => void;

  featuredTracks: UnifiedTrack[];
  similarTracks: UnifiedTrack[];
  radioStations: RadioStation[];
  favoriteRadios: RadioStation[];
  localTracks: UnifiedTrack[];
  addLocalFiles: (files: FileList | File[]) => void;
  removeLocalTrack: (uid: string) => void;
  clearLocalTracks: () => void;
  refreshHomeFeed: (rotate?: boolean) => Promise<void>;
  feedLoading: boolean;

  currentTrack: UnifiedTrack | null;
  queue: UnifiedTrack[];
  queueOpen: boolean;
  setQueueOpen: (open: boolean) => void;
  isPlaying: boolean;
  isBuffering: boolean;
  duration: number;
  shuffle: boolean;
  toggleShuffle: () => void;
  repeatMode: RepeatMode;
  cycleRepeatMode: () => void;
  autoplayEnabled: boolean;
  toggleAutoplay: () => void;
  autoplayLoading: boolean;
  playTrack: (track: UnifiedTrack, listContext?: UnifiedTrack[]) => Promise<void>;
  playQueueList: (tracks: UnifiedTrack[], label?: string) => Promise<void>;
  togglePlay: () => void;
  nextTrack: () => void;
  prevTrack: () => void;
  seek: (sec: number) => void;
  playNext: (track: UnifiedTrack) => void;
  addToQueue: (track: UnifiedTrack) => void;
  removeFromQueue: (uid: string) => void;
  moveQueueItem: (fromIndex: number, toIndex: number) => void;
  moveQueueItemUp: (index: number) => void;
  clearQueue: () => void;

  volume: number;
  muted: boolean;
  setVolume: (vol: number) => void;
  toggleMute: () => void;

  likedTracks: UnifiedTrack[];
  isLiked: (uid: string) => boolean;
  toggleLike: (track: UnifiedTrack) => Promise<void>;
  favRadioIds: string[];
  isFavRadio: (stationId: string) => boolean;
  toggleFavRadio: (station: RadioStation) => Promise<void>;
  recentTracks: UnifiedTrack[];
  clearRecent: () => void;
  playlists: UserPlaylist[];
  createPlaylist: (name: string) => Promise<string | null>;
  renamePlaylist: (id: string, name: string) => void;
  deletePlaylist: (id: string) => Promise<void>;
  addTrackToPlaylist: (playlistId: string, track: UnifiedTrack) => Promise<void>;
  removeTrackFromPlaylist: (playlistId: string, uid: string) => Promise<void>;

  searchHistory: string[];
  saveSearchQuery: (q: string) => void;
  removeSearchQuery: (q: string) => void;
  clearSearchHistory: () => void;

  lyrics: LrcLine[];
  lyricsSynced: boolean;
  lyricsLoading: boolean;
  stageLyrics: boolean;
  setStageLyrics: (v: boolean) => void;
  mediaTab: MediaTab;
  setMediaTab: (t: MediaTab) => void;

  eqEnabled: boolean;
  setEqEnabled: (v: boolean) => void;
  eqBands: number[];
  savedCustomEqBands: number[];
  eqPreset: string;
  setEqBand: (index: number, db: number) => void;
  applyEqPreset: (name: string) => void;
  applyCustomEqPreset: () => void;
  autoPreamp: boolean;
  setAutoPreamp: (v: boolean) => void;
  bassBoost: boolean;
  setBassBoost: (v: boolean) => void;
  loudness: boolean;
  setLoudness: (v: boolean) => void;

  sleepMinutes: number;
  sleepSecondsLeft: number;
  setSleepTimer: (minutes: number) => void;

  bgHex: string;
  accentHex: string;
  ambientLevel: AmbientLevel;
  setBgHex: (hex: string) => void;
  setAccentHex: (hex: string) => void;
  setAmbientLevel: (level: AmbientLevel) => void;
  resetTheme: () => void;

  toggleIslandBind: string;
  setToggleIslandBind: (combo: string) => void;
  resetToggleIslandBind: () => void;
  recordingBind: boolean;
  setRecordingBind: (v: boolean) => void;

  islandHostConnected: boolean;
  hotkeyRegistered: boolean;
  islandVisible: boolean;
  toggleIsland: () => void;

  toastMessage: string | null;
  showToast: (msg: string) => void;
  resetAllData: () => void;
}

export interface PlaybackTimeValue {
  currentTime: number;
  duration: number;
  seek: (sec: number) => void;
}

const PlayerContext = createContext<PlayerContextValue | null>(null);
const PlaybackTimeContext = createContext<PlaybackTimeValue | null>(null);

function parseLocalFilename(filename: string): { title: string; artist: string } {
  const base = filename.replace(/\.[^.]+$/, '').trim();
  const sep = base.indexOf(' - ');
  if (sep > 0 && sep < base.length - 3) {
    return {
      artist: base.slice(0, sep).trim(),
      title: base.slice(sep + 3).trim(),
    };
  }
  return { title: base || filename, artist: 'Локальний файл ПК' };
}

function readAudioDurationMs(blobUrl: string): Promise<number> {
  return new Promise((resolve) => {
    const tmp = new Audio();
    tmp.preload = 'metadata';
    const done = (val: number) => {
      tmp.src = '';
      resolve(val);
    };
    tmp.addEventListener('loadedmetadata', () => {
      done(Number.isFinite(tmp.duration) && tmp.duration > 0 ? Math.round(tmp.duration * 1000) : 0);
    }, { once: true });
    tmp.addEventListener('error', () => done(0), { once: true });
    window.setTimeout(() => done(0), 3000);
    tmp.src = blobUrl;
  });
}

export const PlayerProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const initial = useMemo(() => loadPersisted(), []);

  const [route, setRoute] = useState<AppRoute>('home');
  const [history, setHistory] = useState<AppRoute[]>(['home']);
  const [historyIdx, setHistoryIdx] = useState(0);

  const [serverHealthy, setServerHealthy] = useState<boolean | null>(null);
  const [session, setSession] = useState<AuthSession | null>(() => loadAuthSession());

  const [featuredTracks, setFeaturedTracks] = useState<UnifiedTrack[]>([]);
  const [similarTracks, setSimilarTracks] = useState<UnifiedTrack[]>([]);
  const [radioStations, setRadioStations] = useState<RadioStation[]>([]);
  const [favoriteRadios, setFavoriteRadios] = useState<RadioStation[]>(initial.favoriteRadios);
  const [localTracks, setLocalTracks] = useState<UnifiedTrack[]>([]);
  const [feedLoading, setFeedLoading] = useState(false);

  const [currentTrack, setCurrentTrack] = useState<UnifiedTrack | null>(initial.lastTrack);
  const [queue, setQueue] = useState<UnifiedTrack[]>(initial.savedQueue);
  const [queueOpen, setQueueOpen] = useState(false);
  const [mediaTab, setMediaTab] = useState<MediaTab>('favorites');
  const [isPlaying, setIsPlaying] = useState(false);
  const [isBuffering, setIsBuffering] = useState(false);
  const [currentTime, setCurrentTime] = useState(initial.lastPositionSec);
  const [duration, setDuration] = useState(initial.lastTrack?.durationMs ? initial.lastTrack.durationMs / 1000 : 0);
  const [shuffle, setShuffle] = useState(initial.shuffle);
  const [repeatMode, setRepeatMode] = useState<RepeatMode>(initial.repeatMode);
  const [autoplayEnabled, setAutoplayEnabled] = useState(initial.autoplayEnabled);
  const [autoplayLoading, setAutoplayLoading] = useState(false);

  const currentTimeRef = useRef(currentTime);
  currentTimeRef.current = currentTime;
  const currentTrackRef = useRef<UnifiedTrack | null>(currentTrack);
  currentTrackRef.current = currentTrack;
  const queueRef = useRef<UnifiedTrack[]>(queue);
  queueRef.current = queue;
  const resumeSecRef = useRef<number>(initial.lastPositionSec);
  const fadeStartedRef = useRef(false);
  const similarCacheRef = useRef(new Map<string, UnifiedTrack[]>());
  const homeFeedIdxRef = useRef(0);
  const playedUidsRef = useRef<string[]>([]);
  const playedSignaturesRef = useRef<string[]>([]);
  const playedTracksRef = useRef<UnifiedTrack[]>([]);
  const autoplayInFlightRef = useRef(false);
  const inFlightLikesRef = useRef(new Set<string>());
  const inFlightRadiosRef = useRef(new Set<string>());
  const localTracksRef = useRef<UnifiedTrack[]>([]);
  localTracksRef.current = localTracks;
  const inFlightPlaylistOpsRef = useRef(new Set<string>());

  const [volume, setVolumeState] = useState<number>(initial.volume);
  const volumeRef = useRef<number>(initial.volume);
  volumeRef.current = volume;
  const preMuteVolumeRef = useRef<number>(initial.volume || 74);
  const [muted, setMuted] = useState(false);

  const [likedTracks, setLikedTracks] = useState<UnifiedTrack[]>(initial.likedTracks);
  const [favRadioIds, setFavRadioIds] = useState<string[]>(initial.favRadioIds);
  const [recentTracks, setRecentTracks] = useState<UnifiedTrack[]>(initial.recentTracks);
  const [playlists, setPlaylists] = useState<UserPlaylist[]>(initial.playlists);
  const playlistsRef = useRef<UserPlaylist[]>(playlists);
  playlistsRef.current = playlists;
  const [searchHistory, setSearchHistory] = useState<string[]>(initial.searchHistory);

  const [lyrics, setLyrics] = useState<LrcLine[]>([]);
  const [lyricsSynced, setLyricsSynced] = useState(false);
  const [lyricsLoading, setLyricsLoading] = useState(false);
  const [stageLyrics, setStageLyrics] = useState(false);

  const [eqEnabled, setEqEnabled] = useState(initial.eqEnabled);
  const [eqBands, setEqBands] = useState<number[]>(initial.eqBands);
  const [savedCustomEqBands, setSavedCustomEqBands] = useState<number[]>(initial.savedCustomEqBands);
  const [eqPreset, setEqPreset] = useState<string>(initial.eqPreset);
  const [autoPreamp, setAutoPreamp] = useState(initial.autoPreamp);
  const [bassBoost, setBassBoost] = useState(initial.bassBoost);
  const [loudness, setLoudness] = useState(initial.loudness);

  const [sleepMinutes, setSleepMinutes] = useState(0);
  const [sleepSecondsLeft, setSleepSecondsLeft] = useState(0);

  const [bgHex, setBgHex] = useState(initial.bgHex);
  const [accentHex, setAccentHex] = useState(initial.accentHex);
  const [ambientLevel, setAmbientLevel] = useState<AmbientLevel>(initial.ambientLevel);
  const [artColors, setArtColors] = useState<[string, string, string]>(() =>
    artworkPaletteForSeed(initial.lastTrack?.title || 'default', initial.lastTrack?.source),
  );

  const [toggleIslandBind, setToggleIslandBindState] = useState<string>(initial.toggleIslandBind);
  const [recordingBind, setRecordingBind] = useState(false);

  const [islandHostConnected, setIslandHostConnected] = useState(false);
  const [hotkeyRegistered, setHotkeyRegistered] = useState(false);
  const [islandVisible, setIslandVisible] = useState(false);
  const islandVisibleRef = useRef(false);
  islandVisibleRef.current = islandVisible;
  const [syncNonce, setSyncNonce] = useState(0);
  const lastPushedNonceRef = useRef(0);

  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const showToast = useCallback((msg: string) => {
    setToastMessage(msg);
    if (toastTimerRef.current) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToastMessage(null), 2600);
  }, []);

  // Persist library/settings ONLY when they actually change (no 250ms/5s full-library JSON churn)
  useEffect(() => {
    const data: PersistedState = {
      bgHex,
      accentHex,
      ambientLevel,
      likedTracks: likedTracks.filter(isSyncableRemoteTrack),
      recentTracks: recentTracks.filter(isSyncableRemoteTrack),
      playlists: playlists.map((pl) => ({
        ...pl,
        tracks: pl.tracks.filter(isSyncableRemoteTrack),
      })),
      favRadioIds,
      favoriteRadios,
      searchHistory,
      eqEnabled,
      eqBands,
      eqPreset,
      savedCustomEqBands,
      autoPreamp,
      bassBoost,
      loudness,
      volume,
      shuffle,
      repeatMode,
      autoplayEnabled,
      lastTrack: currentTrack && currentTrack.source !== 'local' ? currentTrack : null,
      lastPositionSec: 0,
      savedQueue: queue.filter(isSyncableRemoteTrack).slice(0, 40),
      toggleIslandBind,
    };
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(data));
    } catch {
      // ignore
    }
  }, [
    bgHex,
    accentHex,
    ambientLevel,
    likedTracks,
    recentTracks,
    playlists,
    favRadioIds,
    favoriteRadios,
    searchHistory,
    eqEnabled,
    eqBands,
    eqPreset,
    savedCustomEqBands,
    autoPreamp,
    bassBoost,
    loudness,
    volume,
    shuffle,
    repeatMode,
    autoplayEnabled,
    currentTrack,
    queue,
    toggleIslandBind,
  ]);

  // Persist tiny playback position separately every 5 seconds & on pause/unload
  const posBucket = Math.floor(currentTime / 5);
  useEffect(() => {
    const track = currentTrackRef.current;
    if (!track || track.source === 'radio' || track.source === 'local') return;
    savePlaybackPosition(track.uid, currentTimeRef.current);
  }, [posBucket, isPlaying, currentTrack?.uid]);

  useEffect(() => {
    const flushOnUnload = () => {
      const track = currentTrackRef.current;
      if (track && track.source !== 'radio' && track.source !== 'local') {
        savePlaybackPosition(track.uid, currentTimeRef.current);
      }
      for (const lt of localTracksRef.current) {
        if (lt.streamUrl?.startsWith('blob:')) URL.revokeObjectURL(lt.streamUrl);
      }
    };
    window.addEventListener('beforeunload', flushOnUnload);
    return () => window.removeEventListener('beforeunload', flushOnUnload);
  }, []);

  // Extract dominant palette from real artwork
  useEffect(() => {
    let cancelled = false;
    const seed = currentTrack?.title || currentTrack?.uid || 'default';
    void extractColorsFromArtwork(currentTrack?.artworkUrl, seed, currentTrack?.source).then((palette) => {
      if (!cancelled) setArtColors(palette);
    });
    return () => {
      cancelled = true;
    };
  }, [currentTrack?.uid, currentTrack?.artworkUrl]);

  // Apply theme CSS variables
  useEffect(() => {
    applyThemeToDocument({
      bgHex,
      accentHex,
      ambientLevel,
      artColors,
      isStage: route === 'stage',
    });
  }, [bgHex, accentHex, ambientLevel, artColors, route]);

  // Sync audio engine parameters
  useEffect(() => {
    audioEngine.setEq(eqEnabled, eqBands, bassBoost, autoPreamp, loudness);
  }, [eqEnabled, eqBands, bassBoost, autoPreamp, loudness]);

  useEffect(() => {
    audioEngine.setVolume(volume / 100);
  }, [volume]);

  // Keep UI session synced when refresh token expires or is revoked
  useEffect(() => {
    return onAuthExpired(() => {
      setSession(null);
      showToast('Сесія закінчилася — увійдіть ще раз.');
    });
  }, [showToast]);

  // Register global shortcut in Tauri runtime when bind changes & store real status
  useEffect(() => {
    if (!isTauriRuntime() || recordingBind) return;
    let cancelled = false;
    void registerToggleShortcutInTauri(toggleIslandBind).then((ok) => {
      if (!cancelled) setHotkeyRegistered(ok);
    });
    return () => {
      cancelled = true;
    };
  }, [toggleIslandBind, recordingBind]);

  // Check native island host connectivity on mount (do not race Tauri shortcut registration result)
  useEffect(() => {
    void getIslandHostHealth().then((h) => {
      setIslandHostConnected(h.connected);
      if (!isTauriRuntime()) {
        setHotkeyRegistered(h.hotkeyRegistered);
      }
      setIslandVisible(h.islandVisible);
    });
  }, []);

  // Push playback metadata (never authoritative visibility) to host.
  // Stop 4Hz currentTime traffic completely while the native island is hidden to save CPU/SSD!
  const islandTickTime = islandVisible ? currentTime : -1;
  useEffect(() => {
    const force = syncNonce !== lastPushedNonceRef.current;
    lastPushedNonceRef.current = syncNonce;
    void pushIslandStateToHost(
      {
        visible: islandVisible,
        volume,
        isPlaying,
        isBuffering,
        currentTime: currentTimeRef.current,
        duration,
        track: currentTrack,
        toggleIslandBind,
        accentHex,
        recordingBind,
      },
      force,
    );
  }, [
    islandVisible,
    volume,
    isPlaying,
    isBuffering,
    islandTickTime,
    duration,
    currentTrack,
    toggleIslandBind,
    accentHex,
    recordingBind,
    syncNonce,
  ]);

  const navigate = useCallback(
    (next: AppRoute) => {
      if (next !== route) {
        setHistory((prev) => [...prev.slice(0, historyIdx + 1), next]);
        setHistoryIdx((idx) => idx + 1);
      }
      setRoute(next);
    },
    [route, historyIdx],
  );

  const goBack = useCallback(() => {
    if (historyIdx > 0) {
      const nextIdx = historyIdx - 1;
      setHistoryIdx(nextIdx);
      setRoute(history[nextIdx]);
    }
  }, [history, historyIdx]);

  const goForward = useCallback(() => {
    if (historyIdx < history.length - 1) {
      const nextIdx = historyIdx + 1;
      setHistoryIdx(nextIdx);
      setRoute(history[nextIdx]);
    }
  }, [history, historyIdx]);

  const recordPlayedTrack = useCallback((track: UnifiedTrack) => {
    const uids = playedUidsRef.current;
    if (!uids.includes(track.uid)) {
      uids.push(track.uid);
      if (uids.length > 300) uids.splice(0, uids.length - 300);
    }
    const sig = buildTrackSignature(track.artist, track.title);
    if (sig) {
      const sigs = playedSignaturesRef.current;
      if (!sigs.includes(sig)) {
        sigs.push(sig);
        if (sigs.length > 300) sigs.splice(0, sigs.length - 300);
      }
    }
    const playedTracks = playedTracksRef.current;
    if (!playedTracks.some((t) => t.uid === track.uid)) {
      playedTracks.push(track);
      if (playedTracks.length > 120) playedTracks.splice(0, playedTracks.length - 120);
    }
  }, []);

  const pushRecent = useCallback((track: UnifiedTrack) => {
    setRecentTracks((prev) => [track, ...prev.filter((t) => t.uid !== track.uid)].slice(0, 16));
  }, []);

  const playTrack = useCallback(
    async (track: UnifiedTrack, listContext?: UnifiedTrack[], startAtSec = 0) => {
      resumeSecRef.current = 0;
      setCurrentTrack(track);
      setCurrentTime(startAtSec);
      setDuration(track.durationMs > 0 ? track.durationMs / 1000 : 0);
      recordPlayedTrack(track);
      pushRecent(track);

      if (listContext && listContext.length) {
        setQueue((prev) => {
          const prevCurIdx = prev.findIndex((x) => x.uid === currentTrackRef.current?.uid);
          // Keep unplayed user-queued tracks (and any added before playback started)
          const pendingUserQueued = prev.filter(
            (x, i) => x.isUserQueued && x.uid !== track.uid && (prevCurIdx === -1 ? true : i > prevCurIdx),
          );
          const cleanedContext = listContext.map((x) =>
            x.uid === track.uid ? { ...x, isUserQueued: false } : x,
          );
          if (!pendingUserQueued.length) {
            return cleanedContext;
          }
          const userUids = new Set(pendingUserQueued.map((x) => x.uid));
          const filtered = cleanedContext.filter((x) => !userUids.has(x.uid));
          const insertIdx = filtered.findIndex((x) => x.uid === track.uid);
          if (insertIdx === -1) return [...pendingUserQueued, ...filtered];
          return [...filtered.slice(0, insertIdx + 1), ...pendingUserQueued, ...filtered.slice(insertIdx + 1)];
        });
      } else {
        setQueue((prev) =>
          prev.some((x) => x.uid === track.uid)
            ? prev.map((x) => (x.uid === track.uid ? { ...x, isUserQueued: false } : x))
            : [{ ...track, isUserQueued: false }, ...prev],
        );
      }

      await audioEngine.loadAndPlay(track, getServerUrl(), startAtSec);
    },
    [pushRecent, recordPlayedTrack],
  );

  const playQueueList = useCallback(
    async (tracks: UnifiedTrack[], label?: string) => {
      if (!tracks.length) return;
      resumeSecRef.current = 0;
      const cleaned = tracks.map((t) => ({ ...t, isUserQueued: false }));
      setQueue(cleaned);
      if (label) showToast(`Запущено: ${label} (${cleaned.length})`);
      setCurrentTrack(cleaned[0]);
      setCurrentTime(0);
      setDuration(cleaned[0].durationMs > 0 ? cleaned[0].durationMs / 1000 : 0);
      recordPlayedTrack(cleaned[0]);
      pushRecent(cleaned[0]);
      await audioEngine.loadAndPlay(cleaned[0], getServerUrl(), 0);
    },
    [pushRecent, recordPlayedTrack, showToast],
  );

  const extendQueueWithAutoplay = useCallback(
    async (seedTrack: UnifiedTrack, playFirstNew = false): Promise<UnifiedTrack[]> => {
      if (autoplayInFlightRef.current) return [];
      if (seedTrack.source === 'radio' || seedTrack.source === 'local') return [];
      autoplayInFlightRef.current = true;
      setAutoplayLoading(true);
      try {
        const currentQ = queueRef.current;
        const excludedUids = new Set<string>([
          ...currentQ.map((t) => t.uid),
          ...playedUidsRef.current,
          seedTrack.uid,
        ]);
        const excludedSignatures = new Set<string>(playedSignaturesRef.current);
        for (const t of currentQ) {
          const sig = buildTrackSignature(t.artist, t.title);
          if (sig) excludedSignatures.add(sig);
        }
        const seedSig = buildTrackSignature(seedTrack.artist, seedTrack.title);
        if (seedSig) excludedSignatures.add(seedSig);

        const fresh = await fetchSimilarAndAutoplayTracks(
          seedTrack,
          excludedUids,
          excludedSignatures,
          18,
          [...currentQ, ...playedTracksRef.current, seedTrack],
        );

        let added = fresh;
        // If all strict candidates were already played, relax session history (still exclude current queue)
        if (added.length === 0) {
          const queueOnlyUids = new Set<string>([...currentQ.map((t) => t.uid), seedTrack.uid]);
          const queueOnlySigs = new Set<string>();
          for (const t of currentQ) {
            const sig = buildTrackSignature(t.artist, t.title);
            if (sig) queueOnlySigs.add(sig);
          }
          added = await fetchSimilarAndAutoplayTracks(
            seedTrack,
            queueOnlyUids,
            queueOnlySigs,
            18,
            [...currentQ, seedTrack],
          );
        }

        if (added.length > 0) {
          const liveQueue = queueRef.current;
          const uniqueNew = filterAutoplayTracksAgainstExisting(added, [...liveQueue, seedTrack]);
          if (uniqueNew.length > 0) {
            const nextQueue = [...liveQueue, ...uniqueNew];
            setQueue(nextQueue);
            if (playFirstNew) {
              await playTrack(uniqueNew[0], nextQueue);
            }
            return uniqueNew;
          }
        }
        return [];
      } catch {
        return [];
      } finally {
        autoplayInFlightRef.current = false;
        setAutoplayLoading(false);
      }
    },
    [playTrack],
  );

  const togglePlay = useCallback(() => {
    if (!currentTrack && featuredTracks.length > 0) {
      void playTrack(featuredTracks[0], featuredTracks);
      return;
    }
    if (currentTrack && !audioEngine.hasSource()) {
      const startAt = resumeSecRef.current > 0 ? resumeSecRef.current : 0;
      void playTrack(currentTrack, queue.length > 0 ? queue : featuredTracks, startAt);
      return;
    }
    void audioEngine.togglePlay();
  }, [currentTrack, featuredTracks, queue, playTrack]);

  const seek = useCallback((sec: number) => {
    if (!audioEngine.hasSource()) {
      resumeSecRef.current = sec;
      setCurrentTime(sec);
      return;
    }
    resumeSecRef.current = 0;
    audioEngine.seek(sec);
    setCurrentTime(sec);
  }, []);

  const nextTrack = useCallback(() => {
    const pool = queue.length > 0 ? queue : featuredTracks;
    if (!pool.length) return;
    if (shuffle && pool.length > 1) {
      const playedSet = new Set(playedUidsRef.current);
      const unplayed = pool.filter((t) => t.uid !== currentTrack?.uid && !playedSet.has(t.uid));
      if (
        unplayed.length <= 1 &&
        autoplayEnabled &&
        repeatMode === 'off' &&
        currentTrack &&
        currentTrack.source !== 'radio' &&
        currentTrack.source !== 'local'
      ) {
        if (unplayed.length === 1) {
          void playTrack(unplayed[0], pool);
          void extendQueueWithAutoplay(unplayed[0], false);
          return;
        }
        void extendQueueWithAutoplay(currentTrack, true);
        return;
      }
      const candidates = unplayed.length > 0 ? unplayed : pool.filter((t) => t.uid !== currentTrack?.uid);
      const pick = candidates[Math.floor(Math.random() * candidates.length)] || pool[0];
      void playTrack(pick, pool);
      return;
    }
    const idx = pool.findIndex((t) => t.uid === currentTrack?.uid);
    if (idx >= pool.length - 1) {
      if (
        repeatMode === 'off' &&
        autoplayEnabled &&
        currentTrack &&
        currentTrack.source !== 'radio' &&
        currentTrack.source !== 'local'
      ) {
        void extendQueueWithAutoplay(currentTrack, true);
        return;
      }
      if (repeatMode === 'off') {
        setIsPlaying(false);
        return;
      }
    }
    const next = pool[(idx + 1) % pool.length];
    void playTrack(next, pool);
  }, [queue, featuredTracks, shuffle, currentTrack, autoplayEnabled, repeatMode, playTrack, extendQueueWithAutoplay]);

  const prevTrack = useCallback(() => {
    if (currentTimeRef.current > 3 && currentTrack?.source !== 'radio') {
      seek(0);
      return;
    }
    const pool = queue.length > 0 ? queue : featuredTracks;
    if (!pool.length) return;
    const idx = pool.findIndex((t) => t.uid === currentTrack?.uid);
    const prev = pool[(idx - 1 + pool.length) % pool.length];
    void playTrack(prev, pool);
  }, [queue, featuredTracks, currentTrack, playTrack, seek]);

  const cycleRepeatMode = useCallback(() => {
    setRepeatMode((prev) => {
      const next: RepeatMode = prev === 'off' ? 'all' : prev === 'all' ? 'one' : 'off';
      showToast(
        next === 'one' ? 'Повтор: один трек' : next === 'all' ? 'Повтор: уся черга' : 'Повтор вимкнено',
      );
      return next;
    });
  }, [showToast]);

  const toggleAutoplay = useCallback(() => {
    setAutoplayEnabled((prev) => {
      const next = !prev;
      showToast(next ? 'Автопідбір треків увімкнено' : 'Автопідбір треків вимкнено');
      return next;
    });
  }, [showToast]);

  const handleEndedRef = useRef<() => void>(() => {});
  handleEndedRef.current = () => {
    if (repeatMode === 'one' && currentTrack) {
      setCurrentTime(0);
      void audioEngine.playFromStart();
      return;
    }
    const pool = queue.length > 0 ? queue : featuredTracks;
    if (repeatMode === 'off' && !shuffle && pool.length > 0) {
      const idx = pool.findIndex((t) => t.uid === currentTrack?.uid);
      if (idx >= pool.length - 1) {
        if (autoplayEnabled && currentTrack && currentTrack.source !== 'radio' && currentTrack.source !== 'local') {
          void extendQueueWithAutoplay(currentTrack, true).then((added) => {
            if (added.length === 0) setIsPlaying(false);
          });
          return;
        }
        setIsPlaying(false);
        return;
      }
    }
    nextTrack();
  };

  useEffect(() => {
    audioEngine.setCallbacks({
      onTimeUpdate: (cur, dur) => {
        setCurrentTime(cur);
        if (dur > 0) setDuration(dur);
      },
      onEnded: () => handleEndedRef.current(),
      onStateChange: (playing, buffering) => {
        setIsPlaying(playing);
        setIsBuffering(buffering);
      },
      onError: (msg) => showToast(msg),
    });
  }, [showToast]);

  // Proactive initial YouTube prefetch so first click starts instantly
  const initialYtPrefetchedRef = useRef(false);
  useEffect(() => {
    if (initialYtPrefetchedRef.current) return;
    const candidate =
      currentTrack?.source === 'youtube'
        ? currentTrack
        : featuredTracks.find((t) => t.source === 'youtube');
    if (candidate) {
      initialYtPrefetchedRef.current = true;
      audioEngine.prefetchTrack(candidate);
    }
  }, [currentTrack?.uid, featuredTracks]);

  // Prefetch upcoming YouTube track to eliminate delay
  useEffect(() => {
    if (!currentTrack || queue.length <= 1) return;
    const idx = queue.findIndex((t) => t.uid === currentTrack.uid);
    const upcoming = idx >= 0 ? queue[(idx + 1) % queue.length] : queue[0];
    if (upcoming && upcoming.uid !== currentTrack.uid && upcoming.source === 'youtube') {
      const nearEnd = duration > 30 && duration - currentTime <= 25;
      if (isPlaying || nearEnd) {
        audioEngine.prefetchTrack(upcoming);
      }
    }
  }, [currentTrack?.uid, queue, isPlaying, duration > 0 && duration - currentTime <= 25]);

  // Fetch LRCLIB lyrics when track changes
  useEffect(() => {
    if (!currentTrack || currentTrack.source === 'radio') {
      setLyrics([]);
      setLyricsSynced(false);
      setLyricsLoading(false);
      return;
    }
    let cancelled = false;
    setLyricsLoading(true);
    fetchLyrics(currentTrack.title, currentTrack.artist).then((result) => {
      if (!cancelled) {
        setLyrics(result.lines);
        setLyricsSynced(result.synced);
        setLyricsLoading(false);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [currentTrack?.uid]);

  // Proactive infinite autoplay: when <= 2 tracks remain after current, fetch fresh similar tracks
  useEffect(() => {
    if (!autoplayEnabled || repeatMode !== 'off') return;
    if (!currentTrack || currentTrack.source === 'radio' || currentTrack.source === 'local') return;
    if (queue.length === 0) return;
    const idx = queue.findIndex((t) => t.uid === currentTrack.uid);
    if (idx === -1) return;
    const remaining = queue.length - 1 - idx;
    if (remaining <= 2) {
      void extendQueueWithAutoplay(currentTrack, false);
    }
  }, [autoplayEnabled, repeatMode, currentTrack?.uid, queue.length, extendQueueWithAutoplay]);

  // Refresh "Similar by context" when current track changes (multi-query + vibe fallback)
  useEffect(() => {
    if (!currentTrack || currentTrack.source === 'radio' || currentTrack.source === 'local') return;
    const cacheKey = currentTrack.uid;
    const cached = similarCacheRef.current.get(cacheKey);
    if (cached) {
      setSimilarTracks(cached);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(async () => {
      try {
        const similar = await fetchSimilarAndAutoplayTracks(
          currentTrack,
          new Set([currentTrack.uid]),
          new Set(),
          20,
        );
        if (cancelled) return;
        const combined = [...similar, ...radioStations.slice(0, 3).map(mapRadioStationToTrack)];
        const seen = new Set<string>([currentTrack.uid]);
        const deduped = combined.filter((t) => {
          if (seen.has(t.uid)) return false;
          seen.add(t.uid);
          return true;
        });
        if (deduped.length >= 2) {
          if (similarCacheRef.current.size >= MAX_SIMILAR_CACHE) {
            const oldest = similarCacheRef.current.keys().next().value;
            if (oldest !== undefined) similarCacheRef.current.delete(oldest);
          }
          similarCacheRef.current.set(cacheKey, deduped);
          setSimilarTracks(deduped);
        }
      } catch {
        // ignore transient network errors
      }
    }, 550);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [currentTrack?.uid, radioStations.length]);

  // Initial feed from live backend (rotates queries & incorporates user taste on manual refresh)
  const likedTracksRef = useRef(likedTracks);
  likedTracksRef.current = likedTracks;
  const recentTracksRef = useRef(recentTracks);
  recentTracksRef.current = recentTracks;

  const refreshHomeFeed = useCallback(async (rotate = false) => {
    setFeedLoading(true);
    try {
      const healthy = await checkHealth();
      setServerHealthy(healthy);

      const pairA = rotate
        ? HOME_FEED_PAIRS[(homeFeedIdxRef.current + 1) % HOME_FEED_PAIRS.length]
        : HOME_FEED_PAIRS[0];
      const pairB = rotate
        ? HOME_FEED_PAIRS[(homeFeedIdxRef.current + 2) % HOME_FEED_PAIRS.length]
        : HOME_FEED_PAIRS[2];

      if (rotate) {
        homeFeedIdxRef.current = (homeFeedIdxRef.current + 2) % HOME_FEED_PAIRS.length;
      }

      const seedArtist = rotate
        ? (likedTracksRef.current[0]?.artist || recentTracksRef.current[0]?.artist || '')
            .replace(/\s*-\s*Topic$/i, '')
            .replace(/official/gi, '')
            .trim()
        : '';

      const scQueryA = seedArtist && homeFeedIdxRef.current % 4 === 2 ? seedArtist : pairA.sc;
      const ytQueryA = seedArtist && homeFeedIdxRef.current % 4 === 2 ? `${seedArtist} official` : pairA.yt;

      const [scResA, ytResA, scResB, ytResB, rdRes] = await Promise.allSettled([
        searchSoundCloud(scQueryA, 18),
        searchYouTube(ytQueryA, 18),
        searchSoundCloud(pairB.sc, 14),
        searchYouTube(pairB.yt, 14),
        getPopularRadio(20),
      ]);

      const scRaw = [
        ...(scResA.status === 'fulfilled' ? scResA.value : []),
        ...(scResB.status === 'fulfilled' ? scResB.value : []),
      ];
      const ytRaw = [
        ...(ytResA.status === 'fulfilled' ? ytResA.value : []),
        ...(ytResB.status === 'fulfilled' ? ytResB.value : []),
      ];
      const stations = rdRes.status === 'fulfilled' ? rdRes.value : [];

      const scClean = scRaw.filter((t) => isQualitySong(t));
      const ytClean = ytRaw.filter((t) => isQualitySong(t));
      const scTracks = scClean.length >= 4 ? scClean : scRaw;
      const ytTracks = ytClean.length >= 4 ? ytClean : ytRaw;

      const seenUids = new Set<string>();
      const seenTitles = new Set<string>();
      const addUnique = (target: UnifiedTrack[], track: UnifiedTrack) => {
        if (seenUids.has(track.uid)) return false;
        const tk = buildTitleKey(track.title);
        if (tk && seenTitles.has(tk)) return false;
        seenUids.add(track.uid);
        if (tk) seenTitles.add(tk);
        target.push(track);
        return true;
      };

      const mixedFeatured: UnifiedTrack[] = [];
      const maxLen = Math.max(ytTracks.length, scTracks.length);
      for (let i = 0; i < maxLen && mixedFeatured.length < 20; i++) {
        if (ytTracks[i]) addUnique(mixedFeatured, ytTracks[i]);
        if (mixedFeatured.length < 20 && scTracks[i]) addUnique(mixedFeatured, scTracks[i]);
      }
      if (!mixedFeatured.length && stations.length) {
        mixedFeatured.push(...stations.slice(0, 6).map(mapRadioStationToTrack));
      }

      const similarCandidates: UnifiedTrack[] = [
        ...scTracks.slice(4, 16),
        ...ytTracks.slice(4, 16),
        ...mixedFeatured.slice(8, 20),
        ...stations.slice(0, 3).map(mapRadioStationToTrack),
      ];
      const seenSimilar = new Set<string>();
      const dedupedSimilar = similarCandidates.filter((t) => {
        if (seenSimilar.has(t.uid)) return false;
        seenSimilar.add(t.uid);
        return true;
      }).slice(0, 20);

      setFeaturedTracks(mixedFeatured.slice(0, 20));
      setSimilarTracks((prev) =>
        rotate && dedupedSimilar.length ? dedupedSimilar : prev.length ? prev : dedupedSimilar,
      );
      setRadioStations(stations);
      setQueue((prev) => (prev.length ? prev : mixedFeatured.slice(0, 16)));
      setCurrentTrack((prev) => prev || mixedFeatured[0] || null);
    } catch {
      setServerHealthy(false);
      showToast('Не вдалося підключитися до сервера.');
    } finally {
      setFeedLoading(false);
    }
  }, [showToast]);

  useEffect(() => {
    void refreshHomeFeed();
  }, [refreshHomeFeed]);

  // Sync user favorites, playlists & favorite radios without wiping local items
  useEffect(() => {
    if (!session) return;
    let cancelled = false;
    (async () => {
      try {
        const [favs, pls, favRadios] = await Promise.all([
          getFavoriteTracks(),
          getUserPlaylists(),
          getFavoriteRadios().catch(() => [] as RadioStation[]),
        ]);
        if (cancelled) return;

        setLikedTracks((prev) => {
          const map = new Map<string, UnifiedTrack>();
          for (const t of favs) map.set(t.uid, t);
          for (const t of prev) {
            if (!map.has(t.uid)) map.set(t.uid, t);
          }
          return Array.from(map.values());
        });

        setPlaylists((prev) => {
          const localOnly = prev.filter((p) => !p.serverId);
          return [...pls, ...localOnly];
        });

        if (favRadios.length > 0) {
          setFavoriteRadios(favRadios);
          setFavRadioIds(favRadios.map((r) => r.stationId));
        }
      } catch {
        // keep local data
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [session?.userId]);

  const setVolume = useCallback((vol: number) => {
    const clamped = Math.max(0, Math.min(100, Math.round(vol)));
    setVolumeState(clamped);
    setMuted(clamped === 0);
    if (clamped > 0) preMuteVolumeRef.current = clamped;
  }, []);

  const toggleMute = useCallback(() => {
    if (volumeRef.current > 0) {
      preMuteVolumeRef.current = volumeRef.current;
      setVolumeState(0);
      setMuted(true);
      showToast('Звук вимкнено');
    } else {
      const restore = preMuteVolumeRef.current > 0 ? preMuteVolumeRef.current : 74;
      setVolumeState(restore);
      setMuted(false);
      showToast(`Звук увімкнено: ${restore}%`);
    }
  }, [showToast]);

  const toggleIsland = useCallback(() => {
    if (isLocalLauncherRuntime() && islandHostConnected) {
      void toggleIslandOnHost();
      return;
    }
    const next = !islandVisibleRef.current;
    setIslandVisible(next);
    if (isTauriRuntime()) {
      void toggleIslandOnHost(next);
    }
  }, [islandHostConnected]);

  // Notify local launcher once player has a track ready so queued closed-app Island actions execute immediately
  const appReadyNotifiedRef = useRef(false);
  useEffect(() => {
    if (appReadyNotifiedRef.current || !isLocalLauncherRuntime()) return;
    if (!currentTrack && feedLoading) return;
    if (currentTrack || featuredTracks.length > 0 || serverHealthy !== null) {
      appReadyNotifiedRef.current = true;
      void fetch('/local-proxy/app-ready', { method: 'POST' }).catch(() => {});
    }
  }, [currentTrack?.uid, featuredTracks.length, feedLoading, serverHealthy]);

  // Keep latest handlers in a ref so the SSE EventSource NEVER disconnects when switching tracks!
  const hostActionsRef = useRef({ toggleIsland, togglePlay, nextTrack, prevTrack, seek, setVolume });
  hostActionsRef.current = { toggleIsland, togglePlay, nextTrack, prevTrack, seek, setVolume };

  useEffect(() => {
    let disposed = false;
    let unsub: (() => void) | undefined;
    void subscribeHostActions(({ action, value }) => {
      const h = hostActionsRef.current;
      if (action === 'visibility' && typeof value === 'boolean') {
        setIslandVisible(value);
        if (value) setSyncNonce((n) => n + 1);
      } else if (action === 'toggleIsland') {
        h.toggleIsland();
      } else if (action === 'playPause') {
        h.togglePlay();
      } else if (action === 'next') {
        h.nextTrack();
      } else if (action === 'prev') {
        h.prevTrack();
      } else if (action === 'seek' && typeof value === 'number') {
        h.seek(value);
      } else if (action === 'volumeDelta' && typeof value === 'number') {
        h.setVolume(volumeRef.current + value);
      } else if (action === 'setVolume' && typeof value === 'number') {
        h.setVolume(value);
      } else if (action === 'pauseOther') {
        audioEngine.pause();
      } else if (action === 'hide') {
        setIslandVisible(false);
        if (isTauriRuntime()) void toggleIslandOnHost(false);
      } else if (action === 'island-ready') {
        setSyncNonce((n) => n + 1);
      } else if (action === 'host-status') {
        const connected = value === true;
        setIslandHostConnected(connected);
        if (connected) setSyncNonce((n) => n + 1);
      } else if (action === 'host-meta' && value && typeof value === 'object') {
        const meta = value as { hotkeyRegistered?: boolean };
        setHotkeyRegistered(meta.hotkeyRegistered === true);
      }
    }).then((fn) => {
      if (disposed) fn();
      else unsub = fn;
    });

    return () => {
      disposed = true;
      unsub?.();
    };
  }, []);

  // MediaSession integration for Windows 11 media overlay & hardware media keys
  useEffect(() => {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    const ms = navigator.mediaSession;
    if (currentTrack) {
      ms.metadata = new MediaMetadata({
        title: currentTrack.title,
        artist: currentTrack.artist,
        artwork: currentTrack.artworkUrl
          ? [{ src: currentTrack.artworkUrl, sizes: '512x512' }]
          : [],
      });
    } else {
      ms.metadata = null;
    }
    ms.playbackState = isPlaying ? 'playing' : 'paused';
  }, [currentTrack, isPlaying]);

  useEffect(() => {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    const ms = navigator.mediaSession;
    if (duration > 0 && currentTrack?.source !== 'radio' && 'setPositionState' in ms) {
      try {
        ms.setPositionState({
          duration,
          playbackRate: 1,
          position: Math.max(0, Math.min(duration, currentTime)),
        });
      } catch {
        // ignore invalid state
      }
    }
  }, [Math.floor(currentTime), Math.floor(duration), currentTrack?.source]);

  useEffect(() => {
    if (typeof navigator === 'undefined' || !('mediaSession' in navigator)) return;
    const ms = navigator.mediaSession;
    const safeSet = (action: MediaSessionAction, handler: MediaSessionActionHandler | null) => {
      try {
        ms.setActionHandler(action, handler);
      } catch {
        // unsupported action
      }
    };
    safeSet('play', () => togglePlay());
    safeSet('pause', () => audioEngine.pause());
    safeSet('previoustrack', () => prevTrack());
    safeSet('nexttrack', () => nextTrack());
    safeSet('seekto', (details) => {
      if (typeof details.seekTime === 'number') seek(details.seekTime);
    });
    return () => {
      safeSet('play', null);
      safeSet('pause', null);
      safeSet('previoustrack', null);
      safeSet('nexttrack', null);
      safeSet('seekto', null);
    };
  }, [togglePlay, prevTrack, nextTrack, seek]);

  // Browser keyboard shortcuts
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (recordingBind) return;
      const el = e.target as HTMLElement | null;
      const tag = el?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || el?.isContentEditable) return;

      if (e.code === 'Space' && !e.ctrlKey && !e.altKey && !e.shiftKey) {
        if (!el?.closest('.actions-popover') && !el?.closest('.search-popover')) {
          e.preventDefault();
          togglePlay();
          return;
        }
      }

      if (e.code === 'KeyM' && !e.ctrlKey && !e.altKey && !e.metaKey) {
        e.preventDefault();
        toggleMute();
        return;
      }

      if (e.ctrlKey && e.code === 'ArrowUp') {
        e.preventDefault();
        setVolume(volumeRef.current + 5);
        return;
      }

      if (e.ctrlKey && e.code === 'ArrowDown') {
        e.preventDefault();
        setVolume(volumeRef.current - 5);
        return;
      }

      if (e.altKey && e.code === 'ArrowRight') {
        e.preventDefault();
        nextTrack();
        return;
      }

      if (e.altKey && e.code === 'ArrowLeft') {
        e.preventDefault();
        prevTrack();
        return;
      }

      if (!islandHostConnected && !isTauriRuntime() && matchesBind(e, toggleIslandBind)) {
        e.preventDefault();
        toggleIsland();
        return;
      }

      if (e.code === 'KeyF' && !e.ctrlKey && !e.altKey) {
        navigate(route === 'stage' ? 'home' : 'stage');
      } else if (route === 'stage' && e.code === 'ArrowRight' && !e.ctrlKey && !e.altKey) {
        nextTrack();
      } else if (route === 'stage' && e.code === 'ArrowLeft' && !e.ctrlKey && !e.altKey) {
        prevTrack();
      } else if (route !== 'stage' && !e.ctrlKey && !e.altKey && currentTrack?.source !== 'radio' && duration > 0) {
        if (e.code === 'ArrowRight') {
          e.preventDefault();
          seek(Math.min(duration, currentTimeRef.current + 5));
        } else if (e.code === 'ArrowLeft') {
          e.preventDefault();
          seek(Math.max(0, currentTimeRef.current - 5));
        }
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [
    recordingBind,
    islandHostConnected,
    toggleIslandBind,
    toggleIsland,
    togglePlay,
    toggleMute,
    setVolume,
    nextTrack,
    prevTrack,
    seek,
    duration,
    currentTrack?.source,
    navigate,
    route,
  ]);

  // Sleep timer countdown with 5s smooth fade-out
  useEffect(() => {
    if (sleepSecondsLeft <= 0) {
      fadeStartedRef.current = false;
      return;
    }
    const timer = window.setInterval(() => {
      setSleepSecondsLeft((prev) => {
        if (prev <= 5 && !fadeStartedRef.current && isPlaying) {
          fadeStartedRef.current = true;
          void audioEngine.fadeOutAndPause(prev * 1000);
        }
        if (prev <= 1) {
          audioEngine.pause();
          setSleepMinutes(0);
          fadeStartedRef.current = false;
          showToast('Таймер сну: відтворення зупинено');
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => window.clearInterval(timer);
  }, [sleepSecondsLeft > 0, isPlaying, showToast]);

  const setSleepTimer = useCallback(
    (minutes: number) => {
      fadeStartedRef.current = false;
      audioEngine.cancelFade();
      setSleepMinutes(minutes);
      setSleepSecondsLeft(minutes * 60);
      showToast(minutes > 0 ? `Таймер сну: ${minutes} хв` : 'Таймер сну вимкнено');
    },
    [showToast],
  );

  const isLiked = useCallback((uid: string) => likedTracks.some((t) => t.uid === uid), [likedTracks]);

  const toggleLike = useCallback(
    async (track: UnifiedTrack) => {
      if (inFlightLikesRef.current.has(track.uid)) return;
      inFlightLikesRef.current.add(track.uid);
      try {
        const existing = likedTracksRef.current.find((t) => t.uid === track.uid);
        if (existing) {
          setLikedTracks((prev) => prev.filter((t) => t.uid !== track.uid));
          showToast('Прибрано з улюблених');
          if (session && existing.favoriteDbId) {
            try {
              await removeFavoriteTrack(existing.favoriteDbId);
            } catch {
              // ignore network error
            }
          }
        } else {
          setLikedTracks((prev) => (prev.some((t) => t.uid === track.uid) ? prev : [track, ...prev]));
          showToast('Додано в улюблені');
          if (session && track.source !== 'local' && track.source !== 'radio') {
            try {
              const dbId = await addFavoriteTrack(track);
              if (dbId) {
                setLikedTracks((prev) => prev.map((t) => (t.uid === track.uid ? { ...t, favoriteDbId: dbId } : t)));
              }
            } catch {
              // keep local favorite
            }
          }
        }
      } finally {
        inFlightLikesRef.current.delete(track.uid);
      }
    },
    [session, showToast],
  );

  const favRadioIdsRef = useRef(favRadioIds);
  favRadioIdsRef.current = favRadioIds;
  const favoriteRadiosRef = useRef(favoriteRadios);
  favoriteRadiosRef.current = favoriteRadios;

  const isFavRadio = useCallback(
    (stationId: string) => favRadioIds.includes(stationId),
    [favRadioIds],
  );

  const toggleFavRadio = useCallback(
    async (station: RadioStation) => {
      if (inFlightRadiosRef.current.has(station.stationId)) return;
      inFlightRadiosRef.current.add(station.stationId);
      try {
        const exists = favRadioIdsRef.current.includes(station.stationId);
        if (exists) {
          const existing = favoriteRadiosRef.current.find((r) => r.stationId === station.stationId);
          setFavRadioIds((prev) => prev.filter((id) => id !== station.stationId));
          setFavoriteRadios((prev) => prev.filter((r) => r.stationId !== station.stationId));
          showToast('Станцію прибрано з обраних');
          if (session && existing?.favoriteDbId) {
            try {
              await removeFavoriteRadio(existing.favoriteDbId);
            } catch {
              // ignore
            }
          }
        } else {
          setFavRadioIds((prev) => [station.stationId, ...prev.filter((id) => id !== station.stationId)]);
          setFavoriteRadios((prev) => [station, ...prev.filter((r) => r.stationId !== station.stationId)]);
          showToast('Станцію додано в обрані');
          if (session) {
            try {
              const dbId = await addFavoriteRadio(station.stationId);
              if (dbId) {
                setFavoriteRadios((prev) =>
                  prev.map((r) => (r.stationId === station.stationId ? { ...r, favoriteDbId: dbId } : r)),
                );
              }
            } catch {
              // keep local favorite
            }
          }
        }
      } finally {
        inFlightRadiosRef.current.delete(station.stationId);
      }
    },
    [session, showToast],
  );

  const addLocalFiles = useCallback(
    (files: FileList | File[]) => {
      const added: UnifiedTrack[] = [];
      for (const file of Array.from(files)) {
        const isAudioMime = Boolean(file.type && file.type.startsWith('audio/'));
        const isAudioExt = LOCAL_AUDIO_EXT_RE.test(file.name);
        if (!isAudioMime && !isAudioExt) continue;
        const blobUrl = URL.createObjectURL(file);
        const { title, artist } = parseLocalFilename(file.name);
        added.push({
          uid: `local:${file.name}:${file.size}`,
          source: 'local',
          externalId: `${file.name}:${file.size}`,
          title,
          artist,
          artworkUrl: null,
          durationMs: 0,
          streamUrl: blobUrl,
        });
      }
      if (!added.length) {
        showToast('Не знайдено аудіофайлів');
        return;
      }
      setLocalTracks((prev) => {
        const map = new Map(prev.map((t) => [t.uid, t]));
        for (const t of added) {
          const old = map.get(t.uid);
          if (old?.streamUrl && old.streamUrl.startsWith('blob:') && old.streamUrl !== t.streamUrl) {
            URL.revokeObjectURL(old.streamUrl);
          }
          map.set(t.uid, t);
        }
        return Array.from(map.values());
      });
      showToast(`Додано локальних файлів: ${added.length}`);

      for (const t of added) {
        if (!t.streamUrl) continue;
        void readAudioDurationMs(t.streamUrl).then((durMs) => {
          if (durMs > 0) {
            setLocalTracks((prev) => prev.map((x) => (x.uid === t.uid ? { ...x, durationMs: durMs } : x)));
          }
        });
      }
    },
    [showToast],
  );

  const removeLocalTrack = useCallback(
    (uid: string) => {
      const victim = localTracksRef.current.find((t) => t.uid === uid);
      if (victim?.streamUrl?.startsWith('blob:')) {
        if (currentTrackRef.current?.uid === uid) {
          audioEngine.pause();
          setCurrentTrack(null);
          setCurrentTime(0);
          setDuration(0);
        }
        URL.revokeObjectURL(victim.streamUrl);
      }
      setLocalTracks((prev) => prev.filter((t) => t.uid !== uid));
      setQueue((prev) => prev.filter((t) => t.uid !== uid));
      setLikedTracks((prev) => prev.filter((t) => t.uid !== uid));
      setRecentTracks((prev) => prev.filter((t) => t.uid !== uid));
      setPlaylists((prev) => prev.map((p) => ({ ...p, tracks: p.tracks.filter((t) => t.uid !== uid) })));
      showToast('Файл прибрано зі списку');
    },
    [showToast],
  );

  const clearLocalTracks = useCallback(() => {
    const victims = localTracksRef.current;
    if (currentTrackRef.current?.source === 'local') {
      audioEngine.pause();
      setCurrentTrack(null);
      setCurrentTime(0);
      setDuration(0);
    }
    for (const t of victims) {
      if (t.streamUrl?.startsWith('blob:')) URL.revokeObjectURL(t.streamUrl);
    }
    setLocalTracks([]);
    setQueue((prev) => prev.filter((t) => t.source !== 'local'));
    setLikedTracks((prev) => prev.filter((t) => t.source !== 'local'));
    setRecentTracks((prev) => prev.filter((t) => t.source !== 'local'));
    setPlaylists((prev) => prev.map((p) => ({ ...p, tracks: p.tracks.filter((t) => t.source !== 'local') })));
    showToast('Список локальних файлів очищено');
  }, [showToast]);

  const createPlaylist = useCallback(
    async (name: string): Promise<string | null> => {
      const trimmed = name.trim();
      if (!trimmed) return null;
      if (session) {
        try {
          const created = await createServerPlaylist(trimmed);
          setPlaylists((prev) => [created, ...prev]);
          showToast(`Плейліст «${trimmed}» створено на сервері`);
          return created.id;
        } catch {
          // fallback to local playlist
        }
      }
      const localId = `loc_${Date.now()}`;
      setPlaylists((prev) => [{ id: localId, name: trimmed, tracks: [] }, ...prev]);
      showToast(`Створено плейліст «${trimmed}»`);
      return localId;
    },
    [session, showToast],
  );

  const renamePlaylist = useCallback(
    (id: string, name: string) => {
      const trimmed = name.trim();
      if (!trimmed) return;
      setPlaylists((prev) => prev.map((p) => (p.id === id ? { ...p, name: trimmed } : p)));
      showToast(`Перейменовано на «${trimmed}»`);
    },
    [showToast],
  );

  const deletePlaylist = useCallback(
    async (id: string) => {
      const target = playlistsRef.current.find((p) => p.id === id);
      if (!target) return;
      setPlaylists((prev) => prev.filter((p) => p.id !== id));
      showToast('Плейліст видалено');
      if (session && target.serverId) {
        try {
          await deleteServerPlaylist(target.serverId);
        } catch {
          // ignore
        }
      }
    },
    [session, showToast],
  );

  const addTrackToPlaylist = useCallback(
    async (playlistId: string, track: UnifiedTrack) => {
      const opKey = `add:${playlistId}:${track.uid}`;
      if (inFlightPlaylistOpsRef.current.has(opKey)) return;
      const pl = playlistsRef.current.find((p) => p.id === playlistId);
      if (!pl) return;
      if (pl.tracks.some((t) => t.uid === track.uid)) {
        showToast('Трек уже є в плейлісті');
        return;
      }
      inFlightPlaylistOpsRef.current.add(opKey);
      try {
        setPlaylists((prev) =>
          prev.map((p) =>
            p.id === playlistId && !p.tracks.some((t) => t.uid === track.uid)
              ? { ...p, tracks: [...p.tracks, track] }
              : p,
          ),
        );
        showToast(`Додано у «${pl.name}»`);
        if (session && pl.serverId && track.source !== 'local' && track.source !== 'radio') {
          try {
            const trackDbId = await addTrackToServerPlaylist(pl.serverId, track);
            if (trackDbId) {
              setPlaylists((prev) =>
                prev.map((p) =>
                  p.id === playlistId
                    ? {
                        ...p,
                        tracks: p.tracks.map((t) => (t.uid === track.uid ? { ...t, playlistTrackDbId: trackDbId } : t)),
                      }
                    : p,
                ),
              );
            }
          } catch {
            // ignore
          }
        }
      } finally {
        inFlightPlaylistOpsRef.current.delete(opKey);
      }
    },
    [session, showToast],
  );

  const removeTrackFromPlaylist = useCallback(
    async (playlistId: string, uid: string) => {
      const pl = playlistsRef.current.find((p) => p.id === playlistId);
      const track = pl?.tracks.find((t) => t.uid === uid);
      setPlaylists((prev) =>
        prev.map((p) => (p.id === playlistId ? { ...p, tracks: p.tracks.filter((t) => t.uid !== uid) } : p)),
      );
      showToast('Трек прибрано з плейліста');
      if (session && pl?.serverId && track?.playlistTrackDbId) {
        try {
          await removeTrackFromServerPlaylist(pl.serverId, track.playlistTrackDbId);
        } catch {
          // ignore
        }
      }
    },
    [session, showToast],
  );

  const playNext = useCallback(
    (track: UnifiedTrack) => {
      const tagged: UnifiedTrack = { ...track, isUserQueued: true };
      setQueue((prev) => {
        const filtered = prev.filter((t) => t.uid !== track.uid);
        const curIdx = filtered.findIndex((t) => t.uid === currentTrack?.uid);
        if (curIdx === -1) return [tagged, ...filtered];
        return [...filtered.slice(0, curIdx + 1), tagged, ...filtered.slice(curIdx + 1)];
      });
      showToast(`Буде грати наступним: ${track.title}`);
    },
    [currentTrack?.uid, showToast],
  );

  const addToQueue = useCallback(
    (track: UnifiedTrack) => {
      setQueue((prev) => {
        if (prev.some((t) => t.uid === track.uid)) {
          showToast('Трек уже в черзі');
          return prev;
        }
        showToast(`Додано в чергу: ${track.title}`);
        return [...prev, { ...track, isUserQueued: true }];
      });
    },
    [showToast],
  );

  const removeFromQueue = useCallback((uid: string) => {
    setQueue((prev) => prev.filter((t) => t.uid !== uid));
  }, []);

  const moveQueueItem = useCallback((fromIndex: number, toIndex: number) => {
    if (fromIndex === toIndex || fromIndex < 0 || toIndex < 0) return;
    setQueue((prev) => {
      if (fromIndex >= prev.length || toIndex >= prev.length) return prev;
      const next = [...prev];
      const [moved] = next.splice(fromIndex, 1);
      next.splice(toIndex, 0, moved);
      return next;
    });
  }, []);

  const moveQueueItemUp = useCallback(
    (index: number) => {
      if (index > 0) moveQueueItem(index, index - 1);
    },
    [moveQueueItem],
  );

  const clearQueue = useCallback(() => {
    setQueue(currentTrack ? [currentTrack] : []);
    showToast('Чергу очищено');
  }, [currentTrack, showToast]);

  const signIn = useCallback(
    async (email: string, password: string) => {
      const s = await apiLogin(email, password);
      setSession(s);
      showToast(`Вітаємо, ${s.username}!`);
    },
    [showToast],
  );

  const signUp = useCallback(
    async (username: string, email: string, password: string) => {
      await apiRegister(username, email, password);
      const s = await apiLogin(email, password);
      setSession(s);
      showToast(`Акаунт ${s.username} створено!`);
    },
    [showToast],
  );

  const signOut = useCallback(() => {
    const rt = session?.refreshToken;
    if (rt) void revokeToken(rt);
    saveAuthSession(null);
    setSession(null);
    setPlaylists((prev) => prev.filter((p) => !p.serverId));
    setLikedTracks((prev) => prev.filter((t) => !t.favoriteDbId));
    const keptRadios = favoriteRadios.filter((r) => !r.favoriteDbId);
    setFavoriteRadios(keptRadios);
    setFavRadioIds(keptRadios.map((r) => r.stationId));
    showToast('Ви вийшли з акаунту');
  }, [session?.refreshToken, favoriteRadios, showToast]);

  const setEqBand = useCallback((index: number, db: number) => {
    const clamped = Math.max(-10, Math.min(10, Math.round(db)));
    setEqBands((prev) => {
      const next = [...prev];
      next[index] = clamped;
      setSavedCustomEqBands(next);
      return next;
    });
    setEqPreset('Custom');
  }, []);

  const applyEqPreset = useCallback((name: string) => {
    const vals = EQ_PRESETS[name];
    if (vals) {
      setEqBands([...vals]);
      setEqPreset(name);
    }
  }, []);

  const applyCustomEqPreset = useCallback(() => {
    setEqBands([...savedCustomEqBands]);
    setEqPreset('Custom');
  }, [savedCustomEqBands]);

  const setToggleIslandBind = useCallback(
    (combo: string) => {
      setToggleIslandBindState(combo);
      setRecordingBind(false);
      showToast(`Призначено: ${prettyBind(combo)}`);
    },
    [showToast],
  );

  const resetToggleIslandBind = useCallback(() => {
    setToggleIslandBindState(DEFAULT_TOGGLE_ISLAND_BIND);
    setRecordingBind(false);
    showToast(`Скинуто на ${DEFAULT_TOGGLE_ISLAND_BIND}`);
  }, [showToast]);

  const saveSearchQuery = useCallback((q: string) => {
    const trimmed = q.trim();
    if (!trimmed) return;
    setSearchHistory((prev) => [trimmed, ...prev.filter((x) => x !== trimmed)].slice(0, 8));
  }, []);

  const removeSearchQuery = useCallback((q: string) => {
    setSearchHistory((prev) => prev.filter((x) => x !== q));
  }, []);

  const toggleShuffle = useCallback(() => setShuffle((s) => !s), []);
  const clearRecent = useCallback(() => setRecentTracks([]), []);
  const clearSearchHistory = useCallback(() => setSearchHistory([]), []);
  const resetTheme = useCallback(() => {
    setBgHex(DEFAULT_BACKGROUND_HEX);
    setAccentHex(DEFAULT_ACCENT_HEX);
    setAmbientLevel('soft');
    showToast('Тему скинуто на Графіт');
  }, [showToast]);
  const resetAllData = useCallback(() => {
    localStorage.removeItem(STORAGE_KEY);
    localStorage.removeItem(POS_STORAGE_KEY);
    window.location.reload();
  }, []);

  const value = useMemo<PlayerContextValue>(
    () => ({
      route,
      canGoBack: historyIdx > 0,
      canGoForward: historyIdx < history.length - 1,
      navigate,
      goBack,
      goForward,
      serverHealthy,
      session,
      signIn,
      signUp,
      signOut,
      featuredTracks,
      similarTracks,
      radioStations,
      favoriteRadios,
      localTracks,
      addLocalFiles,
      removeLocalTrack,
      clearLocalTracks,
      refreshHomeFeed,
      feedLoading,
      currentTrack,
      queue,
      queueOpen,
      setQueueOpen,
      isPlaying,
      isBuffering,
      duration,
      shuffle,
      toggleShuffle,
      repeatMode,
      cycleRepeatMode,
      autoplayEnabled,
      toggleAutoplay,
      autoplayLoading,
      playTrack,
      playQueueList,
      togglePlay,
      nextTrack,
      prevTrack,
      seek,
      playNext,
      addToQueue,
      removeFromQueue,
      moveQueueItem,
      moveQueueItemUp,
      clearQueue,
      volume,
      muted,
      setVolume,
      toggleMute,
      likedTracks,
      isLiked,
      toggleLike,
      favRadioIds,
      isFavRadio,
      toggleFavRadio,
      recentTracks,
      clearRecent,
      playlists,
      createPlaylist,
      renamePlaylist,
      deletePlaylist,
      addTrackToPlaylist,
      removeTrackFromPlaylist,
      searchHistory,
      saveSearchQuery,
      removeSearchQuery,
      clearSearchHistory,
      lyrics,
      lyricsSynced,
      lyricsLoading,
      stageLyrics,
      setStageLyrics,
      mediaTab,
      setMediaTab,
      eqEnabled,
      setEqEnabled,
      eqBands,
      savedCustomEqBands,
      eqPreset,
      setEqBand,
      applyEqPreset,
      applyCustomEqPreset,
      autoPreamp,
      setAutoPreamp,
      bassBoost,
      setBassBoost,
      loudness,
      setLoudness,
      sleepMinutes,
      sleepSecondsLeft,
      setSleepTimer,
      bgHex,
      accentHex,
      ambientLevel,
      setBgHex,
      setAccentHex,
      setAmbientLevel,
      resetTheme,
      toggleIslandBind,
      setToggleIslandBind,
      resetToggleIslandBind,
      recordingBind,
      setRecordingBind,
      islandHostConnected,
      hotkeyRegistered,
      islandVisible,
      toggleIsland,
      toastMessage,
      showToast,
      resetAllData,
    }),
    [
      route,
      historyIdx,
      history.length,
      navigate,
      goBack,
      goForward,
      serverHealthy,
      session,
      signIn,
      signUp,
      signOut,
      featuredTracks,
      similarTracks,
      radioStations,
      favoriteRadios,
      localTracks,
      addLocalFiles,
      removeLocalTrack,
      clearLocalTracks,
      refreshHomeFeed,
      feedLoading,
      currentTrack,
      queue,
      queueOpen,
      isPlaying,
      isBuffering,
      duration,
      shuffle,
      toggleShuffle,
      repeatMode,
      cycleRepeatMode,
      autoplayEnabled,
      toggleAutoplay,
      autoplayLoading,
      playTrack,
      playQueueList,
      togglePlay,
      nextTrack,
      prevTrack,
      seek,
      playNext,
      addToQueue,
      removeFromQueue,
      moveQueueItem,
      moveQueueItemUp,
      clearQueue,
      volume,
      muted,
      setVolume,
      toggleMute,
      likedTracks,
      isLiked,
      toggleLike,
      favRadioIds,
      isFavRadio,
      toggleFavRadio,
      recentTracks,
      clearRecent,
      playlists,
      createPlaylist,
      renamePlaylist,
      deletePlaylist,
      addTrackToPlaylist,
      removeTrackFromPlaylist,
      searchHistory,
      saveSearchQuery,
      removeSearchQuery,
      clearSearchHistory,
      lyrics,
      lyricsSynced,
      lyricsLoading,
      stageLyrics,
      mediaTab,
      eqEnabled,
      eqBands,
      savedCustomEqBands,
      eqPreset,
      setEqBand,
      applyEqPreset,
      applyCustomEqPreset,
      autoPreamp,
      bassBoost,
      loudness,
      sleepMinutes,
      sleepSecondsLeft,
      setSleepTimer,
      bgHex,
      accentHex,
      ambientLevel,
      resetTheme,
      toggleIslandBind,
      setToggleIslandBind,
      resetToggleIslandBind,
      recordingBind,
      islandHostConnected,
      hotkeyRegistered,
      islandVisible,
      toggleIsland,
      toastMessage,
      showToast,
      resetAllData,
    ],
  );

  const timeValue = useMemo<PlaybackTimeValue>(
    () => ({ currentTime, duration, seek }),
    [currentTime, duration, seek],
  );

  return (
    <PlayerContext.Provider value={value}>
      <PlaybackTimeContext.Provider value={timeValue}>{children}</PlaybackTimeContext.Provider>
    </PlayerContext.Provider>
  );
};

export function usePlayer(): PlayerContextValue {
  const ctx = useContext(PlayerContext);
  if (!ctx) throw new Error('usePlayer must be used inside PlayerProvider');
  return ctx;
}

export function usePlaybackTime(): PlaybackTimeValue {
  const ctx = useContext(PlaybackTimeContext);
  if (!ctx) throw new Error('usePlaybackTime must be used inside PlayerProvider');
  return ctx;
}
