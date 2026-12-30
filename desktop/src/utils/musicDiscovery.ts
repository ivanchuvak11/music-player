import { searchSoundCloud, searchYouTube } from '../api/musicApi.ts';
import type { AppIconId } from '../components/AppIcons';
import type { UnifiedTrack } from '../types/music';
import {
  buildCompositionSignature,
  filterAutoplayTracksAgainstExisting,
  isSameComposition,
} from './playbackQueue.ts';

export interface CuratedPlaylistDef {
  id: string;
  title: string;
  description: string;
  iconId: AppIconId;
  gradient: [string, string];
  queries: string[];
  matchTokens: string[];
  maxDurationMs?: number;
  isUkrainian?: boolean;
}

export interface MusicGenreDef {
  id: string;
  name: string;
  iconId: AppIconId;
  gradient: [string, string];
  queries: string[];
  matchTokens: string[];
  maxDurationMs?: number;
  isUkrainian?: boolean;
}

export const DEFAULT_MAX_SONG_DURATION_MS = 9 * 60 * 1000;
const MIN_SONG_DURATION_MS = 45 * 1000;

export const CURATED_PLAYLISTS: CuratedPlaylistDef[] = [
  {
    id: 'curated_top_ua',
    title: 'Топ Чарти України',
    description: 'Найгарячіші новинки та улюблені хіти українського простору',
    iconId: 'ua_trident',
    gradient: ['#1E5AA8', '#D4A82A'],
    queries: [
      'українська поп пісня official audio',
      'Yaktak Klavdia Petrivna Parfeniuk Дорофєєва',
      'Артем Пивоваров Kalush Skofka пісня',
    ],
    matchTokens: [
      'україн', 'ua', 'yaktak', 'klavdia', 'parfeniuk', 'пивоваров',
      'kalush', 'skofka', 'дорофєєва', 'океан', 'бумбокс', 'kola', 'жадан',
    ],
    isUkrainian: true,
  },
  {
    id: 'curated_ua_rock_indie',
    title: 'Український Рок та Інді',
    description: 'Живі гітари, сильний вокал і легендарні українські гурти',
    iconId: 'ua_rock',
    gradient: ['#1B4D3E', '#2F8F77'],
    queries: [
      'Океан Ельзи Бумбокс Антитіла official',
      'The Hardkiss Жадан і Собаки Один в каное',
      'український рок інді пісня',
    ],
    matchTokens: [
      'океан', 'бумбокс', 'антитіла', 'hardkiss', 'жадан', 'каное',
      'україн', 'рок', 'rock', 'indie', 'без обмежень', 'скай', 'друга ріка',
    ],
    isUkrainian: true,
  },
  {
    id: 'curated_ua_rap',
    title: 'Український Реп & Хіп-Хоп',
    description: 'Сучасний український біт, флоу та вулична енергія',
    iconId: 'ua_rap',
    gradient: ['#3A3058', '#6B56A8'],
    queries: [
      'український реп Kalush Skofka alyona alyona',
      'Wellboy Krechet Golubenko реп',
      'укр реп хіп хоп трек',
    ],
    matchTokens: [
      'kalush', 'skofka', 'alyona', 'wellboy', 'krechet',
      'реп', 'rap', 'hip', 'hop', 'україн', 'укр',
    ],
    isUkrainian: true,
  },
  {
    id: 'curated_phonk',
    title: 'Phonk & Drift',
    description: 'Агресивний бас, cowbell і нічний дріфт',
    iconId: 'phonk',
    gradient: ['#6E1F2E', '#C43E32'],
    queries: [
      'phonk drift Kordhell DVRST',
      'brazilian phonk cowbell bass track',
      'aggressive phonk PlayaPhonk Pharmacist',
    ],
    matchTokens: [
      'phonk', 'drift', 'kordhell', 'dvrst', 'brazilian', 'funk',
      'playaphonk', 'pharmacist', 'cowbell', 'фонк', 'murder',
    ],
  },
  {
    id: 'curated_gym_power',
    title: 'Для тренувань / Gym Beast',
    description: 'Потужний біт, максимальна концентрація та мотивація',
    iconId: 'workout',
    gradient: ['#8A2C12', '#D46224'],
    queries: [
      'workout gym phonk hardstyle track',
      'gym motivation rap rock energy song',
      'high energy workout bass boosted track',
    ],
    matchTokens: [
      'workout', 'gym', 'hardstyle', 'phonk', 'motivation', 'bass',
      'beast', 'training', 'energy', 'zyzz', 'tevez',
    ],
  },
  {
    id: 'curated_chill_lofi',
    title: 'Chill & Lofi Beats',
    description: 'Затишний ритм для роботи, кодингу, читання та навчання',
    iconId: 'lofi',
    gradient: ['#4E2368', '#834EA6'],
    queries: [
      'lofi hip hop chill beat track',
      'chillhop jazzhop instrumental beat',
      'study lofi aesthetic track',
    ],
    matchTokens: ['lofi', 'lo-fi', 'chill', 'chillhop', 'beat', 'study', 'jazzhop', 'ambient'],
    maxDurationMs: 12 * 60 * 1000,
  },
  {
    id: 'curated_night_drive',
    title: 'Нічний Драйв & Synthwave',
    description: 'Неонова естетика, аналогові синтезатори та нічні дороги',
    iconId: 'synthwave',
    gradient: ['#154B6B', '#2F88B2'],
    queries: [
      'synthwave retrowave Kavinsky Carpenter Brut',
      'night drive electronic atmospheric track',
      'outrun darksynth track',
    ],
    matchTokens: [
      'synthwave', 'retrowave', 'outrun', 'darksynth', 'kavinsky',
      'carpenter', 'night', 'drive', 'cyberpunk', '80s',
    ],
  },
  {
    id: 'curated_rock_drive',
    title: 'Drive & Heavy Rock',
    description: 'Вибухова енергія, гітарні рифи та драйв для дороги',
    iconId: 'rock_metal',
    gradient: ['#7F2A17', '#C95A3A'],
    queries: [
      'Linkin Park Metallica Rammstein official',
      'alternative hard rock hits song',
      'Imagine Dragons Nirvana Foo Fighters song',
    ],
    matchTokens: [
      'rock', 'metal', 'linkin park', 'metallica', 'rammstein',
      'nirvana', 'foo fighters', 'imagine dragons', 'guitar', 'alternative',
    ],
  },
  {
    id: 'curated_gaming_hype',
    title: 'Для ігор / Gaming & Bass',
    description: 'Динамічні біти, DnB і бас для катків та геймінгу',
    iconId: 'gaming',
    gradient: ['#1A4D61', '#3B8CA0'],
    queries: [
      'gaming electronic dnb trap track',
      'NCS electronic hype bass song',
      'cyberpunk gaming phonk track',
    ],
    matchTokens: [
      'gaming', 'ncs', 'dnb', 'trap', 'bass', 'phonk',
      'cyberpunk', 'electronic', 'dubstep', 'hype',
    ],
  },
  {
    id: 'curated_acoustic_relax',
    title: 'Акустичний Затишок & Релакс',
    description: 'Тепле живе звучання гітари, фортепіано та спокійні мелодії',
    iconId: 'acoustic_relax',
    gradient: ['#3B2E2A', '#7E6458'],
    queries: [
      'acoustic guitar indie chill song',
      'calm ambient relaxing piano track',
      'soft acoustic ballad official',
    ],
    matchTokens: [
      'acoustic', 'guitar', 'ambient', 'piano', 'relax', 'calm',
      'chill', 'indie', 'soft',
    ],
    maxDurationMs: 12 * 60 * 1000,
  },
];

export const MUSIC_GENRES: MusicGenreDef[] = [
  {
    id: 'ua_music',
    name: 'Українська музика',
    iconId: 'ua_trident',
    gradient: ['#134A8E', '#C99E20'],
    queries: [
      'українські пісні official',
      'українська популярна пісня',
      'Океан Ельзи Пивоваров Yaktak',
    ],
    matchTokens: [
      'україн', 'ua', 'yaktak', 'klavdia', 'parfeniuk', 'пивоваров',
      'kalush', 'skofka', 'океан', 'бумбокс', 'дорофєєва', 'антитіла',
    ],
    isUkrainian: true,
  },
  {
    id: 'phonk',
    name: 'Фонк / Phonk',
    iconId: 'phonk',
    gradient: ['#661D2C', '#B83931'],
    queries: [
      'drift phonk track',
      'brazilian phonk Kordhell DVRST',
      'aggressive phonk bass',
    ],
    matchTokens: ['phonk', 'drift', 'kordhell', 'dvrst', 'brazilian', 'funk', 'cowbell', 'фонк'],
  },
  {
    id: 'workout',
    name: 'Тренування / Спорт',
    iconId: 'workout',
    gradient: ['#9B3B12', '#DC7422'],
    queries: [
      'gym workout motivation track',
      'hardstyle gym bass track',
      'workout rap energy song',
    ],
    matchTokens: ['workout', 'gym', 'hardstyle', 'motivation', 'bass', 'energy', 'training', 'phonk'],
  },
  {
    id: 'pop',
    name: 'Поп-хіти',
    iconId: 'pop_spark',
    gradient: ['#712382', '#C9447A'],
    queries: [
      'pop single official audio',
      'The Weeknd Dua Lipa Billie Eilish song',
      'global pop chart hits',
    ],
    matchTokens: ['pop', 'hits', 'weeknd', 'dua lipa', 'billie eilish', 'chart', 'official'],
  },
  {
    id: 'rock',
    name: 'Рок & Метал',
    iconId: 'rock_metal',
    gradient: ['#842913', '#C95E38'],
    queries: [
      'rock hits official music video',
      'hard rock alternative metal song',
      'Linkin Park Rammstein System of a Down',
    ],
    matchTokens: ['rock', 'metal', 'linkin park', 'rammstein', 'system of a down', 'guitar', 'alternative', 'рок'],
  },
  {
    id: 'hiphop',
    name: 'Хіп-хоп / Реп',
    iconId: 'hiphop_crown',
    gradient: ['#2A363F', '#4E6370'],
    queries: [
      'hip hop rap official song',
      'Travis Scott Kendrick Lamar Eminem track',
      'modern rap trap hits',
    ],
    matchTokens: ['hip', 'hop', 'rap', 'trap', 'travis', 'kendrick', 'eminem', 'реп'],
  },
  {
    id: 'edm',
    name: 'Електроніка / EDM',
    iconId: 'edm_wave',
    gradient: ['#12505B', '#288FA0'],
    queries: [
      'electronic house dance official track',
      'drum and bass techno rave track',
      'Calvin Harris David Guetta Martin Garrix',
    ],
    matchTokens: ['electronic', 'edm', 'house', 'dance', 'techno', 'dnb', 'rave', 'calvin harris', 'guetta', 'garrix'],
  },
  {
    id: 'lofi',
    name: 'Чіл & Лоу-фай',
    iconId: 'lofi',
    gradient: ['#441D73', '#7A42A8'],
    queries: [
      'lofi chill beats instrumental',
      'chillhop study beat',
      'ambient lofi track',
    ],
    matchTokens: ['lofi', 'lo-fi', 'chill', 'chillhop', 'beat', 'study', 'ambient'],
    maxDurationMs: 12 * 60 * 1000,
  },
  {
    id: 'jazz',
    name: 'Джаз & Блюз',
    iconId: 'jazz_sax',
    gradient: ['#3F2A22', '#7D5C4C'],
    queries: [
      'classic jazz saxophone track',
      'smooth jazz blues instrumental',
      'Miles Davis Frank Sinatra jazz',
    ],
    matchTokens: ['jazz', 'blues', 'sax', 'saxophone', 'miles davis', 'sinatra', 'smooth', 'swing'],
  },
  {
    id: 'relax',
    name: 'Релакс & Сон',
    iconId: 'acoustic_relax',
    gradient: ['#1D2763', '#3F52A3'],
    queries: [
      'relaxing ambient piano track',
      'deep sleep calm instrumental',
      'acoustic chill relaxing melody',
    ],
    matchTokens: ['relax', 'ambient', 'piano', 'sleep', 'calm', 'instrumental', 'acoustic', 'melody'],
    maxDurationMs: 12 * 60 * 1000,
  },
];

const NOISE_REGEX = /\s*[([{]?(?:official\s*(?:video|audio|music\s*video|clip)?|lyric\s*video|lyrics|hd|4k|hq|visualizer|remastered|extended|mix)[)\]}]?/gi;
const FEAT_REGEX = /\s*(?:feat\.|ft\.|featuring).*/gi;
const TOPIC_REGEX = /\s*-\s*Topic/gi;
const NON_ALNUM_UNICODE = /[^\p{L}\p{N}]+/gu;
const UA_CYRILLIC_RE = /[іїєґІЇЄҐ]/;
const JUNK_TITLE_RE =
  /(?:1\s*hour|2\s*hour|3\s*hour|\bhours\b|full\s*album|compilation|playlist|medley|podcast|tutorial|reaction|karaoke|8d\s*audio|24\/7|live\s*stream|nonstop|mix\s*20\d\d|мегамикс|сборник|збірка|плейліст|плейлист|реакц[а-яіїєґ]*|караоке|смотрит|розбір|разбор|інтерв['’]?ю|интервью|подкаст)/i;

export function extractCleanMetadata(track: Pick<UnifiedTrack, 'title' | 'artist'>): {
  artist: string;
  title: string;
} {
  let cleanTitle = (track.title || '')
    .replace(NOISE_REGEX, '')
    .replace(FEAT_REGEX, '')
    .trim();

  if (cleanTitle.includes(' - ')) {
    const parts = cleanTitle.split(' - ');
    if (parts.length >= 2 && parts[1].trim()) {
      cleanTitle = parts.slice(1).join(' - ').trim();
    }
  }

  let cleanArtist = (track.artist || '')
    .replace(TOPIC_REGEX, '')
    .replace(FEAT_REGEX, '')
    .replace(/^YouTube\s*-?\s*/i, '')
    .trim();

  if (!cleanArtist) cleanArtist = 'Music';
  if (!cleanTitle) cleanTitle = track.title || '';

  return { artist: cleanArtist, title: cleanTitle };
}

export function buildTitleKey(title: string): string {
  let clean = (title || '')
    .replace(NOISE_REGEX, '')
    .replace(FEAT_REGEX, '')
    .trim();

  if (clean.includes(' - ')) {
    const parts = clean.split(' - ');
    if (parts.length >= 2 && parts[1].trim()) {
      clean = parts.slice(1).join(' - ').trim();
    }
  }

  return clean.toLowerCase().replace(NON_ALNUM_UNICODE, ' ').trim();
}

export function buildTrackSignature(artist: string, title: string): string {
  const sig = buildCompositionSignature(artist, title);
  if (sig) return sig;
  const cleanTitleKey = buildTitleKey(title);
  if (!cleanTitleKey) return '';
  const cleanArtistKey = (artist || '')
    .replace(TOPIC_REGEX, '')
    .replace(FEAT_REGEX, '')
    .replace(/^YouTube\s*-?\s*/i, '')
    .toLowerCase()
    .replace(NON_ALNUM_UNICODE, ' ')
    .trim();
  return `${cleanArtistKey}|${cleanTitleKey}`;
}

export function isQualitySong(
  track: UnifiedTrack,
  maxDurationMs: number = DEFAULT_MAX_SONG_DURATION_MS,
): boolean {
  if (track.source === 'radio' || track.source === 'local') return true;
  if (track.source === 'youtube' && track.durationMs <= 0) return false;
  if (track.durationMs > 0 && track.durationMs < MIN_SONG_DURATION_MS) return false;
  if (track.durationMs > maxDurationMs) return false;
  if (JUNK_TITLE_RE.test(track.title || '')) return false;
  return true;
}

function scoreTrackForTokens(
  track: UnifiedTrack,
  matchTokens: string[],
  isUkrainian?: boolean,
): number {
  const hay = `${track.title} ${track.artist} ${track.genre || ''}`.toLowerCase();
  let score = 0;
  for (const rawTok of matchTokens) {
    const tok = rawTok.toLowerCase().trim();
    if (tok && hay.includes(tok)) {
      score += track.title.toLowerCase().includes(tok) ? 14 : 9;
    }
  }
  if (isUkrainian && UA_CYRILLIC_RE.test(`${track.title} ${track.artist}`)) {
    score += 22;
  }
  if (track.durationMs >= 90_000 && track.durationMs <= 6 * 60 * 1000) {
    score += 6;
  }
  if (/\b(official|audio|music video)\b/i.test(track.title)) {
    score += 4;
  }
  return score;
}

function deduplicateAndInterleave(
  ytList: UnifiedTrack[],
  scList: UnifiedTrack[],
  limit: number,
  excludedUids: Set<string> = new Set(),
  excludedSignatures: Set<string> = new Set(),
  existingTracks: UnifiedTrack[] = [],
): UnifiedTrack[] {
  const seenUids = new Set(excludedUids);
  const seenSigs = new Set(excludedSignatures);
  const accepted: UnifiedTrack[] = [...existingTracks];
  const out: UnifiedTrack[] = [];

  const tryAdd = (track: UnifiedTrack): boolean => {
    if (seenUids.has(track.uid)) return false;
    if (accepted.some((ex) => isSameComposition(ex, track))) return false;
    const sig = buildTrackSignature(track.artist, track.title);
    if (sig && seenSigs.has(sig)) return false;
    seenUids.add(track.uid);
    if (sig) seenSigs.add(sig);
    accepted.push(track);
    out.push(track);
    return true;
  };

  let yi = 0;
  let si = 0;
  while (out.length < limit && (yi < ytList.length || si < scList.length)) {
    while (yi < ytList.length) {
      const t = ytList[yi++];
      if (tryAdd(t)) break;
    }
    if (out.length >= limit) break;
    while (si < scList.length) {
      const t = scList[si++];
      if (tryAdd(t)) break;
    }
  }

  return out;
}

export async function loadCollectionTracks(
  queries: string[],
  matchTokens: string[],
  maxDurationMs: number = DEFAULT_MAX_SONG_DURATION_MS,
  targetCount = 32,
  isUkrainian = false,
): Promise<UnifiedTrack[]> {
  const tasks = queries.flatMap((q) => [
    searchYouTube(q, 14).then((tracks) => ({ source: 'yt' as const, tracks })),
    searchSoundCloud(q, 10).then((tracks) => ({ source: 'sc' as const, tracks })),
  ]);

  const settled = await Promise.allSettled(tasks);
  const ytPool: UnifiedTrack[] = [];
  const scPool: UnifiedTrack[] = [];

  for (const r of settled) {
    if (r.status !== 'fulfilled') continue;
    if (r.value.source === 'yt') ytPool.push(...r.value.tracks);
    else scPool.push(...r.value.tracks);
  }

  const qualityYt = ytPool.filter((t) => isQualitySong(t, maxDurationMs));
  const qualitySc = scPool.filter((t) => isQualitySong(t, maxDurationMs));

  const rankedYt = qualityYt
    .map((track) => ({ track, score: scoreTrackForTokens(track, matchTokens, isUkrainian) }))
    .sort((a, b) => b.score - a.score);
  const rankedSc = qualitySc
    .map((track) => ({ track, score: scoreTrackForTokens(track, matchTokens, isUkrainian) }))
    .sort((a, b) => b.score - a.score);

  const strictYt = matchTokens.length > 0 ? rankedYt.filter((x) => x.score >= 9).map((x) => x.track) : rankedYt.map((x) => x.track);
  const strictSc = matchTokens.length > 0 ? rankedSc.filter((x) => x.score >= 9).map((x) => x.track) : rankedSc.map((x) => x.track);

  let merged = deduplicateAndInterleave(strictYt, strictSc, targetCount);

  if (merged.length < 8) {
    const fallbackYt = rankedYt.map((x) => x.track);
    const fallbackSc = rankedSc.map((x) => x.track);
    merged = deduplicateAndInterleave(fallbackYt, fallbackSc, targetCount);
  }

  if (merged.length === 0) {
    merged = deduplicateAndInterleave(ytPool, scPool, targetCount);
  }

  return merged;
}

function detectVibeQuery(track: UnifiedTrack, cleanArtist: string, cleanTitle: string): string {
  const hay = `${track.title} ${track.artist} ${track.genre || ''}`.toLowerCase();
  if (UA_CYRILLIC_RE.test(`${track.title} ${track.artist}`)) {
    if (/(рок|rock|океан|бумбокс|антитіла|hardkiss|жадан)/i.test(hay)) {
      return 'український рок інді хіти';
    }
    if (/(реп|rap|kalush|skofka|alyona|hip.?hop)/i.test(hay)) {
      return 'український реп хіп хоп';
    }
    return 'українські хіти популярні пісні';
  }
  if (/(phonk|drift|cowbell|kordhell|dvrst|playaphonk|pharmacist|brazilian funk|фонк)/i.test(hay)) {
    return 'drift phonk aggressive bass track';
  }
  if (/(workout|gym|hardstyle|zyzz|beast mode|training)/i.test(hay)) {
    return 'workout gym motivation energy track';
  }
  if (/(lofi|lo-fi|chillhop|jazzhop|study beat)/i.test(hay)) {
    return 'lofi hip hop chill beat instrumental';
  }
  if (/(synthwave|retrowave|outrun|darksynth|cyberpunk|kavinsky)/i.test(hay)) {
    return 'synthwave retrowave night drive track';
  }
  if (/(metal|rock|nirvana|metallica|rammstein|linkin park|guitar)/i.test(hay)) {
    return 'alternative hard rock hits official';
  }
  if (/(jazz|blues|sax|saxophone|sinatra)/i.test(hay)) {
    return 'classic smooth jazz track';
  }
  if (/(ambient|relax|sleep|meditation|piano)/i.test(hay)) {
    return 'calm ambient relaxing piano track';
  }
  if (/(rap|hip.?hop|trap|eminem|kendrick|travis)/i.test(hay)) {
    return 'modern hip hop rap hits official';
  }
  if (cleanArtist && cleanArtist !== 'Music' && cleanArtist.length >= 2) {
    return `${cleanArtist} similar artists songs`;
  }
  return `${cleanTitle || 'popular'} music official`;
}

export function filterSimilarAndAutoplayCandidates(
  ytCandidates: UnifiedTrack[],
  scCandidates: UnifiedTrack[],
  seedTrack: UnifiedTrack,
  excludedUids: Set<string> = new Set(),
  excludedSignatures: Set<string> = new Set(),
  limit = 20,
  existingTracks: UnifiedTrack[] = [],
): UnifiedTrack[] {
  const allExcludedUids = new Set(excludedUids);
  allExcludedUids.add(seedTrack.uid);

  const allExcludedSigs = new Set(excludedSignatures);
  const seedSig = buildTrackSignature(seedTrack.artist, seedTrack.title);
  if (seedSig) allExcludedSigs.add(seedSig);

  const allExisting: UnifiedTrack[] = [seedTrack, ...existingTracks];

  // Filter each source pool with strict composition deduplication, then interleave
  const rawMerged = deduplicateAndInterleave(
    ytCandidates,
    scCandidates,
    limit * 2,
    allExcludedUids,
    allExcludedSigs,
    allExisting,
  );

  // Final safety pass ensuring no duplicates across boundary
  const cleanMerged = filterAutoplayTracksAgainstExisting(
    rawMerged,
    allExisting,
    allExcludedUids,
    allExcludedSigs,
  );

  const { artist: cleanArtist } = extractCleanMetadata(seedTrack);
  const seedArtistKey = cleanArtist.toLowerCase();
  const perArtistCount = new Map<string, number>();
  const diverse: UnifiedTrack[] = [];
  const overflow: UnifiedTrack[] = [];

  for (const t of cleanMerged) {
    const aKey = extractCleanMetadata(t).artist.toLowerCase();
    const count = perArtistCount.get(aKey) || 0;
    const cap = aKey === seedArtistKey ? 2 : 3;
    if (count < cap) {
      perArtistCount.set(aKey, count + 1);
      diverse.push(t);
    } else {
      overflow.push(t);
    }
    if (diverse.length >= limit) break;
  }

  for (const t of overflow) {
    if (diverse.length >= limit) break;
    diverse.push(t);
  }

  return diverse.slice(0, limit);
}

export async function fetchSimilarAndAutoplayTracks(
  seedTrack: UnifiedTrack,
  excludedUids: Set<string> = new Set(),
  excludedSignatures: Set<string> = new Set(),
  limit = 20,
  existingTracks: UnifiedTrack[] = [],
): Promise<UnifiedTrack[]> {
  const { artist: cleanArtist, title: cleanTitle } = extractCleanMetadata(seedTrack);
  const combinedQuery = `${cleanArtist} ${cleanTitle}`.trim() || seedTrack.title || 'popular music';
  const isGenericArtist =
    !cleanArtist ||
    cleanArtist.toLowerCase() === 'music' ||
    cleanArtist.toLowerCase() === 'youtube' ||
    cleanArtist.toLowerCase() === 'soundcloud';
  const vibeQuery = detectVibeQuery(seedTrack, cleanArtist, cleanTitle);

  const artistOrVibeQuery = isGenericArtist ? vibeQuery : `${cleanArtist} top songs`;

  const [yt1, yt2, sc1, ytVibe] = await Promise.allSettled([
    searchYouTube(combinedQuery, 16),
    searchYouTube(artistOrVibeQuery, 14),
    searchSoundCloud(isGenericArtist ? cleanTitle || vibeQuery : cleanArtist, 14),
    searchYouTube(vibeQuery, 14),
  ]);

  const ytPool: UnifiedTrack[] = [
    ...(yt1.status === 'fulfilled' ? yt1.value : []),
    ...(yt2.status === 'fulfilled' ? yt2.value : []),
    ...(ytVibe.status === 'fulfilled' ? ytVibe.value : []),
  ].filter((t) => isQualitySong(t));

  const scPool: UnifiedTrack[] = (sc1.status === 'fulfilled' ? sc1.value : []).filter((t) =>
    isQualitySong(t),
  );

  return filterSimilarAndAutoplayCandidates(
    ytPool,
    scPool,
    seedTrack,
    excludedUids,
    excludedSignatures,
    limit,
    existingTracks,
  );
}
