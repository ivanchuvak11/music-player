import type {
  AuthSession,
  RadioStation,
  TrackSource,
  UnifiedTrack,
  UserPlaylist,
  UserStatsSummary,
} from '../types/music';
import { apiFetch, saveAuthSession } from './client';

import { buildSearchIntent, type SearchIntent } from '../utils/smartSearch';

interface RawYouTubeTrack {
  source?: string;
  externalId: string;
  title: string;
  artist?: string;
  artworkUrl?: string | null;
  durationMs?: number;
  streamUrl?: string | null;
}

interface RawSoundCloudTrack {
  source?: string;
  externalId: string;
  title: string;
  artist?: string;
  artworkUrl?: string | null;
  durationMs?: number;
  genre?: string | null;
  streamUrl?: string | null;
}

interface RawFavoriteTrack {
  id: number;
  source: string;
  externalId: string;
  title: string;
  artist?: string;
  artworkUrl?: string | null;
  durationMs?: number;
}

interface RawFavoriteRadio {
  id: number;
  stationId: string;
  name: string;
  streamUrl: string;
  logoUrl?: string | null;
  country?: string;
  genre?: string;
}

interface RawPlaylistSummary {
  id: number;
  name: string;
  createdAt?: string;
  trackCount?: number;
}

interface RawPlaylistDetail {
  id: number;
  name: string;
  createdAt?: string;
  tracks?: Array<{
    id: number;
    source: string;
    externalId: string;
    title: string;
    artist?: string;
    artworkUrl?: string | null;
    durationMs?: number;
  }>;
}

function normalizeTrackSource(raw: string | undefined): TrackSource {
  const s = (raw || '').trim().toLowerCase();
  if (s === 'youtube') return 'youtube';
  if (s === 'audius') return 'audius';
  if (s === 'jamendo') return 'jamendo';
  if (s === 'soundcloud') return 'soundcloud';
  if (s === 'radio') return 'radio';
  return 'soundcloud';
}

function streamPathForSource(source: TrackSource, externalId: string): string {
  return `/api/${source}/tracks/${encodeURIComponent(externalId)}/stream`;
}

function isSyncableSource(source: TrackSource): boolean {
  return source === 'youtube' || source === 'soundcloud' || source === 'audius' || source === 'jamendo';
}

export function mapYouTubeTrack(raw: RawYouTubeTrack): UnifiedTrack {
  return {
    uid: `youtube:${raw.externalId}`,
    source: 'youtube',
    externalId: raw.externalId,
    title: raw.title || 'Без назви',
    artist: raw.artist || 'YouTube',
    artworkUrl: raw.artworkUrl || null,
    durationMs: raw.durationMs || 0,
    streamUrl: raw.streamUrl || streamPathForSource('youtube', raw.externalId),
  };
}

export function mapSoundCloudTrack(raw: RawSoundCloudTrack): UnifiedTrack {
  return {
    uid: `soundcloud:${raw.externalId}`,
    source: 'soundcloud',
    externalId: raw.externalId,
    title: raw.title || 'Без назви',
    artist: raw.artist || 'SoundCloud',
    artworkUrl: raw.artworkUrl || null,
    durationMs: raw.durationMs || 0,
    genre: raw.genre || null,
    streamUrl: raw.streamUrl || streamPathForSource('soundcloud', raw.externalId),
  };
}

export function mapRadioStationToTrack(st: RadioStation): UnifiedTrack {
  return {
    uid: `radio:${st.stationId}`,
    source: 'radio',
    externalId: st.stationId,
    title: st.name || 'Радіостанція',
    artist: [st.country || 'Онлайн', st.bitrate ? `${st.bitrate} kbps` : ''].filter(Boolean).join(' • '),
    artworkUrl: st.logoUrl || null,
    durationMs: 0,
    streamUrl: st.streamUrl,
    genre: st.genre || null,
    bitrate: st.bitrate,
    country: st.country,
  };
}

export async function checkHealth(): Promise<boolean> {
  try {
    const res = await apiFetch<{ status?: string }>('/api/health');
    return res?.status === 'healthy';
  } catch {
    return false;
  }
}

export async function searchYouTube(q: string, limit = 16): Promise<UnifiedTrack[]> {
  const rows = await apiFetch<RawYouTubeTrack[]>(`/api/youtube/search?q=${encodeURIComponent(q)}&limit=${limit}`);
  return (rows || []).map(mapYouTubeTrack);
}

interface RawAudiusTrack {
  source?: string;
  externalId: string;
  title: string;
  artist?: string;
  artworkUrl?: string | null;
  durationMs?: number;
  streamUrl?: string | null;
}

export function mapAudiusTrack(raw: RawAudiusTrack): UnifiedTrack {
  return {
    uid: `audius:${raw.externalId}`,
    source: 'audius',
    externalId: raw.externalId,
    title: raw.title || 'Без назви',
    artist: raw.artist || 'Audius',
    artworkUrl: raw.artworkUrl || null,
    durationMs: raw.durationMs || 0,
    streamUrl: raw.streamUrl || streamPathForSource('audius', raw.externalId),
  };
}

export async function searchSoundCloud(q: string, limit = 16): Promise<UnifiedTrack[]> {
  const rows = await apiFetch<RawSoundCloudTrack[]>(`/api/soundcloud/search?q=${encodeURIComponent(q)}&limit=${limit}`);
  return (rows || []).map(mapSoundCloudTrack);
}

export async function searchAudius(q: string, limit = 12): Promise<UnifiedTrack[]> {
  const rows = await apiFetch<RawAudiusTrack[]>(`/api/audius/search?q=${encodeURIComponent(q)}&limit=${limit}`);
  return (rows || []).map(mapAudiusTrack);
}

export async function getPopularRadio(limit = 20): Promise<RadioStation[]> {
  return (await apiFetch<RadioStation[]>(`/api/radio/popular?limit=${limit}`)) || [];
}

export async function searchRadio(q: string, limit = 20): Promise<RadioStation[]> {
  return (await apiFetch<RadioStation[]>(`/api/radio/search?q=${encodeURIComponent(q)}&limit=${limit}`)) || [];
}

export async function getRadioByGenre(genre: string, limit = 20): Promise<RadioStation[]> {
  return (await apiFetch<RadioStation[]>(`/api/radio/by-genre/${encodeURIComponent(genre)}?limit=${limit}`)) || [];
}

export async function getRadioByCountry(countryCode: string, limit = 24): Promise<RadioStation[]> {
  return (await apiFetch<RadioStation[]>(`/api/radio/by-country/${encodeURIComponent(countryCode)}?limit=${limit}`)) || [];
}

export async function getFavoriteRadios(): Promise<RadioStation[]> {
  const rows = await apiFetch<RawFavoriteRadio[]>('/api/radio/favorites', { auth: true });
  return (rows || []).map((r) => ({
    stationId: r.stationId,
    name: r.name,
    streamUrl: r.streamUrl,
    logoUrl: r.logoUrl || null,
    country: r.country || 'Онлайн',
    countryCode: '',
    genre: r.genre || '',
    codec: 'MP3',
    bitrate: 128,
    favoriteDbId: r.id,
  }));
}

export async function addFavoriteRadio(stationId: string): Promise<number | undefined> {
  const created = await apiFetch<RawFavoriteRadio>('/api/radio/favorites', {
    method: 'POST',
    auth: true,
    body: JSON.stringify({ stationId }),
  });
  return created?.id;
}

export async function removeFavoriteRadio(id: number): Promise<void> {
  await apiFetch(`/api/radio/favorites/${id}`, { method: 'DELETE', auth: true });
}

export interface SmartSearchResponse {
  intent: SearchIntent;
  youtube: UnifiedTrack[];
  soundcloud: UnifiedTrack[];
  audius: UnifiedTrack[];
  radio: UnifiedTrack[];
}

export async function searchAllSources(q: string): Promise<SmartSearchResponse> {
  const intent = buildSearchIntent(q);
  const ytLimit = intent.label ? 16 : 12;
  const scLimit = intent.label ? 14 : 10;

  const radioPromise = intent.radioCountry
    ? Promise.allSettled([
        getRadioByCountry(intent.radioCountry, 8),
        searchRadio(intent.radioQuery, 6),
      ]).then(([byCountry, byQuery]) => {
        const map = new Map<string, RadioStation>();
        if (byCountry.status === 'fulfilled') byCountry.value.forEach((r) => map.set(r.stationId, r));
        if (byQuery.status === 'fulfilled') byQuery.value.forEach((r) => map.set(r.stationId, r));
        return Array.from(map.values()).slice(0, 10);
      })
    : searchRadio(intent.radioQuery, 8);

  const [yt, sc, au, rd] = await Promise.allSettled([
    searchYouTube(intent.ytQuery, ytLimit),
    searchSoundCloud(intent.scQuery, scLimit),
    searchAudius(intent.audiusQuery, 10),
    radioPromise,
  ]);

  return {
    intent,
    youtube: yt.status === 'fulfilled' ? yt.value : [],
    soundcloud: sc.status === 'fulfilled' ? sc.value : [],
    audius: au.status === 'fulfilled' ? au.value : [],
    radio: rd.status === 'fulfilled' ? rd.value.map(mapRadioStationToTrack) : [],
  };
}

// Auth
export async function login(email: string, password: string): Promise<AuthSession> {
  const data = await apiFetch<{
    token?: string;
    accessToken?: string;
    refreshToken: string;
    expiresIn?: number;
    userId: number;
    username: string;
    email: string;
  }>('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email, password }),
  });
  const session: AuthSession = {
    accessToken: data.accessToken || data.token || '',
    refreshToken: data.refreshToken,
    userId: data.userId,
    username: data.username,
    email: data.email,
    expiresAt: Date.now() + (data.expiresIn || 7200) * 1000,
  };
  saveAuthSession(session);
  return session;
}

export async function register(username: string, email: string, password: string): Promise<void> {
  await apiFetch('/api/auth/register', {
    method: 'POST',
    body: JSON.stringify({ username, email, password }),
  });
}

export async function revokeToken(refreshToken: string): Promise<void> {
  if (!refreshToken) return;
  try {
    await apiFetch('/api/auth/revoke', {
      method: 'POST',
      body: JSON.stringify({ refreshToken }),
    });
  } catch {
    // non-fatal on sign out
  }
}

// Favorites
export async function getFavoriteTracks(): Promise<UnifiedTrack[]> {
  const rows = await apiFetch<RawFavoriteTrack[]>('/api/favorites/tracks', { auth: true });
  return (rows || []).map((f) => {
    const source = normalizeTrackSource(f.source);
    return {
      uid: `${source}:${f.externalId}`,
      source,
      externalId: f.externalId,
      title: f.title,
      artist: f.artist || source,
      artworkUrl: f.artworkUrl || null,
      durationMs: f.durationMs || 0,
      streamUrl: streamPathForSource(source, f.externalId),
      favoriteDbId: f.id,
    };
  });
}

export async function addFavoriteTrack(track: UnifiedTrack): Promise<number | undefined> {
  if (!isSyncableSource(track.source)) return undefined;
  const created = await apiFetch<RawFavoriteTrack>('/api/favorites/tracks', {
    method: 'POST',
    auth: true,
    body: JSON.stringify({
      source: track.source,
      externalId: track.externalId,
      title: track.title,
      artist: track.artist,
      artworkUrl: track.artworkUrl,
      durationMs: track.durationMs,
    }),
  });
  return created?.id;
}

export async function removeFavoriteTrack(id: number): Promise<void> {
  await apiFetch(`/api/favorites/tracks/${id}`, { method: 'DELETE', auth: true });
}

// Playlists (skip empty details & limit concurrency to avoid N+1 request bursts)
export async function getUserPlaylists(): Promise<UserPlaylist[]> {
  const summaries = (await apiFetch<RawPlaylistSummary[]>('/api/playlists', { auth: true })) || [];
  const results: UserPlaylist[] = new Array(summaries.length);
  let cursor = 0;

  const mapDetail = (d: RawPlaylistDetail): UserPlaylist => ({
    id: `srv_${d.id}`,
    serverId: d.id,
    name: d.name,
    createdAt: d.createdAt,
    tracks: (d.tracks || []).map((t) => {
      const source = normalizeTrackSource(t.source);
      return {
        uid: `${source}:${t.externalId}`,
        source,
        externalId: t.externalId,
        title: t.title,
        artist: t.artist || source,
        artworkUrl: t.artworkUrl || null,
        durationMs: t.durationMs || 0,
        streamUrl: streamPathForSource(source, t.externalId),
        playlistTrackDbId: t.id,
      };
    }),
  });

  const worker = async () => {
    while (cursor < summaries.length) {
      const idx = cursor++;
      const s = summaries[idx];
      if (s.trackCount === 0) {
        results[idx] = { id: `srv_${s.id}`, serverId: s.id, name: s.name, createdAt: s.createdAt, tracks: [] };
        continue;
      }
      try {
        const d = await apiFetch<RawPlaylistDetail>(`/api/playlists/${s.id}`, { auth: true });
        results[idx] = mapDetail(d);
      } catch {
        results[idx] = { id: `srv_${s.id}`, serverId: s.id, name: s.name, createdAt: s.createdAt, tracks: [] };
      }
    }
  };

  const concurrency = Math.min(3, summaries.length);
  await Promise.all(Array.from({ length: concurrency }, () => worker()));
  return results;
}

export async function createServerPlaylist(name: string): Promise<UserPlaylist> {
  const created = await apiFetch<{ id: number; name: string; createdAt?: string }>('/api/playlists', {
    method: 'POST',
    auth: true,
    body: JSON.stringify({ name }),
  });
  return { id: `srv_${created.id}`, serverId: created.id, name: created.name, createdAt: created.createdAt, tracks: [] };
}

export async function addTrackToServerPlaylist(playlistId: number, track: UnifiedTrack): Promise<number | undefined> {
  if (!isSyncableSource(track.source)) return undefined;
  const created = await apiFetch<{ id: number }>(`/api/playlists/${playlistId}/tracks`, {
    method: 'POST',
    auth: true,
    body: JSON.stringify({
      source: track.source,
      externalId: track.externalId,
      title: track.title,
      artist: track.artist,
      artworkUrl: track.artworkUrl,
      durationMs: track.durationMs,
    }),
  });
  return created?.id;
}

export async function removeTrackFromServerPlaylist(playlistId: number, trackDbId: number): Promise<void> {
  await apiFetch(`/api/playlists/${playlistId}/tracks/${trackDbId}`, {
    method: 'DELETE',
    auth: true,
  });
}

export async function deleteServerPlaylist(playlistId: number): Promise<void> {
  await apiFetch(`/api/playlists/${playlistId}`, { method: 'DELETE', auth: true });
}

// Stats
export async function getUserStatsSummary(period: 'day' | 'week' | 'month' | 'all' = 'week'): Promise<UserStatsSummary> {
  return await apiFetch<UserStatsSummary>(`/api/stats/user-summary?period=${encodeURIComponent(period)}`, {
    auth: true,
  });
}
