import test, { afterEach } from 'node:test';
import assert from 'node:assert/strict';
import {
  isHomeRecommendationSong,
  selectHomeRecommendationSongs,
  homeFeedQueryPlan,
  similarHomeQueryPlan,
  fetchSimilarHomeRecommendations,
} from '../src/utils/homeRecommendations.ts';

const track = (id, title, artist = 'Fictional Artist', source = 'youtube', durationMs = 200_000, extra = {}) =>
  ({ uid: source + ':' + id, externalId: id, title, artist, source, durationMs, artworkUrl: null, streamUrl: null, ...extra });
const raw = t => ({ externalId: t.externalId, title: t.title, artist: t.artist, durationMs: t.durationMs, genre: t.genre });

const bad = [
  track('long','Fictional summer song','Fictional Artist','youtube',1_800_000),
  track('missingyt','Title','Amber','youtube',0),
  track('missingsc','Title','Amber','soundcloud',0),
  track('nan','Title','Amber','soundcloud',NaN),
  track('short','Preview','Amber','soundcloud',20_000),
  track('station','Local radio station','Radio Host','radio',200_000),
  track('audiotalk','Morning discussion','Fictional Host','soundcloud',180_000,{genre:'Podcast'}),
  track('collection','MONOTON Top Hits 2025 | Ukrainian collection','MONOTON'),
  track('mega','2025 Mega Mashup — YEAR MIX','Fictional DJ','soundcloud'),
  track('catalog','Найкращі українські хіти 2026','Fictional Media','youtube',200_000),
  track('compilation','Збірка пісень для тренування','Fictional Media','youtube',180_000),
  track('album','Fictional Artist — Full Album','Fictional Artist'),
  track('playlist','Workout Music Playlist 2026','DJ Example'),
  track('nonstop','Best summer party mix nonstop','DJ Example'),
  track('seo','First Artist - Song A | Other Artist - Song B | Third Artist - Song C','Uploader'),
  track('seo2','Single with #ukraine #hits #2026 #music','Uploader'),
  track('genericartist','Synthetic melody','Pop Hits'),
  track('uncredited','Synthetic melody','Music'),
  track('generic','Без назви','Artist'),
  track('karaoke','Fictional track (Karaoke Version)','Artist'),
  track('translation','Fictional track (Переклад українською)','Uploader'),
  track('sped','Fictional track - Sped Up','Uploader'),
  track('slowed','Fictional track (Slowed + Reverb)','Uploader'),
  track('talk','Interview with Fictional Artist','Host'),
  track('badid','Fake song','A','youtube',200_000,{externalId:'',uid:'youtube:'}),
  track('baduid','Fake song','A','youtube',200_000,{uid:'soundcloud:baduid'}),
];
const good = [
  track('a','Silent Harbor (Official Music Video)','Amber'),
  track('b','Cover Me','Cover'),
  track('c','Under Cover','Live'),
  track('d','Live Forever','Mix'),
  track('e','Original Mix','Fictional DJ'),
  track('f','Hit the Road','Artist'),
  track('g','Amber — Cover','Amber'),
  track('h','Northern Lights (Official Remix)','Fictional DJ','soundcloud'),
  track('i','Quiet Rain (Official Cover)','New Artist','soundcloud'),
  track('j','Best of Me','Another Artist'),
  track('k','My Playlist','Named Artist'),
  track('l','Українська пісня','Співак'),
  track('m','Electronic track (Original Mix)','Live Mix','soundcloud'),
  track('n','Fictional artist - Glass Horizon (Official Audio)','Generic uploader'),
];

test('rejects known-duration compilations, mislabeled playlist/mashup/SEO and uncredited metadata even if brief', () => {
  for (const t of bad) assert.equal(isHomeRecommendationSong(t), false, t.uid + ': ' + t.title);
});
test('keeps legitimate names, single-song versions, credited covers and remixes', () => {
  for (const t of good) assert.equal(isHomeRecommendationSong(t), true, t.uid + ': ' + t.title);
});
test('never reintroduces bad rows or radio when fewer than four songs survive', () => {
  assert.deepEqual(selectHomeRecommendationSongs([bad, [bad[0],good[0],bad[1]]]), [good[0]]);
  assert.deepEqual(selectHomeRecommendationSongs([bad]), []);
});
test('interleaves independent pools in provider order and caps repeated artists', () => {
  const crowded = Array.from({length:8}, (_,i)=>track('crowd'+i,'Synthetic solo '+i,'Amber'));
  const distinct = track('unique','Distinct solo','Bea','soundcloud');
  const secondPair = track('pairB','Other genre song','Cedar');
  const result = selectHomeRecommendationSongs([[bad[0],...crowded],[distinct],[secondPair]], { maxPerArtist:2, limit:12 });
  assert.deepEqual(result.map(t=>t.uid), [crowded[0].uid,distinct.uid,secondPair.uid,crowded[1].uid]);
});
test('composition-aware dedup keeps distinct artists sharing titles or the same provider numeric ID', () => {
  const original = track('123','Silent Harbor','Amber');
  const officialVideo = track('vid','Amber - Silent Harbor (Official Music Video)','AmberVEVO');
  const remix = track('remix','Silent Harbor (Official Remix)','Amber','soundcloud');
  const explicitCover = track('cover','Silent Harbor (Cover)','Fictional Cover Artist','soundcloud',210_000);
  const sameTitleOther = track('123','Silent Harbor','Different Artist','soundcloud');
  const sequel = track('sequel','Silent Harbor II','Amber');
  const accepted = selectHomeRecommendationSongs([[original,officialVideo,remix,explicitCover,sameTitleOther,sequel]]);
  assert.deepEqual(accepted.map(t=>t.uid), [original.uid,sameTitleOther.uid,sequel.uid]);
});
test('seed exclusion rejects its uploads, covers, translations and duplicate artists without excluding unrelated homonyms', () => {
  const seed = track('seed','Silent Harbor','Amber');
  const variant = track('variant','Silent Harbor (Official Audio)','Amber - Topic');
  const cover = track('cover','Silent Harbor (Official Cover)','Different Artist', 'soundcloud', 205_000);
  const translation = track('trans','Silent Harbor (Lyrics Translation)','Uploader');
  const unrelated = track('other','Silent Harbor','Another Artist','soundcloud');
  assert.deepEqual(selectHomeRecommendationSongs([[variant,cover,translation,unrelated]], {excluded:[seed]}), [unrelated]);
});
test('initial and rotating Home queries have no fixed year, preserve independent discovery, and reuse only credible remote artist taste', () => {
  const liked = [bad[9], track('local','Private title','Private artist','local')];
  const recent = [track('recent','Synthetic song','Amber - Topic')];
  const initial = homeFeedQueryPlan(0,false,liked,recent);
  assert.equal(initial.pairs[0].sc, 'amber');
  assert.match(initial.pairs[0].yt, /amber official audio/);
  assert.notEqual(initial.pairs[0].sc,initial.pairs[1].sc);
  const rotate = homeFeedQueryPlan(initial.nextIndex,true,liked,recent);
  assert.equal(rotate.nextIndex,2);
  for (const pair of [...initial.pairs,...rotate.pairs,...homeFeedQueryPlan(2,true,[],[]).pairs]) {
    assert.doesNotMatch(pair.yt + pair.sc, /\b2025\b|top songs|hits 20\d{2}/i);
    assert.doesNotMatch(pair.yt + pair.sc, /private/i);
  }
});
test('similar query planner favors artist/category and never the exact seed title', () => {
  const seed = track('seed','Fictional bright forest','Amber','soundcloud',200_000,{genre:'phonk'});
  const plan = similarHomeQueryPlan(seed);
  assert.equal(plan.length,2);
  assert.equal(plan[0].sc,'amber');
  assert.match(plan[1].yt,/phonk/);
  assert.doesNotMatch(JSON.stringify(plan), /bright forest/i);
  assert.deepEqual(similarHomeQueryPlan(track('station','Radio','Host','radio')),[]);
  assert.deepEqual(similarHomeQueryPlan(track('local','Private Song','Private Artist','local')),[]);
  assert.deepEqual(similarHomeQueryPlan(track('generic','Unknown song','Music')),[]);
});

const realFetch = globalThis.fetch;
globalThis.window = { setTimeout, clearTimeout };
afterEach(()=>{globalThis.fetch=realFetch;});
test('similar feed uses only mocked song candidates and preserves partial results after provider failure', async () => {
  const paths = [];
  const seed = track('seed','Fictional bright forest','Amber','youtube',200_000,{genre:'phonk'});
  const song = track('song','Another fictional melody','Other Artist','soundcloud');
  globalThis.fetch = async url => {
    const {pathname,searchParams} = new URL(String(url));
    paths.push([pathname,searchParams.get('q')]);
    if (pathname.includes('/youtube/')) return new Response('{}',{status:503});
    return Response.json([raw(song),raw(track('junk','Top Hits 2026','Pop Hits','soundcloud'))]);
  };
  const results = await fetchSimilarHomeRecommendations(seed,new AbortController().signal);
  assert.deepEqual(results.map(t=>t.uid),[song.uid]);
  assert.equal(paths.length,4);
  assert(paths.every(([path,q])=> !path.includes('radio') && !q.includes('bright forest')));
});
test('aborted and non-song seeds make no requests', async () => {
  let requests = 0;
  globalThis.fetch = async ()=>{requests++;return Response.json([])};
  const controller = new AbortController();
  controller.abort();
  assert.deepEqual(await fetchSimilarHomeRecommendations(track('seed','Quiet Forest','Amber'),controller.signal),[]);
  assert.deepEqual(await fetchSimilarHomeRecommendations(track('radio','Radio','Host','radio')),[]);
  assert.equal(requests,0);
});
