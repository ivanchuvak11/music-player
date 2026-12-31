export type TrackSource = 'youtube' | 'soundcloud' | 'radio' | 'local' | 'audius' | 'jamendo';

export type AppRoute = 'home' | 'radio' | 'media' | 'stage' | 'eq' | 'profile';

export type MediaTab = 'favorites' | 'playlists' | 'radio' | 'local';

export type AmbientLevel = 'off' | 'soft' | 'rich';

export type RepeatMode = 'off' | 'all' | 'one';

export interface UnifiedTrack {
  /** Unique client key, e.g. "youtube:Z8Z51no1TD0" */
  uid: string;
  path?: string;
  source: TrackSource;
  externalId: string;
  title: string;
  artist: string;
  artworkUrl: string | null;
  durationMs: number;
  streamUrl: string | null;
  /** Optional server-side favorite row ID when synced */
  favoriteDbId?: number;
  /** Optional server-side playlist track row ID */
  playlistTrackDbId?: number;
  /** Optional metadata */
  genre?: string | null;
  bitrate?: number;
  country?: string;
  /** Marks tracks explicitly added by the user so single-track clicks preserve them */
  isUserQueued?: boolean;
}

export interface RadioStation {
  stationId: string;
  name: string;
  streamUrl: string;
  logoUrl: string | null;
  country: string;
  countryCode: string;
  genre: string;
  codec: string;
  bitrate: number;
  favoriteDbId?: number;
}

export interface UserPlaylist {
  id: string;
  serverId?: number;
  name: string;
  tracks: UnifiedTrack[];
  createdAt?: string;
}

export interface AuthSession {
  accessToken: string;
  refreshToken: string;
  userId: number;
  username: string;
  email: string;
  expiresAt: number;
}

export interface LrcLine {
  endSec?: number;
  words?: { text:string; startMs:number; endMs:number }[];
  timeSec: number;
  text: string;
}

export interface LyricsResult {
  lines: LrcLine[];
  synced: boolean;
}

export interface SyncedIslandState {
  visible: boolean;
  volume: number;
  isPlaying: boolean;
  isBuffering?: boolean;
  currentTime: number;
  duration: number;
  track: UnifiedTrack | null;
  toggleIslandBind: string;
  accentHex?: string;
  recordingBind?: boolean;
}

export interface UserStatsSummary {
  period: string;
  playlistsCreatedCount: number;
  tracksAddedCount: number;
  favoritesAddedCount: number;
  radioFavoritesAddedCount: number;
  totalSavedItemsCount: number;
  totalDurationMs: number;
  totalDurationMinutes: number;
  topArtists: Array<{ artist: string; trackCount: number }>;
  sourceBreakdown: Array<{ source: string; count: number; percentage: number }>;
}
