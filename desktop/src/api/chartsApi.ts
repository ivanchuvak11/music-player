import { getServerUrl } from './client.ts';

export type ChartKind = 'popular' | 'viral';
export type ChartStatus = 'ready' | 'stale' | 'unavailable';
export interface ChartRow {
  rank: number;
  title: string;
  artist: string;
  url: string;
  source: string;
}
export interface ChartSnapshot {
  region: string;
  kind: ChartKind;
  status: ChartStatus;
  snapshotId: string | null;
  updatedAt: string | null;
  source: string | null;
  items: ChartRow[];
}
export interface ChartCacheEntry {
  snapshot: ChartSnapshot;
  etag: string | null;
  verifiedAt: number;
}

const REGION_PREF_KEY = 'mp_pc_chart_region_v1';
const KIND_PREF_KEY = 'mp_pc_chart_kind_v1';
const CACHE_KEY = 'mp_pc_chart_cache_v1';
const MAX_CACHE_ENTRIES = 8;
export const CHART_STALE_MS = 72 * 60 * 60 * 1000;
export const CHART_POPULAR_SOURCE_MAX_MS = 336 * 60 * 60 * 1000;
export const CHART_VIRAL_SOURCE_MAX_MS = CHART_STALE_MS;
export const CHART_POLL_MS = 15 * 60 * 1000;
export const CHART_FOCUS_THROTTLE_MS = 60 * 1000;

// ISO 3166-1 alpha-2, including territories that may not have a licensed chart.
const ISO_COUNTRIES = 'AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW'.split(' ');
const countrySet = new Set(ISO_COUNTRIES);
export function validChartRegion(value: unknown): value is string {
  return typeof value === 'string' && (value === 'GLOBAL' || countrySet.has(value));
}
export function defaultChartRegion(locale: string): string {
  try {
    const region = new Intl.Locale(locale).region;
    if (validChartRegion(region)) return region;
  } catch { /* unsupported locale */ }
  return 'UA';
}
export function initialChartRegion(): string {
  try {
    const saved = localStorage.getItem(REGION_PREF_KEY);
    if (validChartRegion(saved)) return saved;
  } catch { /* preferences optional */ }
  return defaultChartRegion(typeof navigator === 'undefined' ? 'uk-UA' : navigator.language);
}
export function saveChartRegion(region: string) {
  if (!validChartRegion(region)) return;
  try { localStorage.setItem(REGION_PREF_KEY, region); } catch { /* storage optional */ }
}
export function initialChartKind(): ChartKind {
  try { if (localStorage.getItem(KIND_PREF_KEY) === 'viral') return 'viral'; } catch { /* optional */ }
  return 'popular';
}
export function saveChartKind(kind: ChartKind) {
  if (kind !== 'popular' && kind !== 'viral') return;
  try { localStorage.setItem(KIND_PREF_KEY, kind); } catch { /* optional */ }
}
const regionNames = new Intl.DisplayNames(['uk'], { type: 'region' });
export function chartRegionName(code: string): string {
  return code === 'GLOBAL' ? 'Світ' : (regionNames.of(code) || code);
}
export const chartRegionOptions = ['GLOBAL', ...ISO_COUNTRIES.sort((a, b) =>
  chartRegionName(a).localeCompare(chartRegionName(b), 'uk'))];

export function chartCacheKey(server: string, region: string, kind: ChartKind): string {
  return JSON.stringify([validChartServer(server) ? server : null, region, kind]);
}
function boundedText(value: unknown, max: number): value is string {
  return typeof value === 'string' && value.length > 0 && value.length <= max && value.trim().length > 0;
}
function record(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Dates from the source are UTC and bound chart freshness independently of receipt age. */
export function chartSourceTime(value: unknown): number | null {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,7})?(?:Z|\+00:00)$/.test(value)) return null;
  const time = Date.parse(value);
  if (!Number.isFinite(time) || new Date(time).toISOString().slice(0,19) !== value.slice(0,19)) return null;
  return time;
}
export function chartSourceExpiresAt(snapshot: ChartSnapshot): number {
  const time = chartSourceTime(snapshot.updatedAt);
  return time === null ? -Infinity : time + (snapshot.kind === 'viral' ? CHART_VIRAL_SOURCE_MAX_MS : CHART_POPULAR_SOURCE_MAX_MS);
}
export function chartSourceIsFresh(snapshot: ChartSnapshot, now = Date.now()): boolean {
  const time = chartSourceTime(snapshot.updatedAt);
  return time !== null && time <= now + 5 * 60 * 1000 && now < chartSourceExpiresAt(snapshot);
}

/** Never reconstruct a chart by sorting or dropping rows. A malformed response is an error, not a list. */
export function parseChart(value: unknown, region: string, kind: ChartKind, now = Date.now()): ChartSnapshot {
  if (!record(value) || value.region !== region || value.kind !== kind || !Array.isArray(value.items)) {
    throw new Error('Invalid chart response');
  }
  if (value.status === 'unavailable') {
    if (value.items.length || value.snapshotId !== null || value.updatedAt !== null) throw new Error('Invalid unavailable chart');
    return { region, kind, status: 'unavailable', snapshotId: null, updatedAt: null, source: null, items: [] };
  }
  if ((value.status !== 'ready' && value.status !== 'stale') ||
      !boundedText(value.snapshotId, 256) || !boundedText(value.updatedAt, 80) ||
      chartSourceTime(value.updatedAt) === null || !boundedText(value.source, 256) ||
      value.items.length === 0 || value.items.length > 50) {
    throw new Error('Invalid chart snapshot');
  }
  let prevRank = 0;
  const rows: ChartRow[] = [];
  for (const row of value.items) {
    if (!record(row) || typeof row.rank !== 'number' || !Number.isSafeInteger(row.rank) ||
        row.rank <= prevRank || row.rank > 10000 || !boundedText(row.title, 500) || !boundedText(row.artist, 500) ||
        !boundedText(row.url, 2048) || !boundedText(row.source, 256)) {
      throw new Error('Invalid chart row');
    }
    rows.push({ rank: row.rank, title: row.title, artist: row.artist, url: row.url, source: row.source });
    prevRank = row.rank;
  }
  const snapshot: ChartSnapshot = { region, kind, status: value.status, snapshotId: value.snapshotId, updatedAt: value.updatedAt, source: value.source, items: rows };
  if (!chartSourceIsFresh(snapshot, now)) throw new Error('Chart source date is stale or invalid');
  return snapshot;
}

function cacheEntries(): Record<string, ChartCacheEntry> {
  try {
    const data = JSON.parse(localStorage.getItem(CACHE_KEY) || '{}');
    return record(data) ? data as Record<string, ChartCacheEntry> : {};
  } catch { return {}; }
}
function writeCacheEntries(entries: Record<string, ChartCacheEntry>) {
  try { localStorage.setItem(CACHE_KEY, JSON.stringify(entries)); } catch { /* storage optional */ }
}
export function getCachedChart(server: string, region: string, kind: ChartKind, now = Date.now()): ChartCacheEntry | null {
  try {
    const data = cacheEntries()[chartCacheKey(server, region, kind)];
    if (!data || !Number.isFinite(data.verifiedAt) || data.verifiedAt > now || now - data.verifiedAt >= CHART_STALE_MS) return null;
    const snapshot = parseChart(data.snapshot, region, kind, now);
    if (snapshot.status === 'unavailable') return null;
    return { snapshot, verifiedAt: data.verifiedAt, etag: cleanEtag(data.etag) };
  } catch { return null; }
}
function cleanEtag(value: unknown): string | null {
  return typeof value === 'string' && value.length <= 256 && /^(?:W\/)?"[\x21\x23-\x7e]*"$/.test(value) ? value : null;
}
export function saveCachedChart(server: string, region: string, kind: ChartKind, entry: ChartCacheEntry | null, now = Date.now()) {
  const key = chartCacheKey(server, region, kind);
  const entries = Object.fromEntries(Object.entries(cacheEntries()).filter(([, item]) =>
    item && Number.isFinite(item.verifiedAt) && item.verifiedAt <= now && now - item.verifiedAt < CHART_STALE_MS));
  if (entry && entry.snapshot.status !== 'unavailable' && now - entry.verifiedAt < CHART_STALE_MS && chartSourceIsFresh(entry.snapshot, now)) entries[key] = entry;
  else delete entries[key];
  const sorted = Object.entries(entries).sort((a, b) => b[1].verifiedAt - a[1].verifiedAt).slice(0, MAX_CACHE_ENTRIES);
  writeCacheEntries(Object.fromEntries(sorted));
}
export function staleChart(entry: ChartCacheEntry | null): ChartSnapshot | null {
  return entry ? { ...entry.snapshot, status: 'stale' } : null;
}

const MAX_CHART_RESPONSE_BYTES = 300_000;
function validChartServer(server: string): boolean {
  try {
    const url = new URL(server);
    return (url.protocol === 'https:' || url.protocol === 'http:') && !url.username && !url.password && !url.hash && !url.search;
  } catch { return false; }
}
async function readBoundedChartBody(response: Response, signal: AbortSignal): Promise<string> {
  const size = Number(response.headers.get('Content-Length'));
  if (size > MAX_CHART_RESPONSE_BYTES || !response.body) throw new Error('Chart response too large or missing');
  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8', { fatal: true });
  let text = '', bytes = 0;
  try {
    for (;;) {
      signal.throwIfAborted();
      const result = await reader.read();
      signal.throwIfAborted();
      if (result.done) break;
      bytes += result.value.byteLength;
      if (bytes > MAX_CHART_RESPONSE_BYTES) throw new Error('Chart response too large');
      text += decoder.decode(result.value, { stream: true });
    }
    return text + decoder.decode();
  } catch (error) {
    // Cancellation can race a noncooperative test transport; don't await cancel.
    void reader.cancel().catch(() => {});
    throw error;
  } finally {
    reader.releaseLock();
  }
}

export interface ChartFetchResult {
  snapshot: ChartSnapshot;
  entry: ChartCacheEntry | null;
  unsupported?: boolean;
}
export async function fetchChart(
  server: string, region: string, kind: ChartKind, cached: ChartCacheEntry | null,
  signal: AbortSignal, now: () => number = Date.now,
): Promise<ChartFetchResult> {
  if (!validChartServer(server) || !validChartRegion(region) || (kind !== 'popular' && kind !== 'viral')) throw new Error('Invalid chart selection');
  const ctrl = new AbortController();
  const abort = () => ctrl.abort(signal.reason);
  if (signal.aborted) abort();
  else signal.addEventListener('abort', abort, { once: true });
  const timeout = setTimeout(() => ctrl.abort(new DOMException('Timeout', 'TimeoutError')), 15000);
  try {
    const params = new URLSearchParams({ region, kind });
    const headers = new Headers({ Accept: 'application/json' });
    if (cached?.etag) headers.set('If-None-Match', cached.etag);
    ctrl.signal.throwIfAborted();
    const response = await fetch(server + '/api/charts?' + params, {
      method: 'GET', headers, signal: ctrl.signal, redirect: 'error', credentials: 'omit', cache: 'no-cache',
    });
    ctrl.signal.throwIfAborted();
    if (response.status === 404 || response.status === 405 || response.status === 501) {
      return { snapshot: { region, kind, status: 'unavailable', snapshotId: null, updatedAt: null, source: null, items: [] }, entry: null, unsupported: true };
    }
    if (response.status === 304) {
      if (!cached?.etag || !chartSourceIsFresh(cached.snapshot, now()) || now() - cached.verifiedAt >= CHART_STALE_MS) throw new Error('No valid cached chart for 304');
      const entry = { ...cached, verifiedAt: cached.snapshot.status === 'ready' ? now() : cached.verifiedAt };
      return { snapshot: entry.snapshot, entry };
    }
    if (!response.ok) throw new Error('Chart HTTP error');
    const body = await readBoundedChartBody(response, ctrl.signal);
    ctrl.signal.throwIfAborted();

    const snapshot = parseChart(JSON.parse(body), region, kind, now());
    if (snapshot.status === 'unavailable') return { snapshot, entry: null };
    // A stale response does not renew the original 72-hour freshness budget.
    const verifiedAt = snapshot.status === 'ready' ? now() :
      cached?.snapshot.snapshotId === snapshot.snapshotId ? cached.verifiedAt : now();
    return { snapshot, entry: { snapshot, verifiedAt, etag: cleanEtag(response.headers.get('ETag')) } };
  } finally {
    clearTimeout(timeout);
    signal.removeEventListener('abort', abort);
  }
}

export function currentChartServer(): string { return getServerUrl(); }

// Only official content URLs are externally opened. Unknown licensed providers
// still display ranked metadata, but their URLs are not sent to the shell.
export function safeChartLink(input: string): string | null {
  if (typeof input !== 'string' || input.length > 2048 || /[\s\\\u0000-\u001f\u007f]/u.test(input)) return null;
  let url: URL;
  try { url = new URL(input); } catch { return null; }
  if (url.protocol !== 'https:' || url.username || url.password || url.port || url.hash) return null;
  const h = url.hostname;
  const p = url.pathname;
  // Reject percent-encoded slashes, backslashes, control characters, and double encoding.
  if (/%(?:00|0[1-9a-f]|1[0-9a-f]|25|2f|5c|7f)/i.test(p) || p.startsWith('//')) return null;
  let decodedPath: string;
  try { decodedPath = decodeURIComponent(p); } catch { return null; }
  if (decodedPath.split('/').some(part => /^(?:download|redirect|api)$/i.test(part) || /\.(?:exe|msi|zip|apk|bat|cmd|ps1|com|scr|dll)$/i.test(part))) return null;
  const hasOnly = (key: string) => [...url.searchParams.keys()].length === 1 && url.searchParams.has(key);
  const noQuery = url.search === '';
  const slug = '[^/]+';
  const videoId = '[A-Za-z0-9_-]{11}';
  const validVideo = new RegExp('^' + videoId + '$');
  const path = (pattern: string) => new RegExp('^' + pattern + '/?$').test(p);
  if (['youtube.com', 'www.youtube.com', 'music.youtube.com', 'm.youtube.com'].includes(h)) {
    if (p === '/watch' && hasOnly('v') && validVideo.test(url.searchParams.get('v') || '')) return url.href;
    if (noQuery && path('/shorts/' + videoId)) return url.href;
  } else if (h === 'youtu.be' && noQuery && path('/' + videoId)) return url.href;
  else if (['tiktok.com', 'www.tiktok.com'].includes(h) && noQuery && path('/music/' + slug + '-[0-9]{5,30}')) return url.href;
  else if (h === 'open.spotify.com' && noQuery && path('/track/[A-Za-z0-9]{22}')) return url.href;
  else if (h === 'music.apple.com') {
    if (noQuery && path('/[a-z]{2}/song/' + slug + '/[0-9]+')) return url.href;
    if (path('/[a-z]{2}/album/' + slug + '/[0-9]+') && hasOnly('i') && /^\d+$/.test(url.searchParams.get('i') || '')) return url.href;
  } else if (['soundcloud.com', 'www.soundcloud.com', 'audius.co', 'www.audius.co'].includes(h) && noQuery && path('/[A-Za-z0-9][A-Za-z0-9._-]*/[A-Za-z0-9][A-Za-z0-9._-]*') && !p.split('/').some(part => /^(?:sets|discover|stream|oauth|redirect)$/i.test(part))) return url.href;
  else if (['last.fm', 'www.last.fm'].includes(h) && noQuery && path('/music/' + slug + '/_/' + slug)) return url.href;
  else if (['jamendo.com', 'www.jamendo.com'].includes(h) && noQuery && path('/track/[0-9]+(?:/' + slug + ')?')) return url.href;
  else if (h === 'listenbrainz.org' && noQuery && path('/track/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}')) return url.href;
  else if (h === 'musicbrainz.org' && noQuery && path('/recording/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}')) return url.href;
  else if (['deezer.com', 'www.deezer.com'].includes(h) && noQuery && path('/(?:[a-z]{2}/)?track/[0-9]+')) return url.href;
  else if (['shazam.com', 'www.shazam.com'].includes(h) && noQuery && path('/track/[0-9]+(?:/' + slug + ')?')) return url.href;
  return null;
}
