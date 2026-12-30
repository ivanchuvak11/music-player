import React, { act, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import '../src/styles/app.css';
import { PlayerProvider, usePlayer } from '../src/state/PlayerContext';
import { TopGlassPill } from '../src/components/TopGlassPill';
import { BottomGlassDock } from '../src/components/BottomGlassDock';
import { QueueDrawer } from '../src/components/QueueDrawer';

const passed = [];
const check = (condition, label) => {
  if (!condition) throw Error(label);
  passed.push(label);
};

const rawItem = (externalId, title, artist, durationMs = 205_000) => ({
  externalId,
  title,
  artist,
  durationMs,
});

const SYNTHETIC_YT = [
  rawItem('sh_orig', 'Silent Harbor', 'Amber', 210_000),
  rawItem('sh_rem', 'Silent Harbor (Remastered 2024)', 'Amber - Topic', 210_000),
  rawItem('sh_vid', 'Amber - Silent Harbor (Official Video)', 'AmberVEVO', 215_000),
  rawItem('sh_beacon_rmx', 'Silent Harbor (Beacon Remix)', 'Beacon', 224_000),
  rawItem('nl_1', 'Northern Lights', 'Amber', 195_000),
  rawItem('tr_6', 'Velvet Horizon', 'Solstice', 201_000),
  rawItem('tr_7', 'Glass Meridian', 'Kestrel', 188_000),
  rawItem('tr_8', 'Paper Lanterns', 'Mirage', 214_000),
  rawItem('tr_9', 'Cobalt Rain', 'Vesper', 230_000),
  rawItem('tr_10', 'Autumn Static', 'Lumen', 199_000),
];

const SYNTHETIC_SC = [
  rawItem('sh_beacon_slow', 'Silent Harbor (Slowed)', 'Beacon', 240_000),
  rawItem('sc_12', 'Midnight Cedar', 'Northwind', 207_000),
  rawItem('sc_13', 'Solar Drift', 'Aether', 212_000),
  rawItem('sc_14', 'Echoes of Dawn', 'Cinder', 193_000),
];

let searchNetworkCalls = 0;

window.fetch = async (url) => {
  const parsed = new URL(String(url), 'http://127.0.0.1');
  const path = parsed.pathname;
  const q = (parsed.searchParams.get('q') || '').trim();

  if (path === '/api/health') return Response.json({ status: 'healthy' });
  if (path === '/api/radio/top' || path === '/api/radio/stations') return Response.json([]);
  if (path === '/api/radio/search') {
    searchNetworkCalls++;
    return Response.json([]);
  }
  if (path === '/api/youtube/search') {
    if (q === 'Silent Harbor' || q === 'Velvet') {
      searchNetworkCalls++;
      return Response.json(SYNTHETIC_YT);
    }
    return Response.json([]);
  }
  if (path === '/api/soundcloud/search') {
    if (q === 'Silent Harbor' || q === 'Velvet') {
      searchNetworkCalls++;
      return Response.json(SYNTHETIC_SC);
    }
    return Response.json([]);
  }
  return Response.json([]);
};

let latestPlayer = null;
function RealEntryShell() {
  latestPlayer = usePlayer();
  return (
    <>
      <div className="ambient-backdrop" />
      <TopGlassPill />
      <main className="app-main">
        <div data-testid="active-route">{latestPlayer.route}</div>
      </main>
      <BottomGlassDock />
      <Suspense fallback={null}>
        <QueueDrawer />
      </Suspense>
    </>
  );
}

window.IS_REACT_ACT_ENVIRONMENT = true;
const find = (sel) => document.querySelector(sel);
const findAll = (sel) => [...document.querySelectorAll(sel)];
const input = () => find('.pill-search input');
const wait = (ms = 380) => act(async () => new Promise((r) => setTimeout(r, ms)));

const type = (value) =>
  act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input(), value);
    input().dispatchEvent(new Event('input', { bubbles: true }));
  });

const pressKey = (target, code, extra = {}) =>
  act(async () => {
    target.dispatchEvent(
      new KeyboardEvent('keydown', { key: extra.key || code, code, bubbles: true, cancelable: true, ...extra }),
    );
  });

function verifyGeometry(tag) {
  const popover = find('.search-popover');
  const body = find('.search-popover-body');
  const dock = find('.bottom-dock');
  const pill = find('.top-pill');
  check(Boolean(popover && body && dock && pill), `${tag}: core surfaces rendered`);

  const popRect = popover.getBoundingClientRect();
  const dockRect = dock.getBoundingClientRect();
  const pillRect = pill.getBoundingClientRect();

  check(
    popRect.top >= pillRect.bottom - 2,
    `${tag}: search popover top (${Math.round(popRect.top)}) does not cover top pill (${Math.round(pillRect.bottom)})`,
  );
  check(
    popRect.bottom <= dockRect.top + 1,
    `${tag}: search popover bottom (${Math.round(popRect.bottom)}) does not overlap bottom dock top (${Math.round(dockRect.top)})`,
  );
  check(
    dockRect.bottom <= window.innerHeight + 1,
    `${tag}: bottom dock (${Math.round(dockRect.bottom)}) fits within viewport (${window.innerHeight})`,
  );
  check(
    getComputedStyle(body).overflowY === 'auto' && body.scrollHeight > body.clientHeight,
    `${tag}: search results body has controlled vertical scrolling (${body.scrollHeight} > ${body.clientHeight})`,
  );

  // Critical dock buttons must remain clickable (not occluded by search popover)
  const playBtn = find('.dock-play-btn');
  const queueBtn = find('.bottom-dock button[aria-label="Черга відтворення"]');
  for (const [name, btn] of [['dockPlay', playBtn], ['dockQueue', queueBtn]]) {
    check(Boolean(btn), `${tag}: ${name} exists`);
    const r = btn.getBoundingClientRect();
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    check(
      hit && (btn === hit || btn.contains(hit)),
      `${tag}: ${name} is directly clickable and not occluded`,
    );
  }
}

async function run() {
  localStorage.clear();
  const mode = window.__UX_MODE || 'full';
  const root = createRoot(find('#root'));
  await act(async () =>
    root.render(
      <PlayerProvider>
        <RealEntryShell />
      </PlayerProvider>,
    ),
  );
  await wait(80);

  // Guest state & compact nav accessible names (P1 + P2)
  check(latestPlayer.session === null, 'guest state active without credentials');
  const navButtons = findAll('.pill-nav-group .pill-nav-btn');
  check(navButtons.length === 3, 'three primary top nav buttons');
  for (const expected of ['Головна', 'Радіо', 'Медіа']) {
    const btn = navButtons.find((b) => b.getAttribute('aria-label') === expected);
    check(Boolean(btn), `nav button has accessible aria-label "${expected}"`);
    check((btn.textContent || '').trim().includes(expected), `nav button keeps accessible text "${expected}"`);
  }

  // Navigate to Radio first to prove track selection never resets route
  const radioBtn = navButtons.find((b) => b.getAttribute('aria-label') === 'Радіо');
  await act(async () => radioBtn.click());
  check(latestPlayer.route === 'radio', 'navigated to radio route');

  // Open search via Ctrl+K shortcut
  await pressKey(window, 'KeyK', { key: 'k', ctrlKey: true });
  check(Boolean(find('.search-popover')), 'Ctrl+K opens search workspace');

  // Type query and load synthetic results
  searchNetworkCalls = 0;
  await type('Silent Harbor');
  await wait(420);

  const initialCalls = searchNetworkCalls;
  check(initialCalls >= 2, `initial search fired source queries (got ${initialCalls})`);
  check(findAll('.search-row').length === SYNTHETIC_YT.length + SYNTHETIC_SC.length, 'all 14 synthetic rows rendered');

  // Verify non-overlapping viewport geometry
  verifyGeometry(`${window.innerWidth}x${window.innerHeight}`);

  if (mode === 'geometry') {
    return `PASS ${passed.length} geometry checks`;
  }

  // Scroll search body down and select a specific version by click (P0)
  const body = find('.search-popover-body');
  await act(async () => {
    body.scrollTop = 120;
    body.dispatchEvent(new Event('scroll', { bubbles: true }));
  });
  check(body.scrollTop > 80, `scrolled search list to ${body.scrollTop}px`);
  const savedScroll = body.scrollTop;

  const remasterRow = findAll('.search-row').find(
    (r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Remastered 2024)',
  );
  await act(async () => remasterRow.click());
  await wait(90);

  check(latestPlayer.currentTrack?.uid === 'youtube:sh_rem', 'exact clicked track ID started playing');
  check(latestPlayer.isPlaying === true, 'playback is active after track click');
  check(Boolean(find('.search-popover')), 'search workspace remains open after track selection');
  check(latestPlayer.route === 'radio', 'underlying route did not change on track selection');
  check(input().value === 'Silent Harbor', 'search query preserved after track selection');
  check(Math.abs(find('.search-popover-body').scrollTop - savedScroll) <= 2, 'scroll offset preserved on track click');
  check(searchNetworkCalls === initialCalls, 'zero new network requests fired on track click');
  check(
    remasterRow.classList.contains('playing') && remasterRow.getAttribute('aria-current') === 'true',
    'active track row is highlighted with .playing and aria-current="true"',
  );

  // Dedicated row Play/Pause toggles pause and resume without closing search or re-fetching
  const rowPlayPauseBtn = remasterRow.querySelector('.search-play-btn');
  check(Boolean(rowPlayPauseBtn), 'dedicated row play/pause button rendered');
  await act(async () => rowPlayPauseBtn.click());
  await wait(40);
  check(latestPlayer.isPlaying === false, 'row Play/Pause paused active track');
  await act(async () => rowPlayPauseBtn.click());
  await wait(40);
  check(latestPlayer.isPlaying === true, 'row Play/Pause resumed active track');
  check(searchNetworkCalls === initialCalls, 'zero network requests on row play/pause toggle');

  // Favorite & Manual Add-to-Queue & Actions Menu inside search row
  const rowButtons = [...remasterRow.querySelectorAll('button')];
  const queueAddBtn = rowButtons.find((b) => b.getAttribute('aria-label') === 'Додати в чергу');
  const likeBtn = rowButtons.find((b) => (b.getAttribute('aria-label') || '').includes('улюблен'));
  check(Boolean(queueAddBtn && likeBtn), 'manual queue and favorite buttons have Ukrainian aria-labels');

  await act(async () => likeBtn.click());
  check(likeBtn.getAttribute('aria-pressed') === 'true', 'favorite button updates aria-pressed="true"');

  // Manual Add to Queue on a version that was deduplicated out of auto-queue ('Silent Harbor' youtube:sh_orig)
  const origRow = findAll('.search-row').find(
    (r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor',
  );
  check(!latestPlayer.queue.some((t) => t.uid === 'youtube:sh_orig'), 'duplicate version excluded from automatic queue');
  const origRowQueueBtn = origRow.querySelector('button[aria-label="Додати в чергу"]');
  await act(async () => origRowQueueBtn.click());
  check(
    latestPlayer.queue.some((t) => t.uid === 'youtube:sh_orig' && t.isUserQueued),
    'manual Add to Queue inserts user-queued track without closing search',
  );

  const menuTrigger = origRow.querySelector('.actions-menu-wrap button');
  check(Boolean(menuTrigger), 'TrackActionsMenu trigger present');
  await act(async () => menuTrigger.click());
  await wait(40);
  check(Boolean(find('.actions-popover')), 'TrackActionsMenu popover opens over search');
  check(Boolean(find('.search-popover')), 'opening actions menu keeps search open');
  await act(async () => menuTrigger.click());
  await wait(40);

  // Rapid track switch via keyboard ArrowDown + Enter (P0)
  // activeIdx starts at -1; three ArrowDown presses reach index 2 (past index 1 youtube:sh_rem)
  await act(async () => input().focus());
  await pressKey(input(), 'ArrowDown');
  await pressKey(input(), 'ArrowDown');
  await pressKey(input(), 'ArrowDown');
  await pressKey(input(), 'Enter');
  await wait(80);
  check(latestPlayer.currentTrack?.uid !== 'youtube:sh_rem', 'Enter switched playback to keyboard-selected track');
  check(Boolean(find('.search-popover')), 'Enter track switch keeps search open');
  check(searchNetworkCalls === initialCalls, 'zero extra network requests on keyboard Enter switch');

  // Coexistence with QueueDrawer
  const dockQueueBtn = find('.bottom-dock button[aria-label="Черга відтворення"]');
  await act(async () => dockQueueBtn.click());
  await wait(80);
  check(Boolean(find('.queue-drawer')), 'QueueDrawer opens while search is active');
  check(dockQueueBtn.getAttribute('aria-expanded') === 'true', 'dock queue button reports aria-expanded="true"');
  await act(async () => dockQueueBtn.click());
  await wait(60);

  // Minimize via Escape and reopen via "Результати" pill preserving scroll, query, filter & 0 network calls
  const bodyBeforeClose = find('.search-popover-body');
  await act(async () => {
    bodyBeforeClose.scrollTop = 135;
    bodyBeforeClose.dispatchEvent(new Event('scroll', { bubbles: true }));
  });
  const scrollBeforeEscape = bodyBeforeClose.scrollTop;
  check(scrollBeforeEscape > 90, `scrolled search list to ${scrollBeforeEscape}px before Escape`);

  await pressKey(window, 'Escape', { key: 'Escape' });
  await wait(40);
  check(!find('.search-popover'), 'Escape minimizes search workspace');
  check(latestPlayer.route === 'radio', 'underlying route still radio after Escape');
  const reopenBtn = find('.search-resume-pill');
  check(Boolean(reopenBtn), 'reopen Results pill shown when search minimized with active query');

  await act(async () => reopenBtn.click());
  await wait(60);
  check(Boolean(find('.search-popover')), 'clicking Results pill reopens search workspace');
  check(input().value === 'Silent Harbor', 'query preserved after reopen');
  check(
    Math.abs(find('.search-popover-body').scrollTop - scrollBeforeEscape) <= 4,
    'scrollTop restored after reopen',
  );
  check(searchNetworkCalls === initialCalls, 'zero network requests when reopening preserved search session');

  // IME composition guard: typing during composition fires 0 network calls until compositionend
  await act(async () => {
    input().dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true }));
  });
  await type('Velvet');
  await wait(380);
  check(searchNetworkCalls === initialCalls, 'IME composition suppresses premature search requests');
  await act(async () => {
    input().dispatchEvent(new CompositionEvent('compositionend', { bubbles: true, data: 'Velvet' }));
  });
  await wait(420);
  check(searchNetworkCalls > initialCalls, 'IME compositionend commits search cleanly');

  // Offline handling
  const callsBeforeOffline = searchNetworkCalls;
  Object.defineProperty(navigator, 'onLine', { configurable: true, get: () => false });
  await act(async () => {
    window.dispatchEvent(new Event('offline'));
  });
  await wait(60);
  check(
    (find('.search-popover')?.textContent || '').includes('Немає мережі'),
    'offline mode displays clear Ukrainian offline status in search',
  );
  check(searchNetworkCalls === callsBeforeOffline, 'offline mode fires zero network calls');

  return `PASS ${passed.length} persistent UX & geometry checks`;
}

run().then(
  (msg) => {
    find('#report').textContent = msg;
  },
  (err) => {
    find('#report').textContent = `FAIL ${err?.message || err} after ${passed.length} checks`;
  },
);
