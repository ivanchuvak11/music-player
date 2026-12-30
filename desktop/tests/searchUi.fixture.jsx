import React, { act } from 'react';
import { createRoot } from 'react-dom/client';
import { TopGlassPill } from '../src/components/TopGlassPill';

const played = [], playedQueues = [], requests = [], passed = [];
const track = (title, id, artist = 'Field') => ({ title, artist, source: 'local', durationMs: 180000, uid: 'local:' + id, externalId: id });
const localTracks = [track('Amber', '1'), track('Amber Sky', '2')];
window.fixture = {
  route: 'home', localTracks, searchHistory: [], isLiked: () => false,
  playTrack: (item, queue) => { played.push(item); playedQueues.push(queue); }, saveSearchQuery: () => {},
};
window.fetch = (url, { signal }) => new Promise(resolve => {
  requests.push({ url, signal, answer: (body, status = 200) => resolve(Response.json(body, { status })) });
});
window.IS_REACT_ACT_ENVIRONMENT = true;
const check = (condition, label) => {
  if (!condition) throw Error(label);
  passed.push(label);
};
const find = selector => document.querySelector(selector);
const input = () => find('input');
const select = text => act(async () => [...document.querySelectorAll('button')].find(b => b.textContent.startsWith(text)).click());
const wait = () => act(async () => new Promise(resolve => setTimeout(resolve, 340)));
const type = value => act(async () => {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input(), value);
  input().dispatchEvent(new Event('input', { bubbles: true }));
});
const press = (key, el = input(), isComposing = false) => act(async () => {
  el.dispatchEvent(new KeyboardEvent('keydown', { bubbles: true, key, isComposing, cancelable: true }));
});

const root = createRoot(find('#root'));
async function run() {
  await act(async () => root.render(<TopGlassPill />));
  await act(async () => input().focus());
  await select('Локальні');
  await type('Amber');
  await wait();
  check(requests.length === 0, 'no local network');
  check(document.querySelectorAll('.search-row').length === 2, 'local hits');
  await press('Enter');
  check(played.length === 0, 'no implicit Enter');
  await press('ArrowDown');
  await press('ArrowDown');
  await type('Blue');
  await press('Enter');
  check(!find('.search-row') && !played.length, 'no stale selection');
  await type('Field Amber');
  check(find('.track-name')?.textContent === 'Amber', 'artist plus title');
  await select('Усі');
  check(find('.track-name')?.textContent === 'Amber', 'local during loading');
  await wait();
  const first = requests.slice();
  check(first.length > 0, 'remote started');
  await press('ArrowDown');
  await press('ArrowDown');
  await act(async () => first.find(r => r.url.includes('youtube')).answer([track('Online', '3')]));
  check(find('.kb-active .track-name')?.textContent === 'Amber Sky', 'focus survives partial results');
  check(document.querySelectorAll('.search-row').length === 3, 'partial visible');
  await press('Enter', find('.row-icon-btn'));
  check(!played.length, 'child key does not play row');
  await press('Enter');
  check(played.length === 1 && played[0] === localTracks[1], 'exact explicit selection');
  await act(async () => { input().blur(); input().focus(); });
  await select('SoundCloud');
  await type('Alpha');
  await wait();
  const old = requests.at(-1);
  await type('Beta');
  await type('Alpha');
  await wait();
  const current = requests.at(-1);
  check(old !== current && old.signal.aborted, 'ABA cancelled');
  await act(async () => current.answer([track('Current', '4')]));
  await act(async () => old.answer([track('Stale', '5')]));
  check(find('.track-name')?.textContent === 'Current', 'ABA latest wins');
  await select('Пісні');
  await type('Other');
  check([...document.querySelectorAll('.chip')].some(el => el.textContent === 'Усі + мікси'), 'explicit filter survives edits');
  await wait();
  await act(async () => requests.at(-1).answer({}, 429));
  check(!document.body.textContent.includes('Нічого не знайдено') && document.body.textContent.includes('Ліміт'), 'rate failure is not empty');
  const before = requests.length;
  await act(async () => input().dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true })));
  await type('Draft');
  await wait();
  await press('Enter', input(), true);
  check(requests.length === before && played.length === 1, 'IME draft suppressed');
  await type('Committed');
  await act(async () => input().dispatchEvent(new CompositionEvent('compositionend', { bubbles: true })));
  await wait();
  check(requests.length === before + 1 && requests.at(-1).url.includes('Committed'), 'IME one committed request');
  await select('Локальні');
  await wait();
  check(requests.at(-1).signal.aborted && requests.length === before + 1, 'scope cancels online');
  await type('Amber');
  await select('Усі');
  await wait();
  const batch = requests.slice(before + 1);
  await act(async () => batch.forEach(r => r.answer([], r.url.includes('youtube') ? 504 : 200)));
  check(find('.track-name')?.textContent === 'Amber' && document.body.textContent.includes('Час очікування'), 'timeout keeps local visible');
  const count = requests.length;
  await select('Повторити');
  await wait();
  check(requests.length === count + 1 && requests.at(-1).url.includes('youtube'), 'retry failed source only');
  await act(async () => requests.at(-1).answer([track('Newest', '6')]));
  check(!document.body.textContent.includes('Час очікування') &&
    [...document.querySelectorAll('.track-name')].at(-1).textContent === 'Newest', 'retry replaces failure');
  await act(async () => [...document.querySelectorAll('.search-row')].at(-1).click());
  check(played.length === 2 && played[1].uid === 'youtube:6', 'explicit click forwards visible provider ID');
  await type('Ambe');
  await wait();
  const pending = requests.at(-1);
  const onlineCount = requests.length;
  const setNetwork = async online => {
    Object.defineProperty(navigator, 'onLine', { value: online, configurable: true });
    await act(async () => window.dispatchEvent(new Event(online ? 'online' : 'offline')));
    await wait();
  };
  await setNetwork(false);
  await act(async () => pending.answer([track('Expired', '7')]));
  check(pending.signal.aborted && requests.length === onlineCount, 'offline stops requests');
  check(document.querySelectorAll('.search-row').length === 2 &&
    document.body.textContent.includes('Немає мережі'), 'offline keeps only local rows');
  await setNetwork(true);
  check(requests.length === onlineCount + 3 && !document.body.textContent.includes('Expired'), 'reconnect starts fresh requests');
  window.fixture.localTracks = Array.from({ length: 40 }, (_, i) => track('Amber', String(i)));
  await act(async () => root.render(<TopGlassPill />));
  const firstLocal = find('.search-row');
  await act(async () => requests.slice(onlineCount).forEach(r => r.answer(r.url.includes('/radio/')
    ? [{ stationId: 'R1', name: 'Station' }]
    : [track('Online', '8')])));
  check(firstLocal === find('.search-row') &&
    ['youtube', 'soundcloud', 'radio'].every(source => find('.search-row .src-' + source)),
    'large local library keeps first row and leaves room for all requested sources');

  // Verify search UI keeps all versions visible while queued playback deduplicates duplicates/remasters/remixes
  // and still preserves distinct artists' tracks with Slowed or self-named Remix tags
  window.fixture.localTracks = [
    track('Silent Harbor', 'sh1', 'Amber'),
    track('Silent Harbor (Remastered 2024)', 'sh2', 'Amber - Topic'),
    track('Amber - Silent Harbor (Beacon Remix)', 'sh3', 'Beacon'),
    track('Silent Harbor (Slowed)', 'sh4', 'Beacon'),
    track('Silent Harbor (Beacon Remix)', 'sh5', 'Beacon'),
    track('Silent Harbor Sky', 'sh6', 'Amber'),
  ];
  await act(async () => root.render(<TopGlassPill />));
  await select('Локальні');
  await type('Silent Harbor');
  const dupRows = [...document.querySelectorAll('.search-row')];
  check(dupRows.length === 6, 'search keeps all versions visible');
  const remasterRow = dupRows.find(r => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Remastered 2024)');
  await act(async () => remasterRow.click());
  const queuedUids = (playedQueues.at(-1) || []).map(t => t.uid);
  check(
    played.at(-1)?.uid === 'local:sh2' &&
      queuedUids[0] === 'local:sh2' &&
      !queuedUids.includes('local:sh1') &&
      !queuedUids.includes('local:sh3') &&
      queuedUids.includes('local:sh4') &&
      queuedUids.includes('local:sh6'),
    'search queue keeps selected version ID and distinct artists without duplicates',
  );
  if (window.scenarios.length) await replay(window.scenarios);
}

// Run the supplied event order against the mounted component. A submit represents
// a completed debounce. Real debounce timing is covered separately in run().
async function replay(scenarios) {
  const counts = {};
  const timers = new Map();
  const schedule = window.setTimeout.bind(window);
  const cancel = window.clearTimeout.bind(window);
  let timerId = 0;
  window.setTimeout = (fn, delay, ...args) => {
    if (delay !== 300) return schedule(fn, delay, ...args);
    timers.set(--timerId, fn);
    return timerId;
  };
  window.clearTimeout = id => { if (!timers.delete(id)) cancel(id); };
  const flush = () => {
    const callbacks = [...timers.values()];
    timers.clear();
    callbacks.forEach(fn => fn());
  };
  for (const { family, events, scenario_id } of scenarios) {
    const expect = ok => { if (!ok) throw Error(scenario_id); };
    played.length = requests.length = 0;
    window.fixture.localTracks = [];
    const render = () => root.render(<TopGlassPill key={scenario_id} />);
    act(() => { render(); });
    act(() => { input().focus(); });
    const calls = new Map();
    let local = [];
    let focus;
    for (const event of events) {
      const { query, items, epoch, source } = event;
      switch (event.event) {
        case 'composition_start':
          await act(async () => input().dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true })));
          break;
        case 'draft_edit':
          await type(query);
          flush();
          expect(!requests.length);
          break;
        case 'composition_end':
          await type(query);
          await act(async () => input().dispatchEvent(new CompositionEvent('compositionend', { bubbles: true })));
          flush();
          expect(requests.length === 2 && requests.every(r => new URL(r.url).searchParams.get('q') === query));
          break;
        case 'enter':
          await press('Enter', input(), event.composing);
          expect(!played.length && requests.length === (event.composing ? 0 : 2));
          break;
        case 'submit': {
          const from = requests.length;
          await type(query);
          flush();
          for (const r of requests.slice(from)) calls.set(epoch + ':mock_' + new URL(r.url).pathname.split('/')[2], r);
          break;
        }
        case 'change_scope':
          await select('Локальні');
          flush();
          expect(requests.length === 2 && requests.every(r => r.signal.aborted));
          break;
        case 'local_response':
        case 'source_response':
        case 'source_timeout':
        case 'source_empty':
        case 'source_auth_required':
        case 'source_rate_limited': {
          if (source === 'local' || event.event === 'local_response') {
            local = items.map(id => track(input().value, id));
            window.fixture.localTracks = local;
            act(() => { render(); });
            expect(document.querySelectorAll('.search-row').length === local.length);
            break;
          }
          const status = { source_timeout: 504, source_rate_limited: 429, source_auth_required: 401 }[event.event] ?? 200;
          const call = calls.get(epoch + ':' + source);
          await act(async () => call.answer((items ?? []).map(id => track(id, id)), status));
          if (family === 'scope_change' || (family === 'query_aba' && epoch === 1)) {
            expect(call.signal.aborted && !find('.search-row'));
          }
          if (family === 'query_aba' && epoch === 3) expect(find('.track-name')?.textContent === items[0]);
          if (family === 'selection_focus') expect(find('.kb-active') === focus && !played.length);
          break;
        }
        case 'focus_or_press':
          for (let i = 0; i <= local.findIndex(t => t.externalId === event.item_id); i++) await press('ArrowDown');
          focus = find('.kb-active');
          expect(focus);
          break;
        case 'activate_explicit_play':
          await press('Enter');
          expect(played.length === 1 && played[0] === local.find(t => t.externalId === event.item_id));
          break;
        case 'retry_before_allowed':
        case 'user_retry':
          flush();
          expect(requests.length === 2 && !document.body.textContent.includes('Повторити'));
          break;
        default: throw Error('Unsupported event ' + event.event);
      }
    }
    const text = document.body.textContent;
    if (family === 'rate_auth') expect(text.includes('Ліміт') && text.includes('Потрібен доступ') && !text.includes('Нічого не знайдено'));
    if (family === 'timeout_partial') {
      expect(find('.search-row') && text.includes('Час очікування') && !text.includes('Нічого не знайдено'));
      await select('Повторити');
      flush();
      expect(requests.length === 3 && requests.at(-1).url.includes('youtube'));
    }
    if (family === 'scope_change') expect(requests.length === 2 && find('.chip.active').textContent.startsWith('Локальні'));
    counts[family] = (counts[family] ?? 0) + 1;
  }
  passed.push('replayed ' + scenarios.length + ' scenarios ' + JSON.stringify(counts));
}
const report = text => { find('#report').textContent = text; };
run().then(() => report('PASS ' + passed.length + ' ' + passed.join(', ')))
  .catch(err => report('FAIL ' + err.message + ' after ' + passed.length + ' checks'));
