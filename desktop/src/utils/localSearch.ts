import type { UnifiedTrack } from '../types/music';
import {
  convertEnToUaLayout,
  convertUaToEnLayout,
  passesSongsOnly,
  transliterateCyrillicToLatin,
} from './smartSearch.ts';

function key(text: string): string {
  return text.toLowerCase().normalize('NFC')
    .replace(/[’ʼ‘]/gu, "'")
    .replace(/(?<!\p{L})'|'(?!\p{L})/gu, ' ')
    .replace(/[^\p{L}\p{N}\p{M}']+/gu, ' ')
    .trim();
}

const medial: Record<string, string> = { я: 'ia', ю: 'iu', є: 'ie', ї: 'i', й: 'i' };

function word(text: string) {
  // Only fold Latin accents. Removing every combining mark conflates ї/і and й/и.
  const folded = text.normalize('NFD').replace(/(\p{Script=Latin})\p{M}+/gu, '$1')
    .normalize('NFC').replaceAll("'", '');
  const latin: string[] = [];
  if (/\p{Script=Cyrillic}/u.test(folded)) {
    latin.push(transliterateCyrillicToLatin(folded));
    const standard = transliterateCyrillicToLatin(folded.replace(/зг/g, 'zgh')
      .replace(/[яюєїй]/g, (ch, offset) => offset ? medial[ch] : ch));
    if (standard !== latin[0]) latin.push(standard);
  }
  const canEdit = text.length >= 3 && text.length <= 32 && /^[a-zа-яіїєґё]+$/u.test(text);
  const canInfix = text.length >= 3 || /[\p{Script=Han}\p{Script=Katakana}\p{Script=Hiragana}]/u.test(text);
  return { text, folded, latin, canEdit, canInfix };
}

type Word = ReturnType<typeof word>;
interface Document {
  track: UnifiedTrack;
  title: string;
  artist: string;
  words: Word[];
}

function oneEdit(a: string, b: string): boolean {
  if (Math.abs(a.length - b.length) > 1) return false;
  if (a.length > b.length) return oneEdit(b, a);
  let i = 0;
  while (i < a.length && a[i] === b[i]) i++;
  if (a.length !== b.length) return a.slice(i) === b.slice(i + 1);
  return a.slice(i + 1) === b.slice(i + 1) ||
    (a[i] === b[i + 1] && a[i + 1] === b[i] && a.slice(i + 2) === b.slice(i + 2));
}

const TYPO = 20;
function matchWord(q: Word, w: Word, minTypo: number): number {
  if (q.text === w.text) return 80;
  const position = w.text.indexOf(q.text);
  if (position === 0) return 70;
  if ((q.folded !== q.text || w.folded !== w.text) && q.folded && w.folded.startsWith(q.folded)) return 60;
  // A transliteration is only evidence across scripts, never between two Cyrillic words.
  if (q.folded.length >= 3 &&
      ((w.latin.length && w.latin.includes(q.folded)) || (q.latin.length && q.latin.includes(w.folded)))) return 50;
  if (q.canInfix && position > 0) return 40;
  if (q.canEdit && w.canEdit && q.text.length >= minTypo && w.text.length >= minTypo &&
      oneEdit(q.text, w.text)) return TYPO;
  return 0;
}

function scoreDocument(doc: Document, query: string, terms: Word[], minTypo: number): number {
  if (doc.title === query || doc.title + ' ' + doc.artist === query ||
      doc.artist + ' ' + doc.title === query) return 100;
  if (doc.artist === query) return 90;
  if (terms.length > doc.words.length) return 0;

  // The weakest term determines the tier. Each document token may be used once.
  const remaining = [...doc.words];
  let score = 80;
  for (const term of terms) {
    let best = 0;
    let picked = -1;
    for (let i = 0; i < remaining.length; i++) {
      const next = matchWord(term, remaining[i], minTypo);
      if (next > best) {
        best = next;
        picked = i;
      }
    }
    if (picked < 0 || (best === TYPO && score === TYPO)) return 0;
    remaining.splice(picked, 1);
    score = Math.min(score, best);
  }
  return score;
}

function layoutAlternative(raw: string): string {
  if (raw.length < 4 || raw.length > 128) return '';
  const latin = /[a-z]/i.test(raw);
  const cyrillic = /\p{Script=Cyrillic}/u.test(raw);
  if (latin === cyrillic) return '';
  return key(latin ? convertEnToUaLayout(raw) : convertUaToEnLayout(raw));
}

/** Search-only projection of one local library snapshot. No playback fields are copied. */
export function createLocalSearchIndex(tracks: readonly UnifiedTrack[]) {
  const postings = new Map<string, { token: Word; docs: Document[] }>();
  const seen = new Set<string>();
  for (const track of tracks) {
    if (track.source !== 'local' || seen.has(track.uid)) continue;
    seen.add(track.uid);
    const title = key(track.title);
    const artist = key(track.artist);
    const doc: Document = { track, title, artist, words: [] };
    for (const text of (title + ' ' + artist).split(' ')) {
      if (!text) continue;
      let list = postings.get(text);
      if (!list) {
        list = { token: word(text), docs: [] };
        postings.set(text, list);
      }
      // Preserve repeated words in a title, but only one posting per document.
      if (list.docs.at(-1) !== doc) list.docs.push(doc);
      doc.words.push(list.token);
    }
  }

  function search(raw: string, songsOnly = false) {
    const scores = new Map<Document, number>();
    function collect(query: string, layout: boolean) {
      if (!query) return;
      const terms = query.split(' ').map(word).sort((a, b) => b.text.length - a.text.length);
      const minTypo = layout || query.length > 128 || terms.length > 12 ? Infinity : terms.length > 1 ? 3 : 5;
      // Retrieve by the longest token first. Prefix and tolerant expansion
      // scan the distinct vocabulary, not every field of every track.
      const anchor = terms[0];
      const docs = new Set(postings.get(anchor.text)?.docs);
      for (const { token, docs: rows } of postings.values()) {
        if (token.text === anchor.text || !matchWord(anchor, token, minTypo)) continue;
        for (const row of rows) docs.add(row);
      }
      for (const doc of docs) {
        if (songsOnly && !passesSongsOnly(doc.track)) continue;
        const score = scoreDocument(doc, query, terms, minTypo);
        if (!score) continue;
        const tier = layout ? 30 + score / 100 : score;
        if (tier > (scores.get(doc) ?? 0)) scores.set(doc, tier);
      }
    }

    const original = key(raw);
    if (original) {
      collect(original, false);
      const alternative = layoutAlternative(raw.trim());
      if (alternative && alternative !== original) collect(alternative, true);
    }
    return Array.from(scores, ([doc, score]) => ({ doc, score }))
      .sort((a, b) => b.score - a.score || a.doc.words.length - b.doc.words.length ||
        (a.doc.track.uid < b.doc.track.uid ? -1 : a.doc.track.uid > b.doc.track.uid ? 1 : 0))
      .map(({ doc, score }) => ({ track: doc.track, score }));
  }

  return { search };
}
