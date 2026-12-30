import assert from 'node:assert/strict';
import test from 'node:test';
import { createLocalSearchIndex } from '../src/utils/localSearch.ts';

function track(uid, title, artist, durationMs = 0) {
  return { uid, externalId: uid, title, artist, durationMs, source: 'local' };
}

const catalog = [
  track('live', 'Ніч над містом (Live)', 'Квітка'),
  track('other', 'Ніч над містом', 'Луна'),
  track('album', 'Ніч над містом', 'Квітка'),
  track('kyiv', 'Київ', 'Ґанок'),
  track('different', 'Киів', 'Інший'),
  track('accent', 'Café', 'Rêve'),
  track('apostrophe', 'Сузір’я', 'Дощ'),
  track('base', 'Solaris', 'Pulse'),
  track('long', 'Solaris', 'Ocean', 1_500_000),
  track('distractor', 'Official Audio', 'Pulse'),
];

function find(query, tracks = catalog, songsOnly = false) {
  return createLocalSearchIndex(tracks).search(query, songsOnly).map(r => r.track.uid);
}

test('combined artist/title keys outrank longer versions, partial or unordered tokens also work', () => {
  assert.equal(find('ніч над містом квітка')[0], 'album');
  assert.deepEqual(find('Квітка ніч над містом'), ['album', 'live']);
  assert.deepEqual(find('квітка ніч'), ['album', 'live']);
  assert.equal(find('міст квіт')[0], 'album');
  assert.deepEqual(find('ніч над містом live'), ['live']);
  assert.deepEqual(find('ніч над містом'), ['album', 'other', 'live']);
  assert.deepEqual(find('Solaris Pulse'), ['base']);
});

test('normalization preserves Ukrainian letters, scripts and word boundaries', () => {
  assert.deepEqual(find('Київ'.normalize('NFD')), ['kyiv']);
  assert.deepEqual(find('Киів'), ['different']);
  const names = [track('y', 'Й', ''), track('i', 'И', '')];
  assert.deepEqual(find('И\u0306', names), ['y']);
  const bands = [track('one', 'AC/DC', ''), track('two', 'ACDC', '')];
  assert.deepEqual(find('AC/DC', bands), ['one']);
  assert.deepEqual(find(' AC/DC,,  ', bands), ['one']);
  assert.deepEqual(find('ACDC', bands), ['two']);
  const short = [track('latin', 'ISS', ''), track('ua', 'ії', '')];
  assert.deepEqual(find('ISS', short), ['latin']);
  assert.deepEqual(find('ії', short), ['ua']);
  assert.deepEqual(find('ніч ніч', [track('x', 'Ніч', 'Тінь'), track('y', 'Ніч ніч', 'Тінь')]), ['y']);
  assert.deepEqual(find('東京', [track('jp', '夜の東京', '')]), ['jp']);
});

test('Latin accents and apostrophes use a separate tolerant match below strict', () => {
  assert.deepEqual(find('cafe reve'), ['accent']);
  assert.deepEqual(find('сузіря'), ['apostrophe']);
  const rows = [track('plain', 'Мята', ''), track('quote', 'М’ята', '')];
  assert.deepEqual(find("М'ята", rows), ['quote', 'plain']);
  assert.deepEqual(find('Мята', rows), ['plain', 'quote']);
});

test('layout and transliteration are alternatives, never replacements', () => {
  assert.deepEqual(find('rdsnrf', [...catalog, track('latin', 'rdsnrf', '')]), ['latin', 'album', 'live']);
  assert.deepEqual(find('іщдфкші'), ['base', 'long']);
  assert.deepEqual(find('kyyiv'), ['kyiv']);
  assert.ok(find('kyiv').includes('kyiv'));
  assert.equal(find('vyshneva khvylia zori soniachna iskra sadu',
    [track('ua', 'Вишнева Хвиля зорі', 'Сонячна Іскра саду')])[0], 'ua');
  assert.equal(find('ukb,jrf dt;f cntge ysxyf ,hfvf cdsnkf',
    [track('ua', 'Глибока Вежа степу', 'Нічна Брама світла')])[0], 'ua');
});

test('one bounded typo allowed, including transposition and deletion with context', () => {
  for (const term of ['solariz', 'soalris', 'solarisz', 'solris']) {
    assert.deepEqual(find(term), ['base', 'long']);
  }
  assert.deepEqual(find('wld ember ward', [track('wild', 'Wild Ember Ward', '')]), ['wild']);
  assert.deepEqual(find('solariz palse'), []);
  assert.deepEqual(find('solariz noise'), []);
  assert.deepEqual(find('wld', [track('wild', 'Wild', '')]), []);
  assert.deepEqual(find('  !!!  '), []);
});

test('source, exact object identity, IDs and songsOnly survive lookup and ties', () => {
  const first = catalog.find(t => t.uid === 'base');
  const tracks = [...catalog, first, { ...first, uid: 'remote', source: 'youtube' }];
  const index = createLocalSearchIndex(tracks);
  assert.deepEqual(find('Solaris', tracks, true), ['base']);
  assert.deepEqual(find('Solaris', tracks), ['base', 'long']);
  assert.equal(index.search('Solaris', true)[0].track, first);
  assert.deepEqual(find('Solaris', tracks.toReversed()), ['base', 'long']);
});
