// node tests/localSearch.bench.mjs <unpacked music-search-benchmark-5x directory> dev|holdout
// Offline metadata projection only. No live provider, account, playback, or UI.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import assert from 'node:assert/strict';
import { createLocalSearchIndex } from '../src/utils/localSearch.ts';

const [, , dir, split] = process.argv;
assert(dir && ['dev', 'holdout'].includes(split));
const read = name => readFileSync(join(dir, name + '_' + split + '.jsonl'), 'utf8')
  .trim().split(/\r?\n/).map(line => JSON.parse(line));

const catalog = read('catalog');
const queries = read('queries');
assert(catalog.every(row => row.is_synthetic));
const tracks = catalog.filter(row => row.resource_type === 'track' && row.playable && row.availability === 'available');
const byId = new Map(tracks.map(t => [t.item_id, t]));
const project = t => ({
  uid: t.opaque_id, source: 'local', title: t.title, artist: t.artist,
  durationMs: t.duration_seconds * 1000,
});
const start = performance.now();
const all = createLocalSearchIndex(tracks.map(project));
const local = createLocalSearchIndex(tracks.filter(t => t.source === 'local').map(project));
const buildMs = performance.now() - start;
const results = [];
const durations = [];
for (const q of queries) {
  // The player has no structured version, activity or resource-type facets.
  if (!['exact', 'typo', 'layout', 'translit', 'unicode', 'local'].includes(q.category)) continue;
  const localOnly = q.filters.availability_scope === 'local_only';
  const index = localOnly ? local : all;
  const before = performance.now();
  const found = index.search(q.query).slice(0, 50).map(r => r.track.uid);
  durations.push(performance.now() - before);
  const candidates = q.candidate_ids.map(id => byId.get(id)).filter(t => t && (!localOnly || t.source === 'local'));
  const ranked = createLocalSearchIndex(candidates.map(project)).search(q.query).map(r => r.track.uid);
  results.push({ q, found, ranked });
}

// Read labels only after all queries have been evaluated.
const labels = new Map(read('qrels').map(r => [r.query_id, r.grade3_item_ids.map(id => byId.get(id)?.opaque_id)]));
const counts = {};
for (const { q, found, ranked } of results) {
  const targets = labels.get(q.query_id);
  assert(targets.length === 1 && targets[0]);
  for (const key of [q.category, 'total']) {
    const row = counts[key] ??= { n: 0, rankHit1: 0, hit1: 0, hit5: 0, recall50: 0, rr10: 0 };
    row.n++;
    const rank = found.indexOf(targets[0]) + 1;
    if (ranked[0] === targets[0]) row.rankHit1++;
    if (rank === 1) row.hit1++;
    if (rank && rank <= 5) row.hit5++;
    if (rank) row.recall50++;
    if (rank && rank <= 10) row.rr10 += 1 / rank;
  }
}
durations.sort((a, b) => a - b);
for (const row of Object.values(counts)) {
  row.mrr10 = +(row.rr10 / row.n).toFixed(4);
  delete row.rr10;
}
console.log({ split, queries: queries.length, tracks: tracks.length, buildMs, p95Ms: durations[Math.ceil(.95 * durations.length) - 1] });
console.table(counts);
