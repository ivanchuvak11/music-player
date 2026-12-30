import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildSearchIntent,
  mergeRankedGroups,
  rankAndFilterTracks,
  scoreTrack,
} from '../src/utils/smartSearch.ts';

function card(uid, title, source = 'youtube', durationMs = 180_000) {
  return { uid, externalId: uid, title, artist: 'Pulse', source, durationMs };
}

test('songsOnly stays strict even when every card is excluded or intent suggests mixes', () => {
  const cards = [
    card('1', 'Solaris', 'youtube', 0),
    card('2', 'Solaris', 'soundcloud', 900_001),
    card('3', 'Solaris Playlist', 'youtube', 720_000),
    card('4', 'Solaris', 'radio', 0),
  ];
  for (const q of ['Solaris', 'Solaris mix']) {
    const intent = buildSearchIntent(q);
    assert.deepEqual(rankAndFilterTracks(cards, intent, true), []);
    assert.deepEqual(rankAndFilterTracks(cards, intent, false).map(r => r.track), cards);
  }
});

test('source-native order and the original cards survive search', () => {
  for (const source of ['youtube', 'soundcloud', 'radio']) {
    const cards = [card('1', 'Other', source), card('2', 'Solaris', source)];
    const rows = rankAndFilterTracks(cards, buildSearchIntent('Solaris'), false);
    assert.equal(rows.length, 2);
    assert.equal(rows[0].track, cards[0]);
    assert.equal(rows[1].track, cards[1]);
  }
});

test('unrelated official titles get no relevance boost from length or script', () => {
  const other = card('1', 'Other (Official Audio)');
  assert.ok(scoreTrack(other, buildSearchIntent('Квітка')) <= 0);
});

test('merge keeps distinct source IDs and versions, with no round-robin promotion', () => {
  const first = card('1', 'Solaris');
  const live = card('2', 'Solaris (Live)');
  const other = card('1', 'Solaris', 'soundcloud');
  const ranked = (track, score) => ({ track, score });
  const groups = [
    [ranked(first, 100), ranked(live, 90), ranked(first, 100)],
    [ranked(other, 1)],
  ];
  assert.deepEqual(mergeRankedGroups(groups), [first, live, other]);
  assert.deepEqual(mergeRankedGroups(groups, 2), [first, live]);
  assert.deepEqual(mergeRankedGroups(groups, 0), []);
});

test('a regular artist or song query reaches providers intact', () => {
  const intent = buildSearchIntent('  Квітка Ніч над містом  ');
  assert.equal(intent.ytQuery, 'Квітка Ніч над містом');
  assert.equal(intent.scQuery, intent.ytQuery);
  assert.equal(intent.radioQuery, intent.ytQuery);
  assert.equal(buildSearchIntent('Японська музика').radioCountry, 'JP');
});
