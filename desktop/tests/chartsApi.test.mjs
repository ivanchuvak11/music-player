import test, { beforeEach, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import {
  defaultChartRegion, validChartRegion, initialChartRegion, saveChartRegion,
  initialChartKind, saveChartKind, chartRegionOptions, chartCacheKey, parseChart,
  saveCachedChart, getCachedChart, staleChart, fetchChart, safeChartLink,
  chartSourceTime, CHART_STALE_MS, CHART_POPULAR_SOURCE_MAX_MS, CHART_VIRAL_SOURCE_MAX_MS,
} from '../src/api/chartsApi.ts';

const server = 'https://fixtures.invalid';
const time = Date.parse('2026-12-31T00:00:00Z');
const now = () => time;
const fixture = () => ({
  region: 'UA', kind: 'popular', status: 'ready', snapshotId: 'fixture-ua-popular-001',
  updatedAt: new Date(time - 60_000).toISOString(), source: 'Fixture charts',
  items: [
    { rank: 1, title: 'North Star', artist: 'Fixture Artist A', source: 'Fixture provider', url: 'https://www.youtube.com/watch?v=fixture0001', artworkUrl: 'https://example.invalid/art1' },
    { rank: 3, title: 'City Lights', artist: 'Fixture Artist B', source: 'Fixture provider', url: 'https://www.youtube.com/watch?v=fixture0002' },
  ],
});
const realFetch = globalThis.fetch;
const memory = new Map();
Object.defineProperty(globalThis, 'localStorage', {
  configurable: true,
  value: {
    getItem: key => memory.get(key) ?? null,
    setItem: (key,value) => memory.set(key, String(value)),
    removeItem: key => memory.delete(key),
    clear: () => memory.clear(),
  },
});
beforeEach(() => memory.clear());
afterEach(() => { globalThis.fetch = realFetch; });

test('country defaults come only from locale and selection persists region and mode', () => {
  assert.equal(defaultChartRegion('uk-UA'), 'UA');
  assert.equal(defaultChartRegion('pl-PL'), 'PL');
  assert.equal(defaultChartRegion('en'), 'UA');
  assert.equal(defaultChartRegion('not a locale'), 'UA');
  assert.equal(defaultChartRegion('en-ZZ'), 'UA');
  assert.equal(validChartRegion('GLOBAL'), true);
  assert.equal(validChartRegion('ZZ'), false);
  assert.equal(validChartRegion('ua'), false);
  assert.equal(chartRegionOptions[0], 'GLOBAL');
  assert.equal(chartRegionOptions.length, 250);
  assert.equal(new Set(chartRegionOptions).size, 250);
  saveChartRegion('PL'); saveChartKind('viral');
  assert.equal(initialChartRegion(), 'PL');
  assert.equal(initialChartKind(), 'viral');
  saveChartRegion('ZZ'); saveChartKind('other');
  assert.equal(initialChartRegion(), 'PL');
  assert.equal(initialChartKind(), 'viral');
  saveChartRegion('GLOBAL'); saveChartKind('popular');
  assert.equal(initialChartRegion(), 'GLOBAL');
  assert.equal(initialChartKind(), 'popular');
});

test('cross-platform fixture preserves backend snapshot, order, rank gaps and no artwork/audio requests', () => {
  const snapshot = parseChart(fixture(), 'UA', 'popular', time);
  assert.equal(snapshot.snapshotId, 'fixture-ua-popular-001');
  assert.deepEqual(snapshot.items.map(({ rank,title,artist }) => [rank,title,artist]), [
    [1,'North Star','Fixture Artist A'],
    [3,'City Lights','Fixture Artist B'],
  ]);
  assert.equal('artworkUrl' in snapshot.items[0], false);
  assert.equal('streamUrl' in snapshot.items[0], false);
  for (const change of [
    d => d.region = 'PL', d => d.kind = 'viral', d => d.items.reverse(),
    d => d.items[1].rank = 1, d => d.items[1].rank = 1.5,
    d => delete d.items[0].artist, d => d.items = [],
    d => d.items = Array.from({length:51}, (_,i)=>({...d.items[0],rank:i+1})),
    d => d.updatedAt = 'invalid', d => d.status = 'made-up',
  ]) { const d = fixture(); change(d); assert.throws(() => parseChart(d,'UA','popular',time)); }
});

test('cache is isolated by exact backend, territory and kind, bounded by receipt and source time', () => {
  const source = parseChart(fixture(),'UA','popular',time);
  const entry = { snapshot: source, verifiedAt: time, etag: '"fixture"' };
  saveCachedChart(server,'UA','popular',entry,time);
  assert.deepEqual(getCachedChart(server,'UA','popular',time), entry);
  assert.equal(getCachedChart(server,'PL','popular',time), null);
  assert.equal(getCachedChart(server,'UA','viral',time), null);
  assert.equal(getCachedChart('https://different.invalid','UA','popular',time), null);
  assert.notEqual(chartCacheKey(server,'UA','popular'),chartCacheKey(server,'GLOBAL','popular'));
  assert.equal(getCachedChart(server,'UA','popular',time+CHART_STALE_MS), null);
  assert.equal(staleChart(entry).status,'stale');
  assert.equal(entry.snapshot.status,'ready');
  saveCachedChart(server,'UA','popular',null,time);
  assert.equal(getCachedChart(server,'UA','popular',time),null);
});

test('source-age ceiling is independent from receipt age, even when reverified', () => {
  const d = fixture();
  d.kind = 'viral';
  d.updatedAt = new Date(time - CHART_VIRAL_SOURCE_MAX_MS + 1000).toISOString();
  const snapshot = parseChart(d,'UA','viral',time);
  saveCachedChart(server,'UA','viral',{snapshot,verifiedAt:time,etag:null},time);
  assert.ok(getCachedChart(server,'UA','viral',time+999));
  assert.equal(getCachedChart(server,'UA','viral',time+1000),null);
  assert.throws(() => parseChart(d,'UA','viral',time+1000));
  d.kind='popular';
  d.updatedAt=new Date(time-CHART_POPULAR_SOURCE_MAX_MS+1000).toISOString();
  assert.ok(parseChart(d,'UA','popular',time));
  assert.throws(() => parseChart(d,'UA','popular',time+1000));
  d.updatedAt=new Date(time+5*60*1000+1).toISOString();
  assert.throws(() => parseChart(d,'UA','popular',time));
  assert.equal(chartSourceTime('2026-02-30T01:00:00Z'),null);
  assert.equal(chartSourceTime('2026-12-31T00:00:00'),null);
  assert.equal(chartSourceTime('2026-12-31T00:00:00.0000000+00:00'),time);
});

test('official HTTPS link policy rejects lookalikes, redirect/download, credentials and unknown domains', () => {
  for (const url of [
    'https://www.youtube.com/watch?v=fixture0001',
    'https://music.youtube.com/shorts/fixture0002',
    'https://www.tiktok.com/music/fixture-song-12345',
    'https://open.spotify.com/track/ABCDEFGHIJKLMNOPQRSTUV',
    'https://music.apple.com/ua/song/fixture-song/100',
    'https://music.apple.com/ua/album/fixture-album/100?i=101',
    'https://soundcloud.com/fixture-artist/fixture-song',
    'https://jamendo.com/track/101/fixture-song',
    'https://musicbrainz.org/recording/00000000-0000-0000-0000-000000000001',
  ]) assert.equal(safeChartLink(url),url,url);
  for (const url of [
    'javascript:alert(1)',
    'file:///C:/fake.exe',
    'http://www.tiktok.com/music/fixture-song-123',
    'https://www.youtube.com.evil.invalid/watch?v=fixture0001',
    'https://www.youtube.com@evil.invalid/watch?v=fixture0001',
    'https://user@www.youtube.com/watch?v=fixture0001',
    'https://www.youtube.com:8080/watch?v=fixture0001',
    'https://www.youtube.com/redirect?q=https://evil.invalid',
    'https://www.youtube.com/watch?v=fixture0001&v=fixture0002',
    'https://www.youtube.com/watch?v=fixture0001&url=https://evil.invalid',
    'https://soundcloud.com/fixture-artist/file.exe',
    'https://soundcloud.com/redirect/fixture-song',
    'https://soundcloud.com/%72edirect/fixture-song',
    'https://soundcloud.com/fixture-artist/file%2Eexe',
    'https://soundcloud.com/fixture-artist/%2Fdownload',
    'https://www.tiktok.com/music/fixture-song-123#anything',
    'https://unknown.invalid/fixture-song',
  ]) assert.equal(safeChartLink(url),null,url);
});

test('GET only metadata from selected server/region and use conditional cache when supported', async () => {
  const signal = new AbortController().signal;
  let calls = 0;
  globalThis.fetch = async (url, opts) => {
    assert.equal(url,server+'/api/charts?region=UA&kind=popular');
    assert.equal(opts.method,'GET');
    assert.equal(opts.credentials,'omit');
    assert.equal(opts.redirect,'error');
    assert.equal(opts.headers.has('Authorization'),false);
    if (++calls === 1) return Response.json(fixture(),{headers:{ETag:'"fixture"'}});
    assert.equal(opts.headers.get('If-None-Match'),'"fixture"');
    return new Response(null,{status:304});
  };
  const first = await fetchChart(server,'UA','popular',null,signal,now);
  assert.equal(first.snapshot.status,'ready');
  const second = await fetchChart(server,'UA','popular',first.entry,signal,()=>time+2000);
  assert.deepEqual(second.snapshot,first.snapshot);
  assert.equal(second.entry.verifiedAt,time+2000);
  assert.equal(calls,2);
});

test('old backend and explicit no-data never masquerade as a chart', async () => {
  const signal = new AbortController().signal;
  globalThis.fetch = async () => new Response('{}',{status:404});
  let result = await fetchChart(server,'UA','popular',null,signal,now);
  assert.equal(result.unsupported,true);
  assert.equal(result.entry,null);
  assert.deepEqual(result.snapshot.items,[]);
  globalThis.fetch = async () => Response.json({
    region:'UA',kind:'viral',status:'unavailable',snapshotId:null,updatedAt:null,source:null,items:[],
  });
  result = await fetchChart(server,'UA','viral',null,signal,now);
  assert.equal(result.snapshot.status,'unavailable');
  assert.equal(result.entry,null);
  assert.deepEqual(result.snapshot.items,[]);
});

test('network error remains distinct, cancellation rejects even if transport ignores abort', async () => {
  globalThis.fetch = async () => { throw Error('offline'); };
  await assert.rejects(fetchChart(server,'UA','popular',null,new AbortController().signal,now),/offline/);
  const pending = Promise.withResolvers();
  globalThis.fetch = async () => pending.promise;
  const controller = new AbortController();
  const task = fetchChart(server,'UA','popular',null,controller.signal,now);
  controller.abort();
  pending.resolve(Response.json(fixture()));
  await assert.rejects(task,{name:'AbortError'});
});

test('server stale result does not renew a cached same-chart receipt', async () => {
  const d=fixture();
  const cached={snapshot:parseChart(d,'UA','popular',time),verifiedAt:time-60000,etag:null};
  d.status='stale';
  globalThis.fetch = async () => Response.json(d);
  const result=await fetchChart(server,'UA','popular',cached,new AbortController().signal,now);
  assert.equal(result.snapshot.status,'stale');
  assert.equal(result.entry.verifiedAt,time-60000);
});

test('response size is bounded during streaming and invalid backend URLs are rejected before fetch', async () => {
  const signal = new AbortController().signal;
  let requested = false;
  globalThis.fetch = async () => {
    requested = true;
    return new Response('x'.repeat(300_001));
  };
  await assert.rejects(fetchChart('https://credentials:password@fixture.invalid','UA','popular',null,signal,now),/Invalid chart selection/);
  assert.equal(requested,false);
  await assert.rejects(fetchChart(server,'UA','popular',null,signal,now),/too large/);
});
