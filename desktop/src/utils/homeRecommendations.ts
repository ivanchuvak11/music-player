import { sequenceMix } from './mixSequence.ts';
import { searchSoundCloud, searchYouTube } from '../api/musicApi.ts';
import type { UnifiedTrack } from '../types/music';
import { extractCompositionIdentity, isSameComposition, normalizeCompositionText } from './playbackQueue.ts';

// Home recommendation policy only. Interactive search and explicit playback/queue choices
// are intentionally unaffected; those can still return podcasts, covers and extended tracks.
const MIN_SONG_MS = 45_000;
const MAX_SONG_MS = 9 * 60 * 1000;
const SONG_SOURCES = new Set(['youtube', 'soundcloud', 'audius', 'jamendo']);

const CATALOG_ARTIST = /^(?:various artists?|unknown(?: artist)?|без виконавця|неизвестный исполнитель|youtube(?: music)?|soundcloud|music|audio|7clouds|lyrics?(?: (?:hub|channel|world|music|hd))?|(?:top|viral|daily|best|global|ukrainian|pop|chill|phonk|rock|rap|dance|music) (?:hits|songs|tracks|music|playlist|hub|channel|mixes)(?: \d{4})?|(?:топ|кращі|лучшие|українські|украинские) (?:хіти|хиты|пісні|песни)(?: \d{4})?)$/u;
const EMPTY_TITLE = /^(?:untitled|unknown(?: track)?|без назви|без названия|track(?: \d+)?|audio(?: \d+)?)$/u;
const NON_SONG_GENRE = /^(?:podcast|podcasts|spoken word|audiobooks?|talk(?: radio)?|interview|tutorial|подкаст[иы]?|аудіокниг[аи]|аудиокниг[аи]|інтерв ю|интервью)$/u;

// Text denotes a collection/program rather than one named recording. Do not reject
// ordinary song names solely because they contain "mix", "live", "cover" or "hit".
const COLLECTION_CUES = [
  /(?:^| )(?:(?:full|complete) (?:album|discography|concert)|greatest hits|(?:dj|live) set|mega ?mix|mega mashup|year mix|year end mix|non ?stop|medley of|live stream|24 7)(?: |$)/u,
  /(?:^| )(?:(?:top|best|greatest|popular|viral|trending|global) (?:\d+ )?(?:[\p{L}]+ ){0,2}(?:hits|songs|tracks|playlist|compilation)|(?:hits|songs|tracks|mix|playlist) (?:19|20)\d{2}|(?:19|20)\d{2} (?:hits|songs|tracks|mix|playlist))(?: |$)/u,
  /(?:^| )(?:(?:playlist|compilation|megamix) (?:\d+|of|for|mix|hits|songs)|(?:music|workout|chill|party|official|complete|ultimate|hits|pop|rock|phonk|jazz|blues|relax|rap) (?:playlist|compilation)|(?:workout|chill|party|summer|best|ultimate) (?:music )?mix|(?:\d+|one|two|three) hours?|\d+ hrs?)(?: |$)/u,
  /(?:^| )(?:(?:топ|найкращі|кращі|гарячі|популярні|нові|свіжі|лучшие|популярные|новые|горячие|українські|украинские) (?:\d+ )?(?:[\p{L}]+ ){0,2}(?:хіти|хиты|пісні|песни|треки)|(?:хіти|хиты|пісні|песни|мікс|микс) (?:19|20)\d{2}|(?:збірка|збірник|сборник|підбірка|подборка) (?:хітів|хитов|пісень|песен|музики|музыки)|мегамікс|мегамикс|(?:\d+|одна|дві|два) (?:годин[аи]?|час(?:а|ов)?))(?: |$)/u,
];
const CATALOG_TERMS = /(?:^| )(?:playlist|compilation|medley|megamix|плейліст|плейлист|збірка|збірник|сборник)(?: |$)/u;
const NON_SONG_TITLE_CUES = /(?:^| )(?:(?:podcast|audiobook|tutorial|interview|reaction|review) (?:\d+|with|to|episode|part|about)|(?:episode|part) \d+ (?:podcast|interview)|(?:подкаст|аудіокнига|аудиокнига|інтерв ю|интервью|реакція|реакция|розбір|разбор) (?:\d+|з|с|на|випуск|выпуск|про))(?: |$)/u;

// Version qualifiers deliberately limited to explicit modifiers, not leading title words
// ("Cover Me", "Live Forever", "Original Mix", "Hit The Road" remain valid).
const VARIANT_QUALIFIER = /^(?:karaoke(?: version)?|караоке|slowed(?: down| reverb)?|sped up|speed up|nightcore|8d audio|16d audio|(?:lyrics? )?translation(?: (?:by|to|into) .+)?|(?:переклад|перевод)(?: .+)?|(?:український|русский|англійський) (?:переклад|перевод)|mashup)$/u;
const TRAILING_VARIANT = /(?:^|\s)(?:slowed\s*\+?\s*reverb|sped\s+up|nightcore|karaoke(?:\s+version)?|\b(?:ukrainian|english|russian)\s+translation|переклад\s+(?:українською|англійською|тексту)|перевод\s+на\s+.+)\s*$/iu;
const VARIANT_SUFFIX = /\s+(?:караоке|переклад|перевод|slowed|nightcore|mashup)\s*$/iu;
const COVER_QUALIFIER = /^(?:(?:official|acoustic|vocal|piano|guitar|instrumental|live) )?(?:cover|кавер)(?: version|версія|версия| by .+)?$/u;

function validText(value: unknown, max: number): value is string {
  return typeof value === 'string' && !!value.trim() && value.length <= max;
}

function titlePartsForRecommendation(title: string, artist: string): { modifiers: string[]; uncreditedTitle: string } {
  const bracketSegments = Array.from(title.matchAll(/[([{]([^()[\]{}]{1,140})[)\]}]/g), m => m[1]);
  const dashSegments = title.split(/\s+(?:[-–—]|\|)\s+/);
  // Artist - Title is not itself a variant tag, even when Title is "Cover"
  // or "Translation". Peel only extras after an explicit artist credit.
  const firstPart = normalizeCompositionText(dashSegments[0]);
  const artistPart = extractCompositionIdentity({ artist, title: 'Placeholder' }).rawArtistNorm;
  const credited = firstPart === artistPart && dashSegments.length > 1;
  return {
    modifiers: [...bracketSegments, ...dashSegments.slice(credited ? 2 : 1)].map(normalizeCompositionText),
    uncreditedTitle: credited ? dashSegments.slice(1).join(' - ') : title,
  };
}

function titleHasVariant(title: string, artist: string): boolean {
  const { modifiers, uncreditedTitle } = titlePartsForRecommendation(title, artist);
  return modifiers.some(segment => VARIANT_QUALIFIER.test(segment)) ||
    (uncreditedTitle.trim().includes(' ') && TRAILING_VARIANT.test(uncreditedTitle)) ||
    VARIANT_SUFFIX.test(uncreditedTitle);
}

function explicitCover(track: UnifiedTrack): boolean {
  const { modifiers, uncreditedTitle } = titlePartsForRecommendation(track.title, track.artist);
  return modifiers.some(segment => COVER_QUALIFIER.test(segment)) ||
    /\s+cover\s+by\s+.+$/iu.test(uncreditedTitle);
}

function sameRecommendationComposition(a: UnifiedTrack, b: UnifiedTrack): boolean {
  if (isSameComposition(a, b)) return true;
  // Standalone credited covers are valid recommendations, but do not offer
  // several explicit covers of the same named song with comparable durations.
  // Unrelated artists sharing a normal title are never merged on title alone.
  if (!explicitCover(a) && !explicitCover(b)) return false;
  const left = extractCompositionIdentity(a).coreTitle;
  const right = extractCompositionIdentity(b).coreTitle;
  return !!left && left === right &&
    Math.abs(a.durationMs - b.durationMs) <= Math.max(a.durationMs, b.durationMs) * 0.25;
}

function hasCollectionOrNonSongTitle(track: UnifiedTrack): boolean {
  const title = normalizeCompositionText(track.title);
  if (COLLECTION_CUES.some(re => re.test(title)) || NON_SONG_TITLE_CUES.test(title)) return true;
  if (CATALOG_TERMS.test(title) && (track.durationMs > 5 * 60 * 1000 || /[([{|]\s*(?:playlist|compilation|medley|плейліст|плейлист|збірка|сборник)\s*[)\]}|]/iu.test(track.title))) return true;
  const raw = track.title;
  // Multiple separate artist/song segments or stacked hashtags indicate a mixed/SEO item.
  const pipeParts = raw.split(/\s*[|•]\s*/).filter(Boolean);
  if (pipeParts.filter(p => /\s+[-–—]\s+/.test(p)).length >= 2) return true;
  if ((raw.match(/#[\p{L}\p{N}_]+/gu) || []).length >= 3) return true;
  if (pipeParts.length >= 4 && raw.length > 100) return true;
  return titleHasVariant(raw, track.artist);
}

function knownArtist(track: Pick<UnifiedTrack, 'artist' | 'title'>): string | null {
  const identity = extractCompositionIdentity(track);
  if (identity.isUploaderGeneric || !identity.artists.length || !identity.coreTitle) return null;
  const first = identity.artists[0];
  if (!first || CATALOG_ARTIST.test(first)) return null;
  // A generic uploader is acceptable only when the title explicitly identifies
  // a different, credible artist ("Artist - Title"). Raw metadata stays intact.
  if (CATALOG_ARTIST.test(identity.rawArtistNorm) && first === identity.rawArtistNorm) return null;
  return first;
}

export function isHomeRecommendationSong(track: UnifiedTrack): boolean {
  if (!track || !SONG_SOURCES.has(track.source)) return false;
  if (!validText(track.externalId, 256) || /^(?:null|undefined)$/i.test(track.externalId.trim())) return false;
  if (track.uid !== `${track.source}:${track.externalId}`) return false;
  if (!validText(track.title, 240) || !validText(track.artist, 180)) return false;
  if (!Number.isFinite(track.durationMs) || track.durationMs < MIN_SONG_MS || track.durationMs > MAX_SONG_MS) return false;
  if (EMPTY_TITLE.test(normalizeCompositionText(track.title))) return false;
  if (typeof track.genre === 'string' && NON_SONG_GENRE.test(normalizeCompositionText(track.genre))) return false;
  return !!knownArtist(track) && !hasCollectionOrNonSongTitle(track);
}

interface SelectionOptions {
  limit?: number;
  maxPerArtist?: number;
  excluded?: readonly UnifiedTrack[];
}

// Keep each provider/query in its native candidate order, interleave independent
// pools for discovery and cap artist saturation. No views/likes/chart metrics.
export function selectHomeRecommendationSongs(
  pools: readonly (readonly UnifiedTrack[])[],
  { limit = 20, maxPerArtist = 3, excluded = [] }: SelectionOptions = {},
): UnifiedTrack[] {
  const accepted: UnifiedTrack[] = [];
  const artistCount = new Map<string, number>();
  const seen = new Set(excluded.map(t => t.uid));
  const offsets = pools.map(() => 0);

  const accept = (track: UnifiedTrack): boolean => {
    if (!isHomeRecommendationSong(track) || seen.has(track.uid)) return false;
    if (excluded.some(other => sameRecommendationComposition(other, track)) || accepted.some(other => sameRecommendationComposition(other, track))) return false;
    const key = knownArtist(track)!.replace(/^the /u, '').replace(/\s+/g, '');
    const count = artistCount.get(key) ?? 0;
    if (count >= maxPerArtist) return false;
    artistCount.set(key, count + 1);
    seen.add(track.uid);
    accepted.push(track);
    return true;
  };

  while (accepted.length < limit && pools.some((pool, i) => offsets[i] < pool.length)) {
    for (let i = 0; i < pools.length && accepted.length < limit; i++) {
      while (offsets[i] < pools[i].length) {
        if (accept(pools[i][offsets[i]++])) break;
      }
    }
  }
  // Intentionally return fewer rows rather than re-admit low-quality or repetitive entries.
  return accepted;
}

interface FeedPair {
  sc: string;
  yt: string;
}

// Explicit single-track intent, no fixed year, no generic "top songs" that
// invites playlist/megamiх uploaders. Pair rotation stays deterministic.
const HOME_FEED_PAIRS: readonly FeedPair[] = [
  { sc: 'ukrainian pop single track', yt: 'українська поп пісня official audio' },
  { sc: 'ukrainian rock indie track', yt: 'український рок інді пісня official audio' },
  { sc: 'phonk drift track', yt: 'phonk drift single track' },
  { sc: 'pop single track', yt: 'pop single official audio' },
  { sc: 'lofi chill instrumental track', yt: 'lofi chillhop single instrumental track' },
  { sc: 'synthwave retrowave track', yt: 'synthwave retrowave single track' },
];

export function homeFeedQueryPlan(
  index: number,
  rotate: boolean,
  liked: readonly UnifiedTrack[],
  recent: readonly UnifiedTrack[],
): { pairs: [FeedPair, FeedPair]; nextIndex: number } {
  const safeIndex = Math.max(0, Math.floor(index)) % HOME_FEED_PAIRS.length;
  const nextIndex = rotate ? (safeIndex + 2) % HOME_FEED_PAIRS.length : safeIndex;
  const first = HOME_FEED_PAIRS[rotate ? (safeIndex + 1) % HOME_FEED_PAIRS.length : 0];
  const second = HOME_FEED_PAIRS[rotate ? (safeIndex + 2) % HOME_FEED_PAIRS.length : 2];
  const taste = [...liked.slice(0, 8), ...recent.slice(0, 8)].find(isHomeRecommendationSong);
  const artist = taste && knownArtist(taste);
  // Only reuse credible remote artists from already available favorites/history.
  // Keep a second independent discovery theme. Rotate alternates taste and broad discovery.
  return {
    pairs: [artist && (!rotate || nextIndex % 4 === 2)
      ? { sc: artist, yt: `${artist} official audio` } : first, second],
    nextIndex,
  };
}

function contextualVibe(track: UnifiedTrack): FeedPair | null {
  const hay = normalizeCompositionText(`${track.title} ${track.artist} ${track.genre ?? ''}`);
  if (/(?:^| )(?:phonk|фонк|drift|cowbell)(?: |$)/u.test(hay)) return HOME_FEED_PAIRS[2];
  if (/(?:^| )(?:lofi|lo fi|chillhop|study beat|ambient)(?: |$)/u.test(hay)) return HOME_FEED_PAIRS[4];
  if (/(?:^| )(?:synthwave|retrowave|darksynth)(?: |$)/u.test(hay)) return HOME_FEED_PAIRS[5];
  if (/(?:^| )(?:jazz|blues|джаз|блюз)(?: |$)/u.test(hay)) return { sc: 'smooth jazz single track', yt: 'jazz blues single official audio' };
  if (/(?:^| )(?:rock|metal|рок|метал)(?: |$)/u.test(hay)) return { sc: 'alternative rock single track', yt: 'rock metal single official audio' };
  if (/(?:^| )(?:rap|hip hop|реп)(?: |$)/u.test(hay)) return { sc: 'hip hop rap single track', yt: 'hip hop single official audio' };
  if (/[іїєґ]/u.test(hay)) return HOME_FEED_PAIRS[0];
  if (/(?:^| )(?:pop|поп)(?: |$)/u.test(hay)) return HOME_FEED_PAIRS[3];
  return null;
}

export function similarHomeQueryPlan(seed: UnifiedTrack): FeedPair[] {
  if (!seed || !SONG_SOURCES.has(seed.source) || !validText(seed.title, 240) || !validText(seed.artist, 180)) return [];
  const artist = knownArtist(seed);
  if (!artist) return [];
  const vibe = contextualVibe(seed);
  return [
    { sc: artist, yt: `${artist} official audio` },
    vibe ?? { sc: `${artist} related artists`, yt: `${artist} similar artists single track` },
  ];
}

export async function fetchSimilarHomeRecommendations(seed: UnifiedTrack, signal?: AbortSignal): Promise<UnifiedTrack[]> {
  const pairs = similarHomeQueryPlan(seed);
  if (!pairs.length || signal?.aborted) return [];
  const settled = await Promise.allSettled(pairs.flatMap(pair => [
    searchYouTube(pair.yt, 16, signal),
    searchSoundCloud(pair.sc, 14, signal),
  ]));
  if (signal?.aborted) return [];
  // Never query the exact seed title for home similarity: it invites covers,
  // translations and alternate uploads of the same song.
  const pools = settled.map(result => result.status === 'fulfilled' ? result.value : []);
  const selected = selectHomeRecommendationSongs(pools, { excluded: [seed], maxPerArtist: 2 });
  return sequenceMix(selected, seed, seed, false, selected.length);
}
