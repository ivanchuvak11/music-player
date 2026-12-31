import type { UnifiedTrack } from '../types/music';

// Text hints only. Script is a weak tie breaker, never a claim about sung language.
const styles = [
  ['jazz','джаз'], ['blues','блюз'], ['rock','рок'], ['metal','метал'],
  ['rap','реп','hip hop','хіп хоп'], ['lofi','lo fi','chillhop'], ['ambient','ембієнт'],
  ['phonk','фонк'], ['synthwave','retrowave'], ['folk','фолк'], ['pop','поп'],
  ['techno','техно'], ['house','хаус'], ['classical','класика'],
];
const normalize = (s: string) => s.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
function profile(t: UnifiedTrack) {
  const raw = normalize(t.title);
  const genre = ' ' + normalize(t.genre ?? '') + ' ';
  const declared = styles.filter(group => group.some(tag => genre.includes(' ' + tag + ' ')));
  const text = ' ' + raw + genre;
  const has = (tag: string) => text.includes(' ' + tag + ' ');
  const artist = normalize(t.artist).replace(/ (topic|official)$|vevo$/u, '').trim();
  return {
    artist: /^(music|unknown|unknown artist|невідомий виконавець|youtube|soundcloud)$/u.test(artist) ? '' : artist,
    genres: declared.length ? declared : styles.filter(group => group.some(has)),
    script: /[іїєґ]/u.test(raw) ? 'uk' : /[а-я]/u.test(raw) ? 'cyr' : /[a-z]/u.test(raw) ? 'latin' : '',
    mood: ['chill','relax','sleep','workout','meditation'].find(has),
    version: ['live at','live version','наживо','remix','cover','slowed','sped up','karaoke','remaster','remastered','кавер','ремікс'].find(has),
  };
}
type Profile = ReturnType<typeof profile>;
const overlaps = (a: Profile,b: Profile) => a.genres.some(g => b.genres.includes(g));
const conflicts = (a: Profile,b: Profile) => a.genres.length && b.genres.length && !overlaps(a,b);
const same = (a: Profile,b: Profile) => !!a.artist && a.artist === b.artist;
const affinity = (a: Profile,b: Profile) =>
  (same(a,b) ? 5 : 0) + (overlaps(a,b) ? 6 : 0) +
  (a.script && a.script === b.script ? 1 : 0) + (a.mood && a.mood === b.mood ? 2 : 0);

// Input has already passed composition deduplication. Stable ties retain provider order.
export function sequenceMix(pool: UnifiedTrack[], current: UnifiedTrack, origin = current,
                            strict = true, limit = 12): UnifiedTrack[] {
  const root = profile(origin), seed = profile(current);
  let previous = seed;
  const remaining = pool.map(track => ({ track, p: profile(track) })).filter(({track,p}) =>
    track.source !== 'radio' && track.title.trim() && !/^(unknown|untitled|без назви)$/u.test(normalize(track.title)) && p.artist && !conflicts(root,p) && !conflicts(seed,p) &&
    (!p.version || p.version === seed.version || p.version === root.version) &&
    (!strict || same(root,p) || overlaps(root,p) ||
      (!root.genres.length && same(root,seed) && overlaps(seed,p))));
  const result: UnifiedTrack[] = [];
  const counts = new Map<string,number>();
  while (remaining.length && result.length < limit) {
    let best = 0, score = -Infinity;
    remaining.forEach(({p},i) => {
      const value = affinity(root,p) + affinity(seed,p) + affinity(previous,p) -
        (same(previous,p) ? 8 : 0) - 7 * (counts.get(p.artist) ?? 0);
      if (value > score) { best = i; score = value; }
    });
    const [{track,p}] = remaining.splice(best,1);
    result.push(track);
    counts.set(p.artist,(counts.get(p.artist) ?? 0) + 1);
    previous = p;
  }
  return result;
}
