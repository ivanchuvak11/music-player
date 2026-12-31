import React, { act } from 'react';
import { createRoot } from 'react-dom/client';
import { HomeView } from '../src/views/HomeView';
import { QueueDrawer } from '../src/components/QueueDrawer';
import { CURATED_PLAYLISTS, MUSIC_GENRES } from '../src/utils/musicDiscovery';
import { applyThemeToDocument } from '../src/theme/appearance';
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
const demoTitles = [
  'Вечірні вогні та далекі горизонти — довга вигадана назва',
  'Midnight Garden (Fictional Extended Version for Layout)',
  'Кольоровий світанок над тихими горами',
  'Synthetic title with an extra-long uninterrupted word Abcdefghijklmnopqrstuvwxyz1234567890',
  'Паперові мрії — інструментальна історія',
  'Warm Geometry, Cold Summer',
  'Вітер у скляному місті (демо)',
  'Blue Lanterns on a Distant Hill',
];
const demoColors = ['#2c416c','#693c75','#1e776d','#a35a36','#535c83','#6e8460','#963c6c','#253a75'];
const demoArt = i => 'data:image/svg+xml,'+encodeURIComponent(
  '<svg xmlns="http://www.w3.org/2000/svg" width="150" height="150" viewBox="0 0 150 150"><rect width="150" height="150" fill="'+demoColors[i%8]+'"/><circle cx="'+(45+i*8)+'" cy="48" r="44" fill="#f2d299" opacity=".57"/><path d="M0 130 L55 55 L90 112 L125 74 L150 98 V150 H0Z" fill="#171e2e" opacity=".88"/><path d="M0 130 L55 55 L90 112 L125 74 L150 98" stroke="#efd8ae" stroke-width="2" fill="none"/></svg>');
const featured = Array.from({ length: 8 }, (_, i) => ({
  ...raw('f' + i, demoTitles[i],
    i === 0 ? 'Long fictional artist title for responsive layout' : 'Fictional Artist ' + i),
  artworkUrl: demoArt(i),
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
  playQueueList: async (items, title, continuous) => calls.queue.push({ continuous, uids: items.map(t => t.uid), title }),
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
  queue: [...featured],
  queueOpen: Boolean(window.__HOME_SCREENSHOT?.queue),
  autoplayEnabled: false,
  autoplayLoading: false,
  toggleAutoplay: () => {},
  removeFromQueue: () => {},
  moveQueueItem: () => {},
  clearQueue: () => {},
  setQueueOpen: () => {},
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
  check(boxes.every(box => Math.abs(box.height-boxes[0].height) < 1.5), selector + ' even row heights');
  check(boxes.every((box, i) => boxes.slice(i+1).every(other => separated(box,other))), selector + ' no overlapping cards');
}

const fontScale = () => parseFloat(getComputedStyle(document.documentElement).fontSize)/16;
function gridColumns(selector) { return getComputedStyle(find(selector)).gridTemplateColumns.split(/\s+/).length; }
function checkHomeLayout() {
  const w = find('.home-page').getBoundingClientRect().width;
  const rem = 16*fontScale();
  const collections = w >= 70*rem ? 5 : w >= 42*rem ? 3 : w >= 27*rem ? 2 : 1;
  const tracks = w >= 70*rem ? 4 : w >= 54*rem ? 3 : w >= 35*rem ? 2 : 1;
  check(gridColumns('.home-featured-grid')===tracks,'featured columns follow actual content width ('+Math.round(w)+')');
  if (find('.home-chart-grid')) check(gridColumns('.home-chart-grid')===tracks,'chart columns follow actual content width');
  const selector = find('.curated-grid') ? '.curated-grid' : '.genre-grid';
  check(gridColumns(selector) === collections,'discovery columns follow actual content width ('+Math.round(w)+')');
  if (selector === '.curated-grid') {
    checkGrid(selector,CURATED_PLAYLISTS.length,220*fontScale());
    check(all('.curated-card-rich').every(card=>{
      const icon=find('.curated-icon-badge',card).getBoundingClientRect();
      const play=find('.curated-play-btn',card).getBoundingClientRect();
      const title=find('.curated-rich-title',card).getBoundingClientRect();
      const desc=find('.curated-rich-desc',card).getBoundingClientRect();
      return Math.abs(icon.top-play.top)<2&&icon.right+6<play.left&&title.top>=icon.bottom+3
        && desc.top>=title.bottom && desc.width>=Math.min(140,card.getBoundingClientRect().width-50);
    }),'collection icons/play top, metadata full-width below');
    check(all('.curated-rich-title,.curated-rich-desc').every(el=>getComputedStyle(el).overflowWrap==='normal'
      && getComputedStyle(el).wordBreak==='normal'),'collection text never breaks into individual letters');
    if(collections===5) {
      const top=all('.curated-card-rich').map(el=>Math.round(el.getBoundingClientRect().top));
      check(new Set(top).size===2&&top.filter(y=>y===top[0]).length===5,'wide playlists balanced exactly 5 + 5');
    }
  }
  checkGrid('.home-featured-grid',8,155*fontScale());
  check(all('.home-featured-meta').every(el=>el.getBoundingClientRect().width>=Math.min(105, w-145)),'featured metadata retains readable width');
  check(all('.home-featured-meta .card-title').every(el=>getComputedStyle(el).webkitLineClamp==='2'&&getComputedStyle(el).wordBreak==='normal'),'featured title can use two lines without letter breaks');
}
async function run() {
  window.IS_REACT_ACT_ENVIRONMENT = true;
  if(window.__HOME_FONT_SCALE) document.documentElement.style.fontSize = (16*window.__HOME_FONT_SCALE)+'px';
  const light = window.innerWidth <= 860;
  applyThemeToDocument({ bgHex: light ? '#faf7f2' : '#111216', accentHex: '#e5955d',
    ambientLevel: 'off', artColors: ['#111216','#111216','#111216'] });
  const root = createRoot(document.getElementById('root'));
  const renderHome = () => root.render(<><main className="app-main"><HomeView /></main><QueueDrawer /></>);
  window.__homePlayer.setQueueOpen = value => { window.__homePlayer.queueOpen=value; renderHome(); };
  window.__homePlayer.moveQueueItem = (from,to) => {
    const q=[...window.__homePlayer.queue];q.splice(to,0,q.splice(from,1)[0]);window.__homePlayer.queue=q;renderHome();
  };
  window.__homePlayer.removeFromQueue = index => {
    // Actual drawer API removes by index or UID; preserve fixture whichever is used.
    const q=window.__homePlayer.queue;
    window.__homePlayer.queue=q.filter((track,i)=>typeof index==='number'?i!==index:track.uid!==index);
    renderHome();
  };
  window.__homePlayer.clearQueue = () => { window.__homePlayer.queue=[];renderHome(); };
  await act(async () => { renderHome(); });
  await wait(() => all('.home-chart-card').length === 2);
  if(window.__HOME_SCREENSHOT) {
    await act(async()=>sleep(400));
    document.getElementById('report').textContent='SCREENSHOT READY';
    return;
  }
  const charts = find('.home-charts');
  const region = find('#home-charts-region');
  check(getComputedStyle(region).color === (light ? 'rgb(27, 25, 23)' : 'rgb(243, 239, 230)'), 'region follows Home theme');
  check(charts.scrollWidth <= charts.clientWidth + 1, 'chart controls fit available width');
  check(region.value === 'UA', 'explicit default chart country');
  check(find('.home-chart-grid').dataset.snapshotId === 'fixture-ua-popular-001', 'exact shared chart snapshot');
  check(all('.home-chart-card').map(el=>el.value).join(',') === '1,3', 'server rank gaps preserved');
  check(all('.home-chart-card .card-title').map(el=>el.textContent).join('|') === 'North Star|City Lights', 'server rank order preserved');
  check(find('.home-charts-status').textContent.includes('Fixture chart feed'), 'chart data source shown');
  check(find('.home-charts-status').textContent.includes('Дані станом на'), 'source refresh timestamp shown');
  check(all('.home-chart-card img').length === 0, 'chart does not fetch images');
  check(all('.home-chart-link').length === 1, 'unknown source link is metadata only');
  checkGrid('.home-chart-grid',2,145*fontScale());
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
    check(!find('.home-charts-status'), 'empty state omits duplicate status');
    chartFailure='offline';
    await click(find('.home-charts-refresh'));
    await wait(()=>find('.home-chart-empty')?.textContent.includes('Не вдалося'));
    check(!find('.home-chart-grid'), 'failed refresh without cache keeps controls only');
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
    await click(find('.home-chart-global'));
    check(region.value==='GLOBAL' && all('.home-charts-tabs button')[0].getAttribute('aria-pressed')==='true','explicit switch to global popular');
    await click(find('.home-charts-refresh'));
    await wait(()=>find('.home-chart-grid')?.dataset.snapshotId === 'fixture-global-popular-001');
    check(!find('.home-chart-global'),'no redirect from global popular');
    await click(all('.home-charts-tabs button')[1]);
  }
  const home = find('.home-page');
  const main = find('.app-main');
  check(main.scrollWidth <= main.clientWidth + 1, 'no horizontal viewport scrolling');
  checkGrid('.home-featured-grid', 8, 155*fontScale());
  check(all('.featured-card .art-box').every(e => {const b=e.getBoundingClientRect();return b.width>=64&&b.width<=94&&Math.abs(b.width-b.height)<1;}), 'tasteful square cover size');
  check(all('.featured-card').every(el => {
    const mainBtn = find('.home-featured-main',el).getBoundingClientRect();
    const menu = find('.actions-menu-wrap',el).getBoundingClientRect();
    return separated(mainBtn,menu) && inside(menu,el.getBoundingClientRect()) && find('.home-featured-meta',el).getBoundingClientRect().width >= 56;
  }), 'play and track menu separated, metadata visible');
  check(all('.home-card-source').some(el => el.textContent === 'SoundCloud'), 'provider remains visible');
  check(all('.home-discovery').length === 1 && all('.genre-grid').length === 0, 'single default discovery pane');
  checkGrid('.curated-grid', CURATED_PLAYLISTS.length, 220*fontScale());
  check(all('.curated-card-rich').every(el => {
    const open = find('.home-curated-main',el).getBoundingClientRect(), play = find('.curated-play-btn',el).getBoundingClientRect();
    return separated(open,play) && inside(open,el.getBoundingClientRect()) && inside(play,el.getBoundingClientRect());
  }), 'curated play and browse actions separated');
  check(calls.requests.length === 0, 'no collection search at mount');
  checkHomeLayout();
  const modes = all('.home-discovery-switch button');
  await click(modes[1]);
  check(modes[1].getAttribute('aria-pressed') === 'true' && modes[0].getAttribute('aria-pressed') === 'false', 'genre mode selected');
  check(!find('.curated-grid') && !!find('.genre-grid'), 'other discovery mode hidden');
  checkGrid('.genre-grid', MUSIC_GENRES.length, 115*fontScale());
  check(calls.requests.length === 0, 'switching mode has no network calls');
  check(main.scrollWidth <= main.clientWidth + 1, 'genre mode no viewport overflow');
  await click(modes[0]);
  checkGrid('.curated-grid', CURATED_PLAYLISTS.length, 220*fontScale());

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
    check(calls.queue.every(call => call.continuous), 'Home launches continuous mixes');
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
    check(!all('.chip',list[0].parentElement).some(el=>el.textContent.trim()==='Радіо'),'song recommendations omit redundant radio filter');
    await click(buttonText(home,'Показати ще'));
    check(list[0].children.length === 12, 'similar list expand works');
    await click(buttonText(home,'Очистити'));
    check(calls.recent === 1, 'recent clearing remains available');
  }

  // Actual QueueDrawer in the verified layout, not a fake bounding box.
  await act(async()=>{window.__homePlayer.setQueueOpen(true);await sleep(350);});
  const drawer=find('.queue-drawer');
  check(drawer.classList.contains('open')&&getComputedStyle(drawer).visibility==='visible','queue drawer opened');
  if(innerWidth>590) {
    const homeBounds=find('.home-page').getBoundingClientRect(), db=drawer.getBoundingClientRect();
    check(homeBounds.right+8<=db.left+1,'queue never covers Home content in split mode');
    checkHomeLayout();
    const homeButton=find('.home-featured-main'), beforeClick=calls.play.length;
    const beforeBox=homeButton.getBoundingClientRect();
    await act(async()=>{homeButton.dispatchEvent(new MouseEvent('mousedown',{bubbles:true}));await sleep(10);});
    check(window.__homePlayer.queueOpen&&Math.abs(homeButton.getBoundingClientRect().left-beforeBox.left)<1,'Home mousedown cannot close drawer and move target');
    await click(homeButton);
    check(calls.play.length===beforeClick+1&&window.__homePlayer.queueOpen,'Home playback stays usable without obscuring/closing queue');
  } else {
    check(getComputedStyle(find('.app-main')).visibility==='hidden','narrow queue-only mode hides underlying Home');
    find('.home-featured-main').focus();
    check(document.activeElement!==find('.home-featured-main'),'narrow hidden Home controls cannot receive focus');
  }
  const beforeQueuePlay=calls.play.length;
  await click(find('.queue-item'));
  check(calls.play.length===beforeQueuePlay+1,'queue track action still works');
  const firstUid=window.__homePlayer.queue[0].uid;
  const down=find('.queue-item button[aria-label="Перемістити нижче"]') || find('.queue-item button[aria-label="Перемістити вниз"]') || find('.queue-item button');
  if(down) { await click(down);check(window.__homePlayer.queue[1]?.uid===firstUid,'queue reorder works'); }
  await act(async()=>{window.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',bubbles:true}));await sleep(350);});
  check(!window.__homePlayer.queueOpen&&getComputedStyle(find('.app-main')).visibility==='visible','Escape closes and restores Home');
  check(getComputedStyle(find('.queue-drawer')).visibility==='hidden','closed queue cannot be keyboard-focused');
  await act(async()=>{window.__homePlayer.setQueueOpen(true);await sleep(350);});
  await click(find('.queue-drawer button[aria-label="Закрити чергу"]') || find('.queue-drawer .row-icon-btn'));
  await act(async()=>sleep(350));
  check(!window.__homePlayer.queueOpen,'explicit queue close remains available');
  checkHomeLayout();

  await click(all('.home-discovery-switch button')[1]);
  const beforeRemount = calls.requests.length;
  await act(async () => { root.render(<main className="app-main"><p>Other route</p></main>); });
  await act(async () => { renderHome(); });
  check(!!find('.genre-grid') && !find('.curated-grid') && all('.home-discovery-switch button')[1].getAttribute('aria-pressed') === 'true', 'discovery choice survives route remount');
  check(calls.requests.length === beforeRemount, 'reopening Home does not fetch a collection');
  check(find('#home-charts-region').value === (window.__HOME_FULL ? 'GLOBAL' : 'UA') && all('.home-charts-tabs button')[window.__HOME_FULL ? 1 : 0].getAttribute('aria-pressed') === 'true', 'chart region and mode persist after navigation');

  // Loading tiles occupy exactly the same footprint, avoiding huge layout shifts.
  window.__homePlayer.featuredTracks = [];
  window.__homePlayer.feedLoading = true;
  await act(async () => { renderHome(); });
  checkGrid('.home-featured-grid', 8, 155*fontScale());
  check(find('.home-featured-grid').getAttribute('aria-busy') === 'true', 'loading state accessible');
  document.getElementById('report').textContent = 'PASS ' + checks.length + ': ' + checks.join('; ');
}
run().catch(err => { document.getElementById('report').textContent = 'FAIL after ' + checks.join('; ') + ': ' + (err?.stack || String(err)); });
