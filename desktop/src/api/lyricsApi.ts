import type { LrcLine, LyricsResult } from '../types/music';

const LRC_TIME_RE = /\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?\]/g;

export function parseLrc(raw: string): LrcLine[] {
  const lines: LrcLine[] = [];
  for (const line of raw.split(/\r?\n/)) {
    const matches = [...line.matchAll(LRC_TIME_RE)];
    if (!matches.length) continue;
    const text = line.replace(LRC_TIME_RE, '').trim();
    if (!text) continue;
    for (const m of matches) {
      const min = Number(m[1]);
      const sec = Number(m[2]);
      const fracRaw = m[3] || '0';
      const frac = Number(fracRaw) / Math.pow(10, fracRaw.length);
      lines.push({ timeSec: min * 60 + sec + frac, text });
    }
  }
  return lines.sort((a, b) => a.timeSec - b.timeSec);
}

function cleanTrackTitle(title: string): string {
  return title
    .replace(/\([^)]*(official|video|audio|lyrics|live|mv|hd|4k|clip)[^)]*\)/gi, '')
    .replace(/\[[^\]]*(official|video|audio|lyrics|live|mv|hd|4k|clip)[^\]]*\]/gi, '')
    .replace(/\|.*$/, '')
    .trim();
}

const MAX_LYRICS_CACHE = 120;
const cache = new Map<string, LyricsResult>();

function setCachedLyrics(key: string, val: LyricsResult) {
  if (cache.size >= MAX_LYRICS_CACHE) {
    const oldest = cache.keys().next().value;
    if (oldest !== undefined) cache.delete(oldest);
  }
  cache.set(key, val);
}

export async function fetchLyrics(title: string, artist: string): Promise<LyricsResult> {
  const cleanTitle = cleanTrackTitle(title);
  const cleanArtist = artist.replace(/\s*-\s*Topic$/i, '').trim();
  const key = `${cleanArtist.toLowerCase()}::${cleanTitle.toLowerCase()}`;
  const cached = cache.get(key);
  if (cached) return cached;

  try {
    const q = encodeURIComponent(`${cleanArtist} ${cleanTitle}`.trim());
    const res = await fetch(`https://lrclib.net/api/search?q=${q}`);
    if (!res.ok) return { lines: [], synced: false };
    const results = (await res.json()) as Array<{ syncedLyrics?: string | null; plainLyrics?: string | null }>;
    const withSynced = results.find((r) => r.syncedLyrics && r.syncedLyrics.trim().length > 0);
    if (withSynced?.syncedLyrics) {
      const parsed: LyricsResult = { lines: parseLrc(withSynced.syncedLyrics), synced: true };
      setCachedLyrics(key, parsed);
      return parsed;
    }
    const withPlain = results.find((r) => r.plainLyrics && r.plainLyrics.trim().length > 0);
    if (withPlain?.plainLyrics) {
      const lines = withPlain.plainLyrics
        .split(/\r?\n/)
        .map((t) => t.trim())
        .filter(Boolean)
        .map((text) => ({ timeSec: -1, text }));
      const plain: LyricsResult = { lines, synced: false };
      setCachedLyrics(key, plain);
      return plain;
    }
    const empty: LyricsResult = { lines: [], synced: false };
    setCachedLyrics(key, empty);
    return empty;
  } catch {
    return { lines: [], synced: false };
  }
}
