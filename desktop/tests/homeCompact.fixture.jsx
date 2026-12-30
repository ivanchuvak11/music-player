import React, { act } from 'react';
import { createRoot } from 'react-dom/client';
import { HomeView } from '../src/views/HomeView';
import { CURATED_PLAYLISTS, MUSIC_GENRES } from '../src/utils/musicDiscovery';
import '../src/styles/app.css';

const checks = [];
const check = (condition, label) => { if (!condition) throw Error(label); checks.push(label); };
const find = (selector, parent = document) => parent.querySelector(selector);
const all = (selector, parent = document) => [...parent.querySelectorAll(selector)];
const buttonText = (parent, text) => all('button', parent).find(b => b.textContent.trim().includes(text));
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
const click = async el => {
  if (!el) throw Error('Missing control');
  await act(async () => { el.click(); await sleep(10); });
};
const wait = async predicate => {
  for (let i = 0; i < 50 && !predicate(); i++) await act(async () => sleep(20));
  if (!predicate()) throw Error('timed out');
};
const raw = (id, title, artist = 'Fictional Artist') => ({
  externalId: id, title, artist, artworkUrl: null, durationMs: 195000, streamUrl: null,
});
const featured = Array.from({ length: 8 }, (_, i) => ({
  ...raw('f' + i, i === 0 ? 'Extremely long fictional track title to test ellipsis safely' : 'Synthetic track ' + i,
    i === 0 ? 'Long fictional artist title for responsive layout' : 'Fictional Artist ' + i),
  source: i % 2 === 0 ? 'youtube' : 'soundcloud',
  uid: (i % 2 === 0 ? 'youtube:' : 'soundcloud:') + 'f' + i,
}));
const similar = Array.from({ length: 12 }, (_, i) => ({ ...raw('s' + i, 'Related track ' + i), source: 'youtube', uid: 'youtube:s' + i }));
const calls = { play: [], queue: [], toggle: 0, recent: 0, refresh: 0, requests: [] };
let holdFirstCollection = false;
const delayedResponses = [];
const chartCalls = [];
const openedChartLinks = [];
const lateCharts = [];
let chartFailure = '';
let holdPoland = false;
window.localStorage.setItem('mp_pc_chart_region_v1','UA');
window.localStorage.setItem('mp_pc_chart_kind_v1','popular');
window.open = (url, target, features) => { openedChartLinks.push({ url,target,features }); return null; };
function chartFixture(region, kind) {
  const viral = kind === 'viral';
  const ua = region === 'UA';
  const items = viral
    ? Array.from({length:10},(_,i)=>({rank:i+1,title:'Synthetic trend '+(i+1),artist:'Synthetic artist',source:'Fixture TikTok',url:'https://www.tiktok.com/music/fictitious-trend-'+(10000+i),artworkUrl:'https://example.invalid/art'}))
    : [
      {rank:1,title:ua?'North Star':region+' Fixture track A',artist:'Fixture Artist A',source:'Synthetic Provider',url:'https://www.youtube.com/watch?v=fixture0001',artworkUrl:'https://example.invalid/art'},
      {rank:3,title:ua?'City Lights':region+' Fixture track B',artist:'Fixture Artist B',source:'Restricted metadata link',url:'https://unknown.invalid/fixture'},
    ];
  return { region,kind,status:'ready',snapshotId:'fixture-'+region.toLowerCase()+'-'+kind+'-001',
    updatedAt:new Date(Date.now()-60_000).toISOString(),source:viral?'Fixture TikTok trend feed':'Fixture chart feed',items };
}
window.fetch = async url => {
  const parsed = new URL(String(url));
  if (parsed.pathname === '/api/charts') {
    const region = parsed.searchParams.get('region'), kind = parsed.searchParams.get('kind');
    chartCalls.push({ region,kind });
    if (region === 'PL' && holdPoland) await new Promise(resolve => lateCharts.push(resolve));
    if (chartFailure === 'offline') throw Error('fixture offline');
    if (chartFailure === 'old-server') return new Response('{}',{status:404});
    if (chartFailure === 'unavailable') return Response.json({region,kind,status:'unavailable',snapshotId:null,updatedAt:null,source:null,items:[]});
    return Response.json(chartFixture(region,kind));
  }
  if (!['/api/youtube/search','/api/soundcloud/search'].includes(parsed.pathname)) throw Error('Unexpected request');
  calls.requests.push(parsed.pathname);
  const provider = parsed.pathname.includes('/youtube/') ? 'yt' : 'sc';
  const query = parsed.searchParams.get('q');
  const isFirst = CURATED_PLAYLISTS[0].queries.includes(query);
  const genre = isFirst ? 'First Collection' : CURATED_PLAYLISTS[1].queries.includes(query) ? 'Second Collection' : query?.includes('phonk') ? 'Phonk' : 'Fictional';
  if (isFirst && holdFirstCollection) await new Promise(resolve => delayedResponses.push(resolve));
  return Response.json([
    raw(provider + '_mock1', genre + ' Lantern', 'Invented Artist'),
    raw(provider + '_mock2', genre + ' Forest', 'Invented Artist 2'),
  ]);
};
window.__homePlayer = {
  featuredTracks: featured,
  similarTracks: similar,
  recentTracks: [featured[0]],
  clearRecent: () => calls.recent++,
  currentTrack: featured[1],
  isPlaying: true,
  playTrack: async (item, list) => calls.play.push({ uid: item.uid, count: list.length }),
  togglePlay: () => calls.toggle++,
  playQueueList: async (items, title) => calls.queue.push({ uids: items.map(t => t.uid), title }),
  serverHealthy: true,
  feedLoading: false,
  refreshHomeFeed: async () => calls.refresh++,
  showToast: () => {},
  playlists: [],
  isLiked: () => false,
  playNext: () => {},
  addToQueue: () => {},
  addTrackToPlaylist: () => {},
  createPlaylist: async () => 'fixture-playlist',
  toggleLike: () => {},
};

const inside = (child, parent, slack = 1.5) =>
  child.left >= parent.left - slack && child.right <= parent.right + slack &&
  child.top >= parent.top - slack && child.bottom <= parent.bottom + slack;
const separated = (a, b) => a.right <= b.left + .5 || b.right <= a.left + .5 || a.bottom <= b.top + .5 || b.bottom <= a.top + .5;
function checkGrid(selector, expected, maxHeight) {
  const grid = find(selector);
  const bounds = grid.getBoundingClientRect();
  const boxes = [...grid.children].map(el => el.getBoundingClientRect());
  check(boxes.length === expected, selector + ' complete items');
  check(boxes.every(box => inside(box, bounds)), selector + ' no overflow');
  check(boxes.every(box => box.height <= maxHeight), selector + ' compact height');
  check(boxes.every((box, i) => boxes.slice(i+1).every(other => separated(box,other))), selector + ' no overlapping cards');
}

async function run() {
  window.IS_REACT_ACT_ENVIRONMENT = true;
  const root = createRoot(document.getElementById('root'));
  await act(async () => { root.render(<main className="app-main"><HomeView /></main>); });
  await wait(() => all('.home-chart-card').length === 2);
  const charts = find('.home-charts');
  const region = find('#home-charts-region');
  check(region.value === 'UA', 'explicit default chart country');
  check(find('.home-chart-grid').dataset.snapshotId === 'fixture-ua-popular-001', 'exact shared chart snapshot');
  check(all('.home-chart-card').map(el=>el.value).join(',') === '1,3', 'server rank gaps preserved');
  check(all('.home-chart-card .card-title').map(el=>el.textContent).join('|') === 'North Star|City Lights', 'server rank order preserved');
  check(find('.home-charts-status').textContent.includes('Fixture chart feed'), 'chart data source shown');
  check(find('.home-charts-status').textContent.includes('Дані станом на'), 'source refresh timestamp shown');
  check(all('.home-chart-card img').length === 0, 'chart does not fetch images');
  check(all('.home-chart-link').length === 1, 'unknown source link is metadata only');
  checkGrid('.home-chart-grid',2,100);
  check(all('.home-chart-card').every(el=>find('.home-chart-meta',el).getBoundingClientRect().width>=50),'chart metadata visible');
  check(chartCalls.length === 1, 'one initial chart request');
  if (window.__HOME_FULL) {
    const before = calls.play.length + calls.queue.length;
    const link = find('.home-chart-link');
    link.focus();
    check(document.activeElement === link, 'chart external link is keyboard focusable');
    await click(link);
    check(openedChartLinks.length === 1 && openedChartLinks[0].url === 'https://www.youtube.com/watch?v=fixture0001'
      && openedChartLinks[0].target === '_blank' && openedChartLinks[0].features.includes('noopener'), 'explicit safe external link');
    check(calls.play.length + calls.queue.length === before, 'chart link does not change queue or playback');
    await act(async () => { for(let i=0;i<5;i++) window.dispatchEvent(new Event('focus')); await sleep(20); });
    check(chartCalls.length === 1, 'focus events throttled');
    const select = async code => {
      await act(async () => { region.value = code; region.dispatchEvent(new Event('change',{bubbles:true})); await sleep(10); });
    };
    holdPoland = true;
    await select('PL');
    await wait(() => lateCharts.length > 0);
    check(all('.home-chart-card').length === 0 && region.value === 'PL','changing region immediately hides old chart');
    await select('GLOBAL');
    await wait(() => find('.home-chart-grid')?.dataset.snapshotId === 'fixture-global-popular-001');
    check(all('.home-chart-card .card-title').every(el=>el.textContent.startsWith('GLOBAL')),'global chart does not fallback to local');
    await act(async()=>{ holdPoland=false;lateCharts.splice(0).forEach(resolve=>resolve());await sleep(20); });
    check(find('.home-chart-grid').dataset.snapshotId === 'fixture-global-popular-001','late region response cannot replace global chart');
    chartFailure='offline';
    await click(find('.home-charts-refresh'));
    await wait(() => find('.home-charts-status').textContent.includes('Не вдалося оновити'));
    check(find('.home-chart-grid').dataset.snapshotId === 'fixture-global-popular-001','network failure preserves same-chart cached snapshot');
    check(find('.home-charts-status').textContent.includes('Збережений рейтинг'),'cached snapshot labelled stale');
    chartFailure='old-server';
    await click(find('.home-charts-refresh'));
    await wait(()=>find('.home-chart-empty')?.textContent.includes('Сервер ще не підтримує'));
    check(!find('.home-chart-grid'),'old backend never shows search results as chart');
    chartFailure='';
    await click(all('.home-charts-tabs button')[1]);
    await wait(()=>find('.home-chart-grid')?.dataset.snapshotId === 'fixture-global-viral-001');
    check(all('.home-chart-card').length===8,'viral compact card count');
    check(find('.home-charts-status').textContent.includes('Fixture TikTok trend feed'),'viral source shown, no false TikTok claim');
    check(all('.home-charts-tabs button')[1].getAttribute('aria-pressed')==='true','viral mode accessible');
    await click(find('.home-charts-more'));
    check(all('.home-chart-card').length===10&&all('.home-chart-card').map(el=>el.value).join(',')==='1,2,3,4,5,6,7,8,9,10','see all preserves full rank order');
    await click(find('.home-charts-more'));
    check(all('.home-chart-card').length===8,'compact chart can be restored');
    check(window.localStorage.getItem('mp_pc_chart_region_v1')==='GLOBAL'&&window.localStorage.getItem('mp_pc_chart_kind_v1')==='viral','manual country and mode saved');
    chartFailure='unavailable';
    await click(find('.home-charts-refresh'));
    await wait(()=>find('.home-chart-empty')?.textContent.includes('Поки немає доступного рейтингу'));
    check(!find('.home-chart-grid'),'explicit unavailable clears last-known-good instead of inventing content');
    chartFailure='';
  }
  const home = find('.home-page');
  const main = find('.app-main');
  check(main.scrollWidth <= main.clientWidth + 1, 'no horizontal viewport scrolling');
  checkGrid('.home-featured-grid', 8, 100);
  check(all('.featured-card .art-box').every(e => e.getBoundingClientRect().width === 74 && e.getBoundingClientRect().height === 74), 'fixed cover size');
  check(all('.featured-card').every(el => {
    const mainBtn = find('.home-featured-main',el).getBoundingClientRect();
    const menu = find('.actions-menu-wrap',el).getBoundingClientRect();
    return separated(mainBtn,menu) && inside(menu,el.getBoundingClientRect()) && find('.home-featured-meta',el).getBoundingClientRect().width >= 56;
  }), 'play and track menu separated, metadata visible');
  check(all('.home-card-source').some(el => el.textContent === 'SoundCloud'), 'provider remains visible');
  check(all('.home-discovery').length === 1 && all('.genre-grid').length === 0, 'single default discovery pane');
  checkGrid('.curated-grid', CURATED_PLAYLISTS.length, 116);
  check(all('.curated-card-rich').every(el => {
    const open = find('.home-curated-main',el).getBoundingClientRect(), play = find('.curated-play-btn',el).getBoundingClientRect();
    return separated(open,play) && inside(open,el.getBoundingClientRect()) && inside(play,el.getBoundingClientRect());
  }), 'curated play and browse actions separated');
  check(calls.requests.length === 0, 'no collection search at mount');
  const modes = all('.home-discovery-switch button');
  await click(modes[1]);
  check(modes[1].getAttribute('aria-pressed') === 'true' && modes[0].getAttribute('aria-pressed') === 'false', 'genre mode selected');
  check(!find('.curated-grid') && !!find('.genre-grid'), 'other discovery mode hidden');
  checkGrid('.genre-grid', MUSIC_GENRES.length, 72);
  check(calls.requests.length === 0, 'switching mode has no network calls');
  check(main.scrollWidth <= main.clientWidth + 1, 'genre mode no viewport overflow');
  await click(modes[0]);
  checkGrid('.curated-grid', CURATED_PLAYLISTS.length, 116);

  if (window.__HOME_FULL) {
    await click(find('.home-featured-main'));
    check(calls.play.length === 1 && calls.play[0].uid === featured[0].uid && calls.play[0].count === 8, 'exact featured track and queue forwarded');
    await click(all('.home-featured-main')[1]);
    check(calls.toggle === 1, 'current track toggles play/pause');
    const menu = find('.featured-card button[aria-label="Дії з треком"]');
    await click(menu);
    check(menu.getAttribute('aria-expanded') === 'true' && calls.play.length === 1, 'track menu does not start playback');
    await act(async () => { window.dispatchEvent(new KeyboardEvent('keydown', { key:'Escape', bubbles:true })); });
    check(menu.getAttribute('aria-expanded') === 'false', 'track menu escape closes');
    await click(buttonText(find('section[aria-labelledby="home-recommendations-title"]'), 'Слухати все'));
    check(calls.queue.length === 1 && calls.queue[0].uids.length === 8, 'play all still available');
    const curated = all('.curated-card-rich');
    await click(find('.curated-play-btn',curated[3]));
    await wait(() => calls.queue.length === 2);
    check(calls.queue[1].title === CURATED_PLAYLISTS[3].title && !find('.collection-panel'), 'playlist quick-play without browsing');
    const requests = calls.requests.length;
    await click(find('.home-curated-main',curated[3]));
    await wait(() => all('.collection-panel .track-row').length > 0);
    check(find('.collection-panel-title').textContent === CURATED_PLAYLISTS[3].title && calls.requests.length === requests, 'browse opens cached playlist');
    check(find('.home-curated-main',curated[3]).getAttribute('aria-expanded') === 'true', 'playlist selection accessible');
    await click(buttonText(find('.collection-panel'),'Грати все'));
    check(calls.queue.length === 3, 'collection play all');
    await click(buttonText(find('.collection-panel'),'Перемішати'));
    check(calls.queue.length === 4 && [...calls.queue[3].uids].sort().join() === [...calls.queue[2].uids].sort().join(), 'collection shuffle preserves tracks');
    await click(buttonText(find('.collection-panel'),'Оновити'));
    await wait(() => all('.collection-panel .track-row').length > 0);
    check(calls.requests.length > requests, 'collection refresh bypasses cache');
    await click(find('.collection-panel button[aria-label="Закрити добірку"]'));
    check(!find('.collection-panel'), 'collection close');
    await click(modes[1]);
    await click(find('.genre-card'));
    await wait(() => all('.collection-panel .track-row').length > 0);
    check(find('.collection-panel-title').textContent === MUSIC_GENRES[0].name, 'genre browse loads corresponding panel');
    check(find('.genre-card').getAttribute('aria-expanded') === 'true', 'genre selection accessible');
    await click(find('.collection-panel button[aria-label="Закрити добірку"]'));
    await click(modes[0]);
    holdFirstCollection = true;
    await click(all('.home-curated-main')[0]);
    await wait(() => delayedResponses.length > 0);
    await click(all('.home-curated-main')[1]);
    await wait(() => all('.collection-panel .track-row').length > 0);
    check(find('.collection-panel-title').textContent === CURATED_PLAYLISTS[1].title, 'newer collection opens while previous request is pending');
    await act(async () => {
      holdFirstCollection = false;
      delayedResponses.splice(0).forEach(resolve => resolve());
      await sleep(30);
    });
    check(all('.collection-panel .track-name').every(el => el.textContent.startsWith('Second Collection')), 'late responses cannot replace active collection');
    await click(find('.collection-panel button[aria-label="Закрити добірку"]'));
    const list = all('.track-list',home);
    check(list[0].children.length === 10, 'similar list initially compact');
    await click(buttonText(home,'Показати ще'));
    check(list[0].children.length === 12, 'similar list expand works');
    await click(buttonText(home,'Очистити'));
    check(calls.recent === 1, 'recent clearing remains available');
  }

  await click(all('.home-discovery-switch button')[1]);
  const beforeRemount = calls.requests.length;
  await act(async () => { root.render(<main className="app-main"><p>Other route</p></main>); });
  await act(async () => { root.render(<main className="app-main"><HomeView /></main>); });
  check(!!find('.genre-grid') && !find('.curated-grid') && all('.home-discovery-switch button')[1].getAttribute('aria-pressed') === 'true', 'discovery choice survives route remount');
  check(calls.requests.length === beforeRemount, 'reopening Home does not fetch a collection');
  check(find('#home-charts-region').value === (window.__HOME_FULL ? 'GLOBAL' : 'UA') && all('.home-charts-tabs button')[window.__HOME_FULL ? 1 : 0].getAttribute('aria-pressed') === 'true', 'chart region and mode persist after navigation');

  // Loading tiles occupy exactly the same footprint, avoiding huge layout shifts.
  window.__homePlayer.featuredTracks = [];
  window.__homePlayer.feedLoading = true;
  await act(async () => { root.render(<main className="app-main"><HomeView /></main>); });
  checkGrid('.home-featured-grid', 8, 100);
  check(find('.home-featured-grid').getAttribute('aria-busy') === 'true', 'loading state accessible');
  document.getElementById('report').textContent = 'PASS ' + checks.length + ': ' + checks.join('; ');
}
run().catch(err => { document.getElementById('report').textContent = 'FAIL after ' + checks.join('; ') + ': ' + (err?.stack || String(err)); });
