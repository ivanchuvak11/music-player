import type { UnifiedTrack } from '../types/music';

type TrackLike = Pick<UnifiedTrack, 'uid' | 'title' | 'artist' | 'source' | 'durationMs'> & {
  externalId?: string;
};

const FILE_EXT_RE = /\.(?:mp3|m4a|flac|wav|ogg|opus|aac|webm|mp4)\s*$/i;
const DASH_SPLIT_RE = /\s+[-–—]\s+/;
const PIPE_SPLIT_RE = /\s*(?:\||\/\/)\s*/;
const BRACKET_RE = /[([{]([^()[\]{}]{1,140})[)\]}]/g;

const PART_MARKER_RE = /\b(?:part|pt|vol|volume|chapter|ch|act|episode|ep)\.?\s*(?:\d+|[ivx]+)\b/i;

const VERSION_OR_NOISE_KEYWORD_RE =
  /(?:^|[\s,._+\-/])(?:official(?:\s+(?:music\s+)?(?:video|audio|clip|mv|m\/v|lyric\s+video|visualizer))?|music\s*video|lyric\s*video|lyrics?|visualizer|audio\s*only|full\s*(?:song|audio|version|track)|mv|m\/v|clip|hd|4k|8k|hq|1080p|720p|60fps|uhd|vevo|topic|remaster(?:ed)?|remix(?:ed)?|rework|bootleg|flip|blend|vip|mashup|megamix|radio\s*edit|single\s*edit|album\s*edit|video\s*edit|extended(?:\s*(?:mix|version))?|club\s*mix|original\s*(?:mix|version)|album\s*version|single\s*version|clean|explicit|deluxe|bonus(?:\s*track)?|anniversary(?:\s*edition)?|edition|mono|stereo|taylor'?s\s*version|slowed|reverb|sped\s*up|speed\s*up|speeding\s*up|nightcore|8d|16d|3d\s*audio|bass\s*boost(?:ed)?|pitched|chopped|screwed|tiktok|live(?:\s+at\b.*)?|concert|acoustic|unplugged|instrumental|karaoke|minus|cover|tribute|demo|session|orchestral|symphonic|piano\s*version|guitar\s*version|studio\s*version|re-?upload(?:ed)?|mirror|unreleased|leak(?:ed)?|prod\.?\s*by|feat\.?|ft\.?|featuring|from\s+["“«']|soundtrack|ost|motion\s+picture|за\s+участю(?:\s+виконавців)?|при\s+участии|с\s+участием|прем['’]?єра|премьера|офіційн[а-яіїєґ]*|официальн[а-я]*|кліп|клип|відео|видео|слова|текст|з\s+текстом|ремікс\w*|ремикс\w*|ремастер\w*|кавер\w*|сповільн\w*|прискор\w*|наживо|вживу|концерт\w*|акусти\w*|караоке|інструментал\w*|мінус|перезалив\w*)(?=$|[\s,._+\-/])/i;

const YEAR_ONLY_RE = /^(?:19|20)\d{2}(?:\s*(?:remaster(?:ed)?|mix|version|edition|live))?$/i;

const FEAT_INLINE_RE = /\s*(?:feat\.?|ft\.?|featuring|за\s+участю(?:\s+виконавців)?|при\s+участии)\s+([^()[\]{}|]+)$/i;

const TRAILING_NOISE_WORD_RE =
  /\s+(?:official\s+(?:music\s+)?(?:video|audio|clip|mv)|music\s+video|lyric\s+video|lyrics|visualizer|remastered(?:\s+\d{4})?|remaster(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|remix|slowed(?:\s*\+?\s*reverb)?|reverb|sped\s+up|speed\s+up|nightcore|8d(?:\s+audio)?|16d|bass\s+boost(?:ed)?|karaoke|instrumental|acoustic|unplugged|live|cover|re-?upload(?:ed)?|audio\s+only|radio\s+edit|extended\s+mix|hd|4k|hq|кліп|відео|слова|ремікс|ремикс|кавер|караоке|перезалив|наживо|вживу|сповільнена|акустика)\s*$/i;

const CHANNEL_SUFFIX_RE =
  /(?:\s*-\s*topic\s*$|\s+\b(?:official|vevo|music|channel|records|recordings|tv|hd|4k|hq|lyrics?|audio|uploads?|clips?)\b\s*$)/i;

const GENERIC_UPLOADER_RE =
  /^(?:|unknown(?:\s+artist)?|<unknown>|various\s+artists?|music|youtube(?:\s+music)?|soundcloud|audio|radio|local)$/i;

const AGGREGATOR_UPLOADER_RE =
  /\b(?:7clouds|lyric\s*videos?|lyrics?(?:\s+(?:hub|channel|world|music|hd|4k))?|trap\s*nation|bass\s*nation|music\s*(?:hub|channel|vault|archive|uploads?)|dopemusic|karaoke|party\s*tyme|speeding\s*up|sped\s*up|slowed(?:\s*(?:\+|&|and)?\s*reverb)?|reverb\s*(?:audio|music|channel|edits?|vault)|nightcore|8d\s*(?:tunes?|audio|music)|bass\s*boost(?:ed)?|re-?upload(?:ed|s|er)?|fan\s*channel|daily\s*music)\b/i;

const GENERIC_FILENAME_RE = /^(?:track|audio|song|untitled|recording|record|voice|memo)\s*\d*$/i;

const CYR_TO_LAT: Record<string, string> = {
  а: 'a', б: 'b', в: 'v', г: 'h', ґ: 'g', д: 'd', е: 'e', є: 'ye', ж: 'zh', з: 'z',
  и: 'y', і: 'i', ї: 'yi', й: 'y', к: 'k', л: 'l', м: 'm', н: 'n', о: 'o', п: 'p',
  р: 'r', с: 's', т: 't', у: 'u', ф: 'f', х: 'kh', ц: 'ts', ч: 'ch', ш: 'sh', щ: 'shch',
  ю: 'yu', я: 'ya', ы: 'y', э: 'e', ё: 'yo', ь: '', ъ: '',
};

const CYRILLIC_RE = /[\u0400-\u04ff]/;
const LATIN_DIACRITIC_RE = /[\u00c0-\u024f\u1e00-\u1eff]/;

/**
 * Normalizes text while preserving distinct Ukrainian Cyrillic letters (ї/і, й/и)
 * and folding Latin diacritics (é -> e, ë -> e) plus intra-word apostrophes.
 */
export function normalizeCompositionText(value: string): string {
  if (!value) return '';
  let s = value.normalize('NFC').toLowerCase();
  // Fold Latin diacritics only, leaving Cyrillic letters (ї, й) intact
  if (LATIN_DIACRITIC_RE.test(s)) {
    s = s.replace(/[A-Za-z\u00c0-\u024f\u1e00-\u1eff]+/g, (word) =>
      word.normalize('NFD').replace(/\p{Mn}+/gu, ''),
    );
  }
  s = s.replace(/ё/g, 'е').replace(/ґ/g, 'г');
  s = s.replace(/([\p{L}\p{N}])['’`]([\p{L}\p{N}])/gu, '$1$2');
  return s
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

function transliterateForMatch(norm: string): string {
  if (!norm || !CYRILLIC_RE.test(norm)) return norm;
  let out = '';
  for (const ch of norm) {
    out += ch in CYR_TO_LAT ? CYR_TO_LAT[ch] : ch;
  }
  return out.replace(/\s+/g, ' ').trim();
}

function stripChannelSuffixes(artist: string): string {
  let cur = (artist || '').trim();
  cur = cur.replace(/^YouTube(?:\s+Music)?\s*[-–—:]?\s*/i, '');
  cur = cur.replace(/\s*[([{](?:official|vevo|topic|music|channel|hd|4k|lyrics?|audio|re-?upload\w*)[)\]}]\s*/gi, ' ').trim();
  let prev = '';
  while (cur !== prev) {
    prev = cur;
    cur = cur.replace(CHANNEL_SUFFIX_RE, '').trim();
  }
  // Handle attached VEVO / Official suffix without space (e.g. "TheWeekndVEVO", "QueenOfficial")
  cur = cur.replace(/([a-z0-9])(?:vevo|official)$/i, '$1').trim();
  return cur;
}

function splitArtistTokens(raw: string): string[] {
  if (!raw) return [];
  const cleaned = raw
    .replace(FEAT_INLINE_RE, ', $1')
    .replace(/\s*(?:,|&|\+|\/|×|\bx\b|\band\b|\bі\b|\bта\b|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b)\s*/gi, ',');
  const parts = cleaned
    .split(',')
    .map((p) => normalizeCompositionText(stripChannelSuffixes(p)))
    .filter((p) => p.length > 0 && !GENERIC_UPLOADER_RE.test(p));
  return Array.from(new Set(parts));
}

function isNoiseOrVersionSegment(seg: string): boolean {
  const t = seg.trim();
  if (!t) return true;
  if (PART_MARKER_RE.test(t) && !VERSION_OR_NOISE_KEYWORD_RE.test(t)) return false;
  return YEAR_ONLY_RE.test(t) || VERSION_OR_NOISE_KEYWORD_RE.test(t);
}

function isGenericOrAggregatorArtist(rawArtist: string): boolean {
  const trimmed = (rawArtist || '').trim();
  if (GENERIC_UPLOADER_RE.test(trimmed)) return true;
  if (AGGREGATOR_UPLOADER_RE.test(trimmed)) return true;
  const stripped = stripChannelSuffixes(trimmed);
  if (GENERIC_UPLOADER_RE.test(stripped)) return true;
  return false;
}

export interface CompositionIdentity {
  coreTitle: string;
  artists: string[];
  rawArtistNorm: string;
  isUploaderGeneric: boolean;
  hasVersionOrNoiseTag: boolean;
  swappedCoreTitle: string;
  swappedArtists: string[];
}

export function extractCompositionIdentity(track: Pick<TrackLike, 'title' | 'artist'>): CompositionIdentity {
  const rawTitle = (track.title || '').trim();
  const rawArtist = (track.artist || '').trim();

  let working = rawTitle.replace(FILE_EXT_RE, '').trim();
  let hasVersionOrNoiseTag = false;
  const featArtists: string[] = [];

  // Strip pipe-delimited trailing noise (e.g. "Queen - Bohemian Rhapsody | Official Video | Lyrics")
  if (PIPE_SPLIT_RE.test(working)) {
    const pipeParts = working.split(PIPE_SPLIT_RE).map((p) => p.trim()).filter(Boolean);
    if (pipeParts.length > 1) {
      const kept = [pipeParts[0]];
      for (let i = 1; i < pipeParts.length; i++) {
        if (isNoiseOrVersionSegment(pipeParts[i])) {
          hasVersionOrNoiseTag = true;
        } else {
          // Non-noise second pipe segment is usually channel/show tag when first part already has "Artist - Title"
          if (DASH_SPLIT_RE.test(pipeParts[0])) {
            hasVersionOrNoiseTag = true;
          } else {
            kept.push(pipeParts[i]);
          }
        }
      }
      working = kept.join(' ').trim();
    }
  }

  // Strip version/noise/feat brackets while preserving distinguishing part markers like (Part 2) / (Pt. 1)
  working = working.replace(BRACKET_RE, (full, inner: string) => {
    const innerTrim = inner.trim();
    if (!innerTrim) return ' ';
    const featInBracket = /^(?:feat\.?|ft\.?|featuring|за\s+участю(?:\s+виконавців)?|при\s+участии)\s+(.+)$/i.exec(innerTrim);
    if (featInBracket) {
      featArtists.push(...splitArtistTokens(featInBracket[1]));
      hasVersionOrNoiseTag = true;
      return ' ';
    }
    if (PART_MARKER_RE.test(innerTrim) && !VERSION_OR_NOISE_KEYWORD_RE.test(innerTrim)) {
      return full;
    }
    if (isNoiseOrVersionSegment(innerTrim)) {
      hasVersionOrNoiseTag = true;
      return ' ';
    }
    return full;
  }).trim();

  // Strip inline "feat. ..." tail
  const featMatch = FEAT_INLINE_RE.exec(working);
  if (featMatch) {
    featArtists.push(...splitArtistTokens(featMatch[1]));
    working = working.slice(0, featMatch.index).trim();
    hasVersionOrNoiseTag = true;
  }

  // Split on dash separators and peel off trailing version/noise segments first
  // e.g. "Queen - Bohemian Rhapsody - Remastered 2011" -> ["Queen", "Bohemian Rhapsody"]
  // e.g. "Bohemian Rhapsody - Remastered 2011" -> ["Bohemian Rhapsody"]
  const dashSegments = working.split(DASH_SPLIT_RE).map((s) => s.trim()).filter(Boolean);
  while (dashSegments.length > 1 && isNoiseOrVersionSegment(dashSegments[dashSegments.length - 1])) {
    dashSegments.pop();
    hasVersionOrNoiseTag = true;
  }

  const fieldArtists = splitArtistTokens(rawArtist);
  const uploaderGeneric = isGenericOrAggregatorArtist(rawArtist);
  let titlePart = dashSegments.join(' - ');
  let extractedArtists: string[] = [];
  let swappedCoreTitle = '';
  let swappedArtists: string[] = [];

  if (dashSegments.length >= 2) {
    const left = dashSegments[0];
    const right = dashSegments.slice(1).join(' - ');
    const leftArtists = splitArtistTokens(left);
    const rightArtists = splitArtistTokens(right);
    const leftWords = left.split(/\s+/).filter(Boolean).length;
    const rightIsPartOnly = PART_MARKER_RE.test(right) && right.split(/\s+/).length <= 3;

    const fieldMatchesLeft = fieldArtists.some((fa) => leftArtists.some((la) => sameArtistName(fa, la)));
    const fieldMatchesRight = fieldArtists.some((fa) => rightArtists.some((ra) => sameArtistName(fa, ra)));

    if (!rightIsPartOnly) {
      if (fieldMatchesLeft) {
        extractedArtists = leftArtists;
        titlePart = right;
      } else if (fieldMatchesRight) {
        extractedArtists = rightArtists;
        titlePart = left;
      } else if (leftWords <= 5) {
        // Reupload / YouTube format "Artist - Title" (or reversed "Title - Artist" on uploader channels)
        extractedArtists = leftArtists;
        titlePart = right;
        if (rightArtists.length > 0 && right.split(/\s+/).length <= 4) {
          swappedCoreTitle = cleanCoreTitle(left);
          swappedArtists = rightArtists;
        }
      }
    }
  }

  // Peel bare trailing noise words (e.g. "Blinding Lights slowed reverb", "Numb official video")
  let cleanedTitle = titlePart;
  for (let i = 0; i < 4; i++) {
    const next = cleanedTitle.replace(TRAILING_NOISE_WORD_RE, '').trim();
    if (next === cleanedTitle || !next) break;
    hasVersionOrNoiseTag = true;
    cleanedTitle = next;
  }

  const coreTitle = cleanCoreTitle(cleanedTitle) || normalizeCompositionText(rawTitle);
  const allArtists = Array.from(
    new Set([
      ...extractedArtists,
      ...(uploaderGeneric && extractedArtists.length > 0 ? [] : fieldArtists),
      ...featArtists,
    ]),
  );

  return {
    coreTitle,
    artists: allArtists,
    rawArtistNorm: normalizeCompositionText(stripChannelSuffixes(rawArtist)),
    isUploaderGeneric: uploaderGeneric && extractedArtists.length === 0,
    hasVersionOrNoiseTag,
    swappedCoreTitle,
    swappedArtists,
  };
}

function cleanCoreTitle(text: string): string {
  let cur = (text || '').trim();
  for (let i = 0; i < 4; i++) {
    const next = cur.replace(TRAILING_NOISE_WORD_RE, '').trim();
    if (next === cur || !next) break;
    cur = next;
  }
  return normalizeCompositionText(cur);
}

function stripLeadingThe(norm: string): string {
  return norm.startsWith('the ') && norm.length > 5 ? norm.slice(4) : norm;
}

function sameArtistName(a: string, b: string): boolean {
  if (!a || !b) return false;
  if (a === b) return true;
  const aNoThe = stripLeadingThe(a);
  const bNoThe = stripLeadingThe(b);
  if (aNoThe === bNoThe) return true;

  const aCompact = a.replace(/\s+/g, '');
  const bCompact = b.replace(/\s+/g, '');
  if (aCompact.length >= 4 && aCompact === bCompact) return true;

  // Transliterate only when comparing across Cyrillic and Latin scripts
  if (CYRILLIC_RE.test(a) === CYRILLIC_RE.test(b)) return false;

  const aLat = transliterateForMatch(a);
  const bLat = transliterateForMatch(b);
  if (aLat === bLat) return true;
  const aLatCompact = aLat.replace(/\s+/g, '');
  const bLatCompact = bLat.replace(/\s+/g, '');
  return aLatCompact.length >= 4 && aLatCompact === bLatCompact;
}

function sameCoreTitle(a: string, b: string): boolean {
  if (!a || !b) return false;
  if (a === b) return true;
  if (CYRILLIC_RE.test(a) === CYRILLIC_RE.test(b)) return false;
  const aLat = transliterateForMatch(a);
  const bLat = transliterateForMatch(b);
  return aLat.length > 0 && aLat === bLat;
}

function artistsOverlap(a: string[], b: string[]): boolean {
  for (const x of a) {
    for (const y of b) {
      if (sameArtistName(x, y)) return true;
    }
  }
  return false;
}

function titleEmbedsArtistAndTitle(holder: CompositionIdentity, target: CompositionIdentity): boolean {
  if (!holder.coreTitle || !target.coreTitle || !target.artists.length) return false;
  const holderLat = transliterateForMatch(holder.coreTitle);
  const targetTitleLat = transliterateForMatch(target.coreTitle);
  if (!holderLat.endsWith(` ${targetTitleLat}`)) return false;
  const prefix = holderLat.slice(0, holderLat.length - targetTitleLat.length).trim();
  return target.artists.some((art) => sameArtistName(prefix, art));
}

function identitiesMatch(a: CompositionIdentity, b: CompositionIdentity): boolean {
  // 1. Check swapped "Title - Artist" reupload layout against standard "Artist - Title"
  if (a.swappedCoreTitle && sameCoreTitle(a.swappedCoreTitle, b.coreTitle) && artistsOverlap(a.swappedArtists, b.artists)) {
    return true;
  }
  if (b.swappedCoreTitle && sameCoreTitle(b.swappedCoreTitle, a.coreTitle) && artistsOverlap(b.swappedArtists, a.artists)) {
    return true;
  }

  // 2. Check dashless reupload title: "The Weeknd Blinding Lights" vs ("The Weeknd", "Blinding Lights")
  if (titleEmbedsArtistAndTitle(a, b) || titleEmbedsArtistAndTitle(b, a)) {
    return true;
  }

  // 3. Base composition title MUST match strictly (never merge "Unforgiven" with "Unforgiven II" or "Amber" with "Amber Sky")
  if (!sameCoreTitle(a.coreTitle, b.coreTitle)) {
    return false;
  }

  // 4. Reliable artist match (same canonical artist, VEVO/Topic/Official stripped, Cyrillic<->Latin translit,
  //    or original artist explicitly attributed in title/collaboration metadata)
  if (artistsOverlap(a.artists, b.artists)) {
    return true;
  }

  // 5. One side is a generic/unknown/aggregator uploader channel (not another musician)
  if (a.isUploaderGeneric !== b.isUploaderGeneric) {
    return true;
  }

  // 6. Both sides have missing/generic artist: only collapse when title is not a generic filename ("Track 01")
  if (a.isUploaderGeneric && b.isUploaderGeneric) {
    return !GENERIC_FILENAME_RE.test(a.coreTitle);
  }

  // Distinct real artists sharing a song title (even with Slowed / Remix / Live tags)
  // must NOT be merged without reliable origin attribution.
  return false;
}

export function isSameComposition(a: TrackLike, b: TrackLike): boolean {
  if (!a || !b) return false;
  if (a.uid && b.uid && a.uid === b.uid) return true;
  if (a.source === 'radio' || b.source === 'radio') return false;
  return identitiesMatch(extractCompositionIdentity(a), extractCompositionIdentity(b));
}

export function buildCompositionSignature(artist: string, title: string): string {
  const id = extractCompositionIdentity({ artist, title });
  if (!id.coreTitle) return '';
  if (id.isUploaderGeneric && GENERIC_FILENAME_RE.test(id.coreTitle)) return '';
  const primaryArtist = id.artists[0] ? transliterateForMatch(id.artists[0]) : '';
  return `${primaryArtist}|${transliterateForMatch(id.coreTitle)}`;
}

/**
 * Builds an automatic playback queue from search results when the user selects a specific track:
 * - Preserves the exact selected track version and its ID at index 0.
 * - Removes duplicates, remasters, music videos, remixes, and reuploads of the selected composition
 *   and collapses duplicates among subsequent tracks so next items are distinct compositions.
 * - Keeps distinct songs even when they share a title (different artists) or similar artist names.
 * - Radio stations keep their existing list behavior untouched.
 */
export function buildSearchPlaybackQueue<T extends TrackLike>(
  searchResults: T[],
  selectedTrack: T,
): T[] {
  if (selectedTrack.source === 'radio') {
    return searchResults.length ? searchResults : [selectedTrack];
  }

  const selectedIdx = searchResults.findIndex((t) => t.uid === selectedTrack.uid);
  const orderedCandidates =
    selectedIdx >= 0
      ? [...searchResults.slice(selectedIdx + 1), ...searchResults.slice(0, selectedIdx)]
      : searchResults;

  const queue: T[] = [selectedTrack];
  const acceptedIdentities: CompositionIdentity[] = [extractCompositionIdentity(selectedTrack)];
  const seenUids = new Set<string>([selectedTrack.uid]);

  for (const cand of orderedCandidates) {
    if (!cand || seenUids.has(cand.uid)) continue;
    if (cand.source === 'radio') continue;
    const candIdentity = extractCompositionIdentity(cand);
    if (acceptedIdentities.some((existing) => identitiesMatch(existing, candIdentity))) {
      continue;
    }
    seenUids.add(cand.uid);
    acceptedIdentities.push(candIdentity);
    queue.push(cand);
  }

  return queue;
}

/**
 * Filters autoplay candidates against already-queued / previously-played tracks and against each other
 * so duplicates, remasters, videos, remixes, and reuploads cannot re-enter at the autoplay boundary.
 */
export function filterAutoplayTracksAgainstExisting<T extends TrackLike>(
  candidates: T[],
  existingTracks: TrackLike[],
  excludedUids: Set<string> = new Set(),
  excludedSignatures: Set<string> = new Set(),
): T[] {
  const seenUids = new Set<string>(excludedUids);
  const seenSigs = new Set<string>(excludedSignatures);
  const existingIdentities: CompositionIdentity[] = [];

  for (const ex of existingTracks) {
    if (!ex) continue;
    if (ex.uid) seenUids.add(ex.uid);
    if (ex.source === 'radio') continue;
    existingIdentities.push(extractCompositionIdentity(ex));
    const sig = buildCompositionSignature(ex.artist, ex.title);
    if (sig) seenSigs.add(sig);
  }

  const accepted: T[] = [];
  for (const cand of candidates) {
    if (!cand || cand.source === 'radio') continue;
    if (seenUids.has(cand.uid)) continue;

    const candIdentity = extractCompositionIdentity(cand);
    if (existingIdentities.some((existing) => identitiesMatch(existing, candIdentity))) {
      continue;
    }

    const sig = buildCompositionSignature(cand.artist, cand.title);
    if (sig && seenSigs.has(sig)) continue;

    seenUids.add(cand.uid);
    if (sig) seenSigs.add(sig);
    existingIdentities.push(candIdentity);
    accepted.push(cand);
  }

  return accepted;
}
