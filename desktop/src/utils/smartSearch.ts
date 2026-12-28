import type { UnifiedTrack } from '../types/music';

export interface SearchIntent {
  rawQuery: string;
  ytQuery: string;
  scQuery: string;
  audiusQuery: string;
  radioQuery: string;
  radioCountry?: string;
  matchTokens: string[];
  scriptRegex?: RegExp;
  wantsMixOrLong: boolean;
  label?: string;
}

interface IntentRule {
  /** Matched ONLY against filler-stripped core query using anchored patterns (^...$). */
  test: RegExp;
  ytQuery: string;
  scQuery: string;
  audiusQuery: string;
  radioQuery: string;
  radioCountry?: string;
  matchTokens: string[];
  scriptRegex?: RegExp;
  label: string;
}

const CJK_RE = /[\u3040-\u30ff\u3400-\u4dbf\u4e00-\u9faf]/;
const HANGUL_RE = /[\uac00-\ud7af\u1100-\u11ff]/;
const CYRILLIC_RE = /[\u0400-\u04ff]/;

// Unicode-safe boundaries (JS \b does not treat Cyrillic letters as word characters)
const MIX_INTENT_RE =
  /(?:^|[\s,.;:!?()[\]-])(mix|мікс|микс|playlist|плейліст|плейлист|hour|hours|годин|година|години|час|часа|set|сет|ambient|ембієнт|relax|релакс|медитац[а-яіїєґ]*|meditat[a-z]*|сон|sleep|study|для\s+сну|для\s+навчання|24\/7|live|ефір|эфир|zen|дзен|compilation|збірка|сборник)(?:$|[\s,.;:!?()[\]-])/i;

const JUNK_LONG_TITLE_RE =
  /(1\s*hour|2\s*hour|3\s*hour|hours|playlist|плейліст|плейлист|full\s*album|medley|メドレー|ランキング|メドレ|deep\s*meditation|for\s*sleep|stress\s*relief|24\/7|study\s*music)/i;

const FILLER_WORDS = new Set([
  'музика', 'музыка', 'музику', 'музыку', 'музики', 'музыки',
  'пісня', 'пісні', 'пісень', 'песня', 'песни', 'песен',
  'трек', 'треки', 'треків', 'треков',
  'хіт', 'хіти', 'хітів', 'хит', 'хиты', 'хитов',
  'топ', 'кращі', 'найкращі', 'лучшие', 'нові', 'новинки', 'популярні', 'популярна', 'популярная',
  'music', 'song', 'songs', 'track', 'tracks', 'hits', 'hit', 'top', 'best', 'new',
  'mix', 'мікс', 'микс', 'playlist', 'плейліст', 'плейлист', 'radio', 'радіо', 'радио',
]);

function stripGenericFillers(raw: string): string {
  const words = raw
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s-]/gu, ' ')
    .split(/\s+/)
    .map((w) => w.trim())
    .filter((w) => w.length > 0 && !FILLER_WORDS.has(w));
  return words.join(' ').trim();
}

const INTENT_RULES: IntentRule[] = [
  // Compound regional genres first (more specific than bare region rules)
  {
    test: /^(?:японськ[а-яіїєґ]*\s+(?:рок|rock)|японск[а-я]*\s+(?:рок|rock)|japanese\s+rock|j-?rock)$/i,
    ytQuery: 'j-rock official music video',
    scQuery: 'japanese rock',
    audiusQuery: 'japanese rock',
    radioQuery: 'japan rock',
    radioCountry: 'JP',
    matchTokens: ['jrock', 'j-rock', 'japanese', 'japan', 'rock', 'япон', 'рок', 'one ok rock', 'radwimps', 'babymetal', 'king gnu'],
    scriptRegex: CJK_RE,
    label: 'Японський рок (J-Rock)',
  },
  {
    test: /^(?:японськ[а-яіїєґ]*\s+(?:реп|rap|хіп-?хоп|hip-?hop)|японск[а-я]*\s+(?:рэп|rap|хип-?хоп|hip-?hop)|japanese\s+(?:rap|hip-?hop)|j-?hip-?hop)$/i,
    ytQuery: 'japanese hip hop rap official',
    scQuery: 'japanese rap',
    audiusQuery: 'japanese rap',
    radioQuery: 'japan',
    radioCountry: 'JP',
    matchTokens: ['japanese', 'japan', 'rap', 'hip', 'hop', 'tokyo', 'япон', 'реп', 'рэп', 'kohh', 'nujabes'],
    scriptRegex: CJK_RE,
    label: 'Японський реп',
  },
  {
    test: /^(?:українськ[а-яіїєґ]*\s+(?:рок|rock)|украинск[а-я]*\s+(?:рок|rock)|ukrainian\s+rock)$/i,
    ytQuery: 'український рок official',
    scQuery: 'український рок',
    audiusQuery: 'ukraine rock',
    radioQuery: 'ukraine',
    radioCountry: 'UA',
    matchTokens: ['україн', 'украин', 'ukraine', 'ukrainian', 'рок', 'rock', 'океан ельзи', 'бумбокс', 'хардкіс', 'антитіла', 'жадан'],
    scriptRegex: /[іїєґІЇЄҐ]/,
    label: 'Український рок',
  },
  {
    test: /^(?:українськ[а-яіїєґ]*\s+(?:реп|rap|хіп-?хоп|hip-?hop)|украинск[а-я]*\s+(?:рэп|rap|хип-?хоп|hip-?hop)|ukrainian\s+(?:rap|hip-?hop))$/i,
    ytQuery: 'український реп official',
    scQuery: 'український реп',
    audiusQuery: 'ukraine rap',
    radioQuery: 'ukraine',
    radioCountry: 'UA',
    matchTokens: ['україн', 'украин', 'ukraine', 'ukrainian', 'реп', 'рэп', 'rap', 'kalush', 'skofka', 'alyona'],
    scriptRegex: /[іїєґІЇЄҐ]/,
    label: 'Український реп',
  },

  // Anchored regional & genre intents — never hijack specific song/artist searches!
  {
    test: /^(?:японськ[а-яіїєґ]*|японск[а-я]*|японці|japan|japanese|j-?pop|japanese\s+pop|японськ[а-яіїєґ]*\s+поп|邦楽)$/i,
    ytQuery: 'jpop official music video',
    scQuery: 'japanese jpop',
    audiusQuery: 'japanese',
    radioQuery: 'japan',
    radioCountry: 'JP',
    matchTokens: ['japan', 'japanese', 'jpop', 'j-pop', 'tokyo', 'kyoto', 'osaka', 'anime', 'jp', 'япон', 'yoasobi', 'ado', 'kenshi', 'yonezu', 'imase', 'city pop', 'shibuya', 'koto', 'nihon'],
    scriptRegex: CJK_RE,
    label: 'Японська музика (J-Pop)',
  },
  {
    test: /^(?:корейськ[а-яіїєґ]*|корейск[а-я]*|korea|korean|k-?pop|korean\s+pop|한국)$/i,
    ytQuery: 'kpop official music video',
    scQuery: 'korean kpop',
    audiusQuery: 'kpop',
    radioQuery: 'kpop',
    radioCountry: 'KR',
    matchTokens: ['korea', 'korean', 'kpop', 'k-pop', 'seoul', 'bts', 'blackpink', 'newjeans', 'stray kids', 'twice', 'ive', 'lesserafim', 'aespa', 'корей'],
    scriptRegex: HANGUL_RE,
    label: 'Корейська музика (K-Pop)',
  },
  {
    test: /^(?:аніме|аниме|anime|аніме\s*(?:ost|ост|опенінг[а-яіїєґ]*|опенинг[а-я]*|opening|ending)?|anime\s*(?:ost|opening|ending|op|ed)?)$/i,
    ytQuery: 'anime opening official song',
    scQuery: 'anime ost opening',
    audiusQuery: 'anime',
    radioQuery: 'anime',
    matchTokens: ['anime', 'ost', 'opening', 'ending', 'op', 'ed', 'аніме', 'аниме', 'naruto', 'attack on titan', 'jujutsu', 'demon slayer', 'jojo', 'chainsaw', 'yoasobi', 'lisa', 'ado', 'eve'],
    scriptRegex: CJK_RE,
    label: 'Аніме OST',
  },
  {
    test: /^(?:українськ[а-яіїєґ]*|украинск[а-я]*|ukraine|ukrainian|укр|укр\s*поп|українськ[а-яіїєґ]*\s+поп)$/i,
    ytQuery: 'українські пісні official',
    scQuery: 'українські пісні',
    audiusQuery: 'ukraine',
    radioQuery: 'ukraine',
    radioCountry: 'UA',
    matchTokens: ['україн', 'украин', 'ukraine', 'ukrainian', 'ua', 'київ', 'львів', 'kalush', 'океан ельзи', 'артем пивоваров', 'skofka', 'parfeniuk', 'yaktak', 'klavdia', 'жадан', 'бумбокс', 'дорофєєва', 'monatik'],
    scriptRegex: /[іїєґІЇЄҐ]/,
    label: 'Українська музика',
  },
  {
    test: /^(?:французьк[а-яіїєґ]*|французск[а-я]*|french|chanson)$/i,
    ytQuery: 'french pop song official',
    scQuery: 'french pop',
    audiusQuery: 'french',
    radioQuery: 'france',
    radioCountry: 'FR',
    matchTokens: ['french', 'france', 'paris', 'chanson', 'stromae', 'indila', 'zaz', 'angele', 'франц'],
    label: 'Французька музика',
  },
  {
    test: /^(?:німецьк[а-яіїєґ]*|немецк[а-я]*|german|deutsch)$/i,
    ytQuery: 'german song official music video',
    scQuery: 'german pop',
    audiusQuery: 'german',
    radioQuery: 'germany',
    radioCountry: 'DE',
    matchTokens: ['german', 'deutsch', 'berlin', 'rammstein', 'німец', 'немец'],
    label: 'Німецька музика',
  },
  {
    test: /^(?:польськ[а-яіїєґ]*|польск[а-я]*|polish|polsk[a-z]*)$/i,
    ytQuery: 'polish song official music video',
    scQuery: 'polish music',
    audiusQuery: 'polish',
    radioQuery: 'poland',
    radioCountry: 'PL',
    matchTokens: ['polish', 'polsk', 'poland', 'warsaw', 'sanah', 'поль'],
    label: 'Польська музика',
  },
  {
    test: /^(?:іспанськ[а-яіїєґ]*|испанск[а-я]*|spanish|latin|reggaeton)$/i,
    ytQuery: 'spanish pop song official',
    scQuery: 'latin spanish music',
    audiusQuery: 'latin',
    radioQuery: 'spain',
    radioCountry: 'ES',
    matchTokens: ['spanish', 'latin', 'reggaeton', 'spain', 'іспан', 'испан'],
    label: 'Іспанська музика',
  },
  {
    test: /^(?:італійськ[а-яіїєґ]*|итальянск[а-я]*|italian|italiano)$/i,
    ytQuery: 'italian pop song official',
    scQuery: 'italian music',
    audiusQuery: 'italian',
    radioQuery: 'italy',
    radioCountry: 'IT',
    matchTokens: ['italian', 'italy', 'italiano', 'maneskin', 'італ', 'итал'],
    label: 'Італійська музика',
  },
  {
    test: /^(?:фонк|phonk|дріфт\s*фонк|дрифт\s*фонк|drift\s*phonk)$/i,
    ytQuery: 'phonk drift song',
    scQuery: 'phonk drift',
    audiusQuery: 'phonk',
    radioQuery: 'phonk',
    matchTokens: ['phonk', 'drift', 'brazil', 'funk', 'cowbell', 'фонк', 'kordhell', 'dvrst'],
    label: 'Phonk',
  },
  {
    test: /^(?:лоу-?фай|лофі|лофи|lo-?fi|lofi\s*beats)$/i,
    ytQuery: 'lofi hip hop beat',
    scQuery: 'lofi beats',
    audiusQuery: 'lofi',
    radioQuery: 'lofi',
    matchTokens: ['lofi', 'lo-fi', 'chillhop', 'beat', 'study', 'лоу', 'лоф'],
    label: 'Lofi',
  },
  {
    test: /^(?:джаз|jazz)$/i,
    ytQuery: 'jazz music classic',
    scQuery: 'jazz instrumental',
    audiusQuery: 'jazz',
    radioQuery: 'jazz',
    matchTokens: ['jazz', 'swing', 'bebop', 'sax', 'saxophone', 'джаз'],
    label: 'Jazz',
  },
  {
    test: /^(?:сінтвейв|синтвейв|ретровейв|synthwave|retrowave)$/i,
    ytQuery: 'synthwave retrowave track',
    scQuery: 'synthwave retrowave',
    audiusQuery: 'synthwave',
    radioQuery: 'synthwave',
    matchTokens: ['synthwave', 'retrowave', 'outrun', 'cyberpunk', '80s', 'сінт', 'синт'],
    label: 'Synthwave',
  },
  {
    test: /^(?:техно|techno)$/i,
    ytQuery: 'techno track official',
    scQuery: 'techno',
    audiusQuery: 'techno',
    radioQuery: 'techno',
    matchTokens: ['techno', 'rave', 'acid', 'техно'],
    label: 'Techno',
  },
  {
    test: /^(?:класик[а-яіїєґ]*|классик[а-я]*|classical)$/i,
    ytQuery: 'classical music masterpiece',
    scQuery: 'classical piano',
    audiusQuery: 'classical',
    radioQuery: 'classical',
    matchTokens: ['classical', 'symphony', 'piano', 'violin', 'mozart', 'beethoven', 'chopin', 'vivaldi', 'bach', 'клас'],
    label: 'Класика',
  },
  {
    test: /^(?:рок|rock|гранж|панк)$/i,
    ytQuery: 'rock song official music video',
    scQuery: 'rock music',
    audiusQuery: 'rock',
    radioQuery: 'rock',
    matchTokens: ['rock', 'alt', 'grunge', 'punk', 'guitar', 'рок'],
    label: 'Rock',
  },
  {
    test: /^(?:метал|metal|хеві\s*метал|хэви\s*метал|heavy\s*metal)$/i,
    ytQuery: 'metal song official music video',
    scQuery: 'heavy metal',
    audiusQuery: 'metal',
    radioQuery: 'metal',
    matchTokens: ['metal', 'heavy', 'doom', 'thrash', 'metalcore', 'метал'],
    label: 'Metal',
  },
  {
    test: /^(?:реп|рэп|rap|хіп-?хоп|хип-?хоп|hip-?hop)$/i,
    ytQuery: 'hip hop rap official song',
    scQuery: 'hip hop rap',
    audiusQuery: 'hip hop',
    radioQuery: 'hiphop',
    matchTokens: ['rap', 'hip', 'hop', 'trap', 'реп', 'рэп'],
    label: 'Hip-Hop / Rap',
  },
  {
    test: /^(?:електронн[а-яіїєґ]*|электронн[а-я]*|edm|electronic|house|хаус)$/i,
    ytQuery: 'electronic dance song official',
    scQuery: 'electronic house',
    audiusQuery: 'electronic',
    radioQuery: 'electronic',
    matchTokens: ['electronic', 'edm', 'house', 'dance', 'dubstep', 'trance', 'dnb', 'drum', 'bass', 'електрон'],
    label: 'Electronic',
  },
  {
    test: /^(?:для\s+кс|для\s+ігор|для\s+игр|геймінг|gaming|cs2|csgo)$/i,
    ytQuery: 'gaming phonk hype music',
    scQuery: 'gaming phonk electronic',
    audiusQuery: 'gaming',
    radioQuery: 'electronic',
    matchTokens: ['phonk', 'gaming', 'hype', 'bass', 'electronic', 'trap', 'cs2', 'fragmovie'],
    label: 'Для ігор / CS2',
  },
  {
    test: /^(?:90-?х|90s|девяност[а-яіїєґ]*)$/i,
    ytQuery: '90s hits official music video',
    scQuery: '90s hits',
    audiusQuery: '90s',
    radioQuery: '90s',
    matchTokens: ['90s', '90', '199', 'retro', 'classic'],
    label: 'Хіти 90-х',
  },
  {
    test: /^(?:80-?х|80s|вісімдесят[а-яіїєґ]*|восьмидесят[а-я]*)$/i,
    ytQuery: '80s hits official music video',
    scQuery: '80s hits',
    audiusQuery: '80s',
    radioQuery: '80s',
    matchTokens: ['80s', '80', '198', 'retro', 'disco', 'synth'],
    label: 'Хіти 80-х',
  },
  {
    test: /^(?:2000-?х|2000s|нульов[а-яіїєґ]*|нулев[а-я]*)$/i,
    ytQuery: '2000s hits official music video',
    scQuery: '2000s hits',
    audiusQuery: '2000s',
    radioQuery: '2000s',
    matchTokens: ['2000s', '200', 'throwback', 'nostalgia'],
    label: 'Хіти 2000-х',
  },
];

const EN_TO_UA_MAP: Record<string, string> = {
  q: 'й', w: 'ц', e: 'у', r: 'к', t: 'е', y: 'н', u: 'г', i: 'ш', o: 'щ', p: 'з', '[': 'х', ']': 'ї',
  a: 'ф', s: 'і', d: 'в', f: 'а', g: 'п', h: 'р', j: 'о', k: 'л', l: 'д', ';': 'ж', "'": 'є',
  z: 'я', x: 'ч', c: 'с', v: 'м', b: 'и', n: 'т', m: 'ь', ',': 'б', '.': 'ю', '`': 'ґ',
  Q: 'Й', W: 'Ц', E: 'У', R: 'К', T: 'Е', Y: 'Н', U: 'Г', I: 'Ш', O: 'Щ', P: 'З', '{': 'Х', '}': 'Ї',
  A: 'Ф', S: 'І', D: 'В', F: 'А', G: 'П', H: 'Р', J: 'О', K: 'Л', L: 'Д', ':': 'Ж', '"': 'Є',
  Z: 'Я', X: 'Ч', C: 'С', V: 'М', B: 'И', N: 'Т', M: 'Ь', '<': 'Б', '>': 'Ю', '~': 'Ґ',
};

export function convertEnToUaLayout(input: string): string {
  let out = '';
  for (const ch of input) {
    out += EN_TO_UA_MAP[ch] ?? ch;
  }
  return out;
}

const UA_COMMON_WORDS_RE =
  /(япон|укра|пісн|музик|радіо|трек|фонк|джаз|рок|реп|хіт|аніме|корей|класи|поп|метал|ніч|любов|серц|калуш|океан|мікс|плей|для|ігор|світ)/i;

export function suggestLayoutFix(raw: string): string | null {
  const trimmed = raw.trim();
  if (trimmed.length < 3) return null;
  if (CYRILLIC_RE.test(trimmed) || CJK_RE.test(trimmed) || HANGUL_RE.test(trimmed)) return null;
  if (!/[a-z[\];',.`]/i.test(trimmed)) return null;

  const converted = convertEnToUaLayout(trimmed);
  if (converted === trimmed) return null;

  if (UA_COMMON_WORDS_RE.test(converted)) return converted;

  const words = trimmed.split(/\s+/).filter((w) => w.length >= 3);
  const enVowelCount = (trimmed.match(/[aeiouy]/gi) || []).length;
  const letterCount = (trimmed.match(/[a-z]/gi) || []).length;
  const hasInternalPunct = /[a-z][[\];',.][a-z]/i.test(trimmed);
  const uaVowelCount = (converted.match(/[аеєиіїоуюя]/gi) || []).length;

  if (
    words.length >= 1 &&
    letterCount >= 4 &&
    (hasInternalPunct || (enVowelCount / letterCount < 0.22 && uaVowelCount / Math.max(1, converted.replace(/\s+/g, '').length) >= 0.28))
  ) {
    return converted;
  }

  return null;
}

function tokenize(text: string): string[] {
  return text
    .toLowerCase()
    .split(/[^a-z0-9\u0400-\u04ff\u3040-\u30ff\u4e00-\u9faf\uac00-\ud7af-]+/i)
    .map((t) => t.trim())
    .filter((t) => t.length >= 2);
}

const CYR_TO_LAT_MAP: Record<string, string> = {
  а: 'a', б: 'b', в: 'v', г: 'h', ґ: 'g', д: 'd', е: 'e', є: 'ye', ж: 'zh', з: 'z',
  и: 'y', і: 'i', ї: 'yi', й: 'y', к: 'k', л: 'l', м: 'm', н: 'n', о: 'o', п: 'p',
  р: 'r', с: 's', т: 't', у: 'u', ф: 'f', х: 'kh', ц: 'ts', ч: 'ch', ш: 'sh', щ: 'shch',
  ю: 'yu', я: 'ya', ы: 'y', э: 'e', ё: 'yo', ь: '', ъ: '', "'": '',
};

export function transliterateCyrillicToLatin(text: string): string {
  let out = '';
  for (const ch of text.toLowerCase()) {
    out += ch in CYR_TO_LAT_MAP ? CYR_TO_LAT_MAP[ch] : ch;
  }
  return out;
}

export function buildSearchIntent(raw: string): SearchIntent {
  const trimmed = raw.trim();
  const wantsMixOrLong = MIX_INTENT_RE.test(trimmed);
  const core = stripGenericFillers(trimmed);
  const baseTokens = tokenize(core || trimmed).filter((t) => !FILLER_WORDS.has(t));

  if (core) {
    for (const rule of INTENT_RULES) {
      if (rule.test.test(core)) {
        const ytExtra = wantsMixOrLong ? ' mix playlist' : '';
        return {
          rawQuery: trimmed,
          ytQuery: `${rule.ytQuery}${ytExtra}`,
          scQuery: rule.scQuery,
          audiusQuery: rule.audiusQuery,
          radioQuery: rule.radioQuery,
          radioCountry: rule.radioCountry,
          matchTokens: Array.from(new Set([...rule.matchTokens, ...baseTokens])),
          scriptRegex: rule.scriptRegex,
          wantsMixOrLong,
          label: rule.label,
        };
      }
    }
  }

  const tokens = baseTokens.length ? baseTokens : tokenize(trimmed);
  const matchTokens = new Set<string>(tokens);
  if (CYRILLIC_RE.test(trimmed)) {
    for (const tok of transliterateCyrillicToLatin(core || trimmed).split(/[^a-z0-9-]+/)) {
      if (tok.length >= 3) matchTokens.add(tok);
    }
  }

  return {
    rawQuery: trimmed,
    ytQuery: trimmed,
    scQuery: trimmed,
    audiusQuery: trimmed,
    radioQuery: trimmed,
    matchTokens: Array.from(matchTokens),
    wantsMixOrLong,
  };
}

function normalizeDedupKey(track: UnifiedTrack): string {
  return track.title
    .toLowerCase()
    .replace(/\([^)]*(official|video|audio|lyrics|mv|hd|4k|clip|live)[^)]*\)/gi, '')
    .replace(/\[[^\]]*\]/g, '')
    .replace(/[^a-z0-9\u0400-\u04ff\u3040-\u30ff\u4e00-\u9faf\uac00-\ud7af]/gi, '')
    .slice(0, 36);
}

export function scoreTrack(track: UnifiedTrack, intent: SearchIntent): number {
  const hay = `${track.title} ${track.artist} ${track.genre || ''} ${track.country || ''}`.toLowerCase();
  const titleLower = track.title.toLowerCase();
  let score = 0;

  if (intent.scriptRegex && intent.scriptRegex.test(`${track.title} ${track.artist}`)) {
    score += 45;
  }

  if (intent.rawQuery.length >= 3 && hay.includes(intent.rawQuery.toLowerCase())) {
    score += 48;
  }

  let hits = 0;
  for (const tok of intent.matchTokens) {
    if (tok.length >= 2 && hay.includes(tok)) {
      hits++;
      score += titleLower.includes(tok) ? 16 : 9;
    }
  }

  // Hard-reject zero-hit junk on broad smart-intent categories, or non-Cyrillic exact searches.
  // Never wipe out phonetic Cyrillic queries (e.g. "рамштайн" -> "Rammstein", "білі айліш" -> "Billie Eilish").
  if (intent.label) {
    if (intent.matchTokens.length > 0 && hits === 0 && !(intent.scriptRegex && intent.scriptRegex.test(`${track.title} ${track.artist}`))) {
      return -100;
    }
  } else if (intent.matchTokens.length > 0 && hits === 0 && !CYRILLIC_RE.test(intent.rawQuery)) {
    return -100;
  }

  if (/\b(official|mv|music video|audio|lyrics|single)\b/i.test(track.title)) {
    score += 12;
  }

  if (track.source !== 'radio') {
    const durMin = track.durationMs / 60000;
    if (track.durationMs <= 0) {
      score += intent.wantsMixOrLong ? 0 : -45;
    } else if (durMin >= 1.5 && durMin <= 7.5) {
      score += 18;
    } else if (durMin > 7.5 && durMin <= 15) {
      score += 4;
    } else if (durMin > 15) {
      score += intent.wantsMixOrLong ? 12 : -60;
    } else if (durMin < 0.75) {
      score -= 18;
    }
  } else {
    if (intent.radioCountry && (track.country || '').toLowerCase().includes(intent.radioQuery.toLowerCase())) {
      score += 20;
    }
    score += 10;
  }

  if (!intent.wantsMixOrLong && JUNK_LONG_TITLE_RE.test(track.title)) {
    score -= 40;
  }

  return score;
}

export function rankAndFilterTracks(
  tracks: UnifiedTrack[],
  intent: SearchIntent,
  songsOnly: boolean,
): Array<{ track: UnifiedTrack; score: number }> {
  const scored: Array<{ track: UnifiedTrack; score: number }> = [];
  for (const track of tracks) {
    const score = scoreTrack(track, intent);
    if (score <= -50) continue;
    if (songsOnly && !intent.wantsMixOrLong && track.source !== 'radio') {
      const durMin = track.durationMs / 60000;
      if (track.durationMs > 15 * 60 * 1000) continue;
      if (track.source === 'youtube' && track.durationMs <= 0) continue;
      if (durMin > 10 && JUNK_LONG_TITLE_RE.test(track.title)) continue;
    }
    scored.push({ track, score });
  }

  // Fallback: if strict songsOnly filtered out everything, keep non-junk tracks sorted by score
  if (scored.length === 0 && tracks.length > 0 && songsOnly) {
    return rankAndFilterTracks(tracks, intent, false);
  }

  // Fallback for direct (non-intent) queries: never drop every upstream result returned by YT/SC
  if (scored.length === 0 && tracks.length > 0 && !intent.label) {
    const loose = tracks
      .filter((t) => !(songsOnly && !intent.wantsMixOrLong && t.source !== 'radio' && t.durationMs > 15 * 60 * 1000))
      .map((track) => ({ track, score: Math.max(-40, scoreTrack(track, intent)) }));
    loose.sort((a, b) => b.score - a.score);
    return loose;
  }

  scored.sort((a, b) => b.score - a.score);
  return scored;
}

export function mergeRankedGroups(
  groups: Array<Array<{ track: UnifiedTrack; score: number }>>,
  limit = 24,
): UnifiedTrack[] {
  const buckets = groups.map((g) => [...g]).filter((g) => g.length > 0);
  const out: UnifiedTrack[] = [];
  const seenUid = new Set<string>();
  const seenTitle = new Set<string>();

  let round = 0;
  while (out.length < limit && buckets.some((b) => round < b.length)) {
    const candidates: Array<{ track: UnifiedTrack; score: number }> = [];
    for (const b of buckets) {
      if (round < b.length) candidates.push(b[round]);
    }
    candidates.sort((a, b) => b.score - a.score);
    for (const c of candidates) {
      if (seenUid.has(c.track.uid)) continue;
      const key = normalizeDedupKey(c.track);
      if (key.length >= 6 && seenTitle.has(key)) continue;
      seenUid.add(c.track.uid);
      if (key.length >= 6) seenTitle.add(key);
      out.push(c.track);
      if (out.length >= limit) break;
    }
    round++;
  }
  return out;
}
