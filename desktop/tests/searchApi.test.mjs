import test, { afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { apiFetch } from '../src/api/client.ts';
import { searchAllSources } from '../src/api/musicApi.ts';

const realFetch = globalThis.fetch;
globalThis.window = { setTimeout, clearTimeout };
afterEach(() => {
  globalThis.fetch = realFetch;
  window.setTimeout = setTimeout;
});

function slowBody() {
  const headers = Promise.withResolvers();
  globalThis.fetch = async (_, { signal }) => {
    headers.resolve(signal);
    const read = () => new Promise((resolve, reject) => {
      const timer = setTimeout(() => resolve('[]'), 80);
      signal.addEventListener('abort', () => {
        clearTimeout(timer);
        reject(signal.reason);
      }, { once: true });
    });
    return { status: 200, ok: true, text: read };
  };
  return headers.promise;
}

test('cancelling a search interrupts a body after headers arrive', async () => {
  const headers = slowBody();
  const controller = new AbortController();
  const result = apiFetch('/api/youtube/search', { signal: controller.signal });
  const signal = await headers;
  controller.abort();
  await assert.rejects(result, { name: 'AbortError' });
  assert.equal(signal.aborted, true);
});

test('search deadline stays active until the body is consumed', async () => {
  slowBody();
  window.setTimeout = fn => setTimeout(fn, 5);
  await assert.rejects(apiFetch('/api/radio/search', {
    signal: new AbortController().signal,
  }), { name: 'TimeoutError' });
});

test('scope limits requests before any provider is started', async () => {
  const paths = [];
  globalThis.fetch = async url => {
    paths.push(new URL(url).pathname);
    return Response.json([]);
  };
  await searchAllSources('needle', { scope: 'local' });
  await searchAllSources('needle', { scope: 'radio', songsOnly: true });
  await searchAllSources('   ');
  assert.deepEqual(paths, []);
  await searchAllSources('needle', { scope: 'soundcloud' });
  assert.deepEqual(paths, ['/api/soundcloud/search']);
  paths.length = 0;
  await searchAllSources('needle', { songsOnly: true });
  assert.deepEqual(paths.sort(), ['/api/soundcloud/search', '/api/youtube/search']);
});

test('a hard song filter applies to both progressive and final API results', async () => {
  globalThis.fetch = async () => Response.json([{ externalId: '1', title: 'Long mix', durationMs: 3600000 }]);
  const updates = [];
  const result = await searchAllSources('long mix', { songsOnly: true, onProgress: update => updates.push(update) });
  assert.deepEqual(result.youtube, []);
  assert.deepEqual(result.soundcloud, []);
  assert.deepEqual(updates.map(e => e.state), ['empty', 'empty']);
});

test('non-search callers retain the existing untyped HTTP error and localized message', async () => {
  globalThis.fetch = async () => Response.json({ message: 'Not found' }, { status: 404 });
  await assert.rejects(apiFetch('/api/example'), err =>
    err.constructor === Error && err.message === 'Не знайдено на сервері.');
});

test('fast cards appear before a slow source, failure is distinct from empty', async () => {
  const slow = Promise.withResolvers();
  const events = [];
  globalThis.fetch = async url => {
    if (url.includes('/radio/')) return slow.promise;
    if (url.includes('/soundcloud/')) return Response.json({}, { status: 429 });
    return Response.json([{ externalId: '17', title: 'Needle', artist: 'Field' }]);
  };
  const done = searchAllSources('needle', { onProgress: event => events.push(event) });
  await new Promise(resolve => setImmediate(resolve));
  const early = events.slice();
  slow.resolve(Response.json([]));
  const result = await done;
  assert.equal(early.find(e => e.source === 'youtube')?.tracks[0].uid, 'youtube:17');
  assert.equal(early.find(e => e.source === 'soundcloud')?.issue, 'rate');
  assert.equal(events.find(e => e.source === 'radio')?.state, 'empty');
  assert.equal(result.youtube[0], early.find(e => e.source === 'youtube').tracks[0]);
});

test('cancelled sessions never publish, even if transport ignores abort', async () => {
  const controller = new AbortController();
  const pending = Promise.withResolvers();
  const updates = [];
  const signals = [];
  globalThis.fetch = async (_, { signal }) => {
    signals.push(signal);
    return pending.promise;
  };
  const result = searchAllSources('needle', {
    scope: 'youtube', signal: controller.signal, onProgress: event => updates.push(event),
  });
  controller.abort();
  pending.resolve(Response.json([{ externalId: '42', title: 'stale' }]));
  await result;
  assert.deepEqual(signals.map(s => s.aborted), [true]);
  assert.deepEqual(updates, []);
});

test('country radio keeps the successful half and reports the other error', async () => {
  const events = [];
  globalThis.fetch = async url => url.includes('by-country')
    ? Response.json([{ stationId: '7', name: 'Local test' }])
    : Response.json({}, { status: 401 });
  await searchAllSources('українська музика', { scope: 'radio', onProgress: e => events.push(e) });
  assert.equal(events.length, 1);
  assert.equal(events[0].issue, 'auth');
  assert.equal(events[0].tracks[0].uid, 'radio:7');
});

test('invalid payloads do not create playable rows or false successful empties', async () => {
  for (const data of [null, { items: [] }, [{ title: 'missing id' }], [{ externalId: '3', title: {} }]]) {
    globalThis.fetch = async () => Response.json(data);
    const events = [];
    await searchAllSources('needle', { scope: 'youtube', onProgress: e => events.push(e) });
    assert.equal(events[0]?.state, 'error');
    assert.equal(events[0]?.issue, 'invalid');
  }
});
