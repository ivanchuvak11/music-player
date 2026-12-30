import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildCompositionSignature,
  buildSearchPlaybackQueue,
  filterAutoplayTracksAgainstExisting,
  isSameComposition,
} from '../src/utils/playbackQueue.ts';
import { filterSimilarAndAutoplayCandidates } from '../src/utils/musicDiscovery.ts';

function track(uid, title, artist, source = 'youtube', durationMs = 200_000) {
  return {
    uid: `${source}:${uid}`,
    externalId: uid,
    title,
    artist,
    source,
    durationMs,
    artworkUrl: null,
    streamUrl: '',
  };
}

test('preserves selected version & exact ID while removing duplicates, remasters, clips, remixes and reuploads', () => {
  const original = track('yt_orig', 'Bohemian Rhapsody', 'Queen', 'youtube', 355_000);
  const remasterDash = track('yt_rem1', 'Bohemian Rhapsody - Remastered 2011', 'Queen - Topic', 'youtube', 355_000);
  const video = track('yt_vid', 'Queen - Bohemian Rhapsody (Official Video Remastered)', 'Queen Official', 'youtube', 360_000);
  const reupload = track('yt_reup', 'Queen – Bohemian Rhapsody [HD 1080p] | Lyrics', '7clouds', 'youtube', 354_000);
  const selectedRemix = track('sc_rmx', 'Queen - Bohemian Rhapsody (Club Remix)', 'Queen', 'soundcloud', 280_000);
  const slowedChannel = track('yt_slow', 'Bohemian Rhapsody (Slowed + Reverb)', 'Slowed + Reverb', 'youtube', 400_000);
  const slowedAttributed = track('yt_slow2', 'Queen - Bohemian Rhapsody (Slowed + Reverb)', 'PLAYYYPRETEND', 'youtube', 401_000);
  const nextSong = track('yt_next1', 'Another One Bites the Dust', 'Queen', 'youtube', 215_000);
  const nextSongDup = track('sc_next1', 'Queen - Another One Bites the Dust (2011 Remaster)', 'RockArchive', 'soundcloud', 216_000);
  const thirdSong = track('yt_next2', 'We Will Rock You', 'Queen', 'youtube', 122_000);

  const searchResults = [
    original,
    remasterDash,
    video,
    reupload,
    selectedRemix,
    slowedChannel,
    slowedAttributed,
    nextSong,
    nextSongDup,
    thirdSong,
  ];

  // Search results themselves remain completely untouched (all versions stay available)
  const queue = buildSearchPlaybackQueue(searchResults, selectedRemix);
  assert.equal(searchResults.length, 10);

  // Selected version and exact ID are preserved at index 0, followed only by distinct compositions
  assert.deepEqual(
    queue.map((t) => t.uid),
    ['soundcloud:sc_rmx', 'youtube:yt_next1', 'youtube:yt_next2'],
  );
  assert.equal(queue[0], selectedRemix);
});

test('handles VEVO, attributed remixers, swapped Title - Artist, dashless reupload and cross-script Ukrainian', () => {
  const weekndOrig = track('w1', 'Blinding Lights', 'The Weeknd');
  const weekndVevo = track('w2', 'Blinding Lights (Official Audio)', 'TheWeekndVEVO');
  const tiestoAttributedTitle = track('w3', 'The Weeknd - Blinding Lights (Tiësto Remix)', 'Tiësto');
  const tiestoAttributedArtist = track('w3b', 'Blinding Lights (Tiësto Remix)', 'The Weeknd, Tiësto');
  const swapped = track('w4', 'Blinding Lights - The Weeknd (Lyrics)', 'MusicVault');
  const dashless = track('w5', 'The Weeknd Blinding Lights slowed', 'user_987654');
  const fileExt = track('w6', 'The Weeknd - Blinding Lights.mp3', '<unknown>', 'local');

  for (const variant of [
    weekndVevo,
    tiestoAttributedTitle,
    tiestoAttributedArtist,
    swapped,
    dashless,
    fileExt,
  ]) {
    assert.equal(
      isSameComposition(weekndOrig, variant),
      true,
      `Expected same composition for: ${variant.title} (${variant.artist})`,
    );
  }

  const oeOrig = track('oe1', 'Обійми', 'Океан Ельзи');
  const oeClip = track('oe2', 'Обійми (Official Video)', 'Okean Elzy');
  assert.equal(isSameComposition(oeOrig, oeClip), true);

  const kazkaOrig = track('kz1', 'ПЛАКАЛА', 'KAZKA');
  const kazkaRmx = track('kz2', 'Plakala (Remix)', 'KAZKA');
  assert.equal(isSameComposition(kazkaOrig, kazkaRmx), true);
});

test('regression #1: does not collapse another artist slowed or self-named remix without reliable origin proof', () => {
  const amberOriginal = track('sh_amber', 'Silent Harbor', 'Amber', 'youtube', 210_000);
  const beaconSlowed = track('sh_beacon_slow', 'Silent Harbor (Slowed)', 'Beacon', 'soundcloud', 245_000);
  const beaconSelfRemix = track('sh_beacon_rmx', 'Silent Harbor (Beacon Remix)', 'Beacon', 'youtube', 230_000);
  const archiveHomonym = track('sh_archive', 'Silent Harbor', 'Archive', 'youtube', 215_000);

  // Another artist's track with Slowed / self-named Remix tag has no proof it came from Amber
  assert.equal(isSameComposition(amberOriginal, beaconSlowed), false);
  assert.equal(isSameComposition(amberOriginal, beaconSelfRemix), false);
  assert.equal(isSameComposition(amberOriginal, archiveHomonym), false);

  // Unattributed remix artist alone is also insufficient without original artist attribution
  assert.equal(
    isSameComposition(
      track('bl_w', 'Blinding Lights', 'The Weeknd'),
      track('bl_t', 'Blinding Lights (Tiësto Remix)', 'Tiësto'),
    ),
    false,
  );

  // Meanwhile, genuine versions/remasters/attributed remixes of Amber's Silent Harbor MUST still collapse
  const genuineAmberVariants = [
    track('sh_a_rem', 'Silent Harbor (Remastered 2024)', 'Amber - Topic'),
    track('sh_a_vid', 'Amber - Silent Harbor (Official Video)', 'AmberVEVO'),
    track('sh_a_slow', 'Silent Harbor (Slowed)', 'Amber'),
    track('sh_a_rmx1', 'Silent Harbor (Beacon Remix)', 'Amber'),
    track('sh_a_rmx2', 'Amber - Silent Harbor (Beacon Remix)', 'Beacon'),
    track('sh_a_rmx3', 'Silent Harbor (Beacon Remix)', 'Amber & Beacon'),
    track('sh_a_agg', 'Silent Harbor (Slowed + Reverb)', 'Slowed + Reverb'),
  ];
  for (const variant of genuineAmberVariants) {
    assert.equal(
      isSameComposition(amberOriginal, variant),
      true,
      `Expected same composition for genuine variant: ${variant.title} (${variant.artist})`,
    );
  }

  // Queue built from search keeps Amber's selected track AND Beacon's separate song
  const queueWithSlowed = buildSearchPlaybackQueue(
    [amberOriginal, genuineAmberVariants[0], genuineAmberVariants[4], beaconSlowed],
    amberOriginal,
  );
  assert.deepEqual(
    queueWithSlowed.map((t) => t.uid),
    ['youtube:sh_amber', 'soundcloud:sh_beacon_slow'],
  );

  const queueWithBeaconRemix = buildSearchPlaybackQueue(
    [amberOriginal, genuineAmberVariants[1], beaconSelfRemix],
    amberOriginal,
  );
  assert.deepEqual(
    queueWithBeaconRemix.map((t) => t.uid),
    ['youtube:sh_amber', 'youtube:sh_beacon_rmx'],
  );
});

test('never merges distinct songs that only share a title, similar artist, sequel marker, or prefix', () => {
  const adeleHello = track('h1', 'Hello', 'Adele', 'youtube', 295_000);
  const lionelHello = track('h2', 'Hello', 'Lionel Richie', 'youtube', 249_000);
  const solveigHello = track('h3', 'Hello', 'Martin Solveig', 'youtube', 281_000);
  const adeleSlowed = track('h4', 'Hello (Slowed + Reverb)', 'Adele', 'youtube', 320_000);
  const solveigClub = track('h5', 'Hello (Club Remix)', 'Martin Solveig', 'youtube', 310_000);

  assert.equal(isSameComposition(adeleHello, lionelHello), false);
  assert.equal(isSameComposition(adeleHello, solveigHello), false);
  assert.equal(isSameComposition(adeleSlowed, lionelHello), false);
  assert.equal(isSameComposition(adeleHello, solveigClub), false);

  // Same title + 1-second duration difference by different artists must stay separate
  const eminemMonster = track('m1', 'Monster', 'Eminem', 'youtube', 250_000);
  const idMonster = track('m2', 'Monster', 'Imagine Dragons', 'youtube', 249_000);
  assert.equal(isSameComposition(eminemMonster, idMonster), false);

  // Similar artist names must NOT collapse
  assert.equal(isSameComposition(track('a1', 'Fire', 'Sam'), track('a2', 'Fire', 'Sam Smith')), false);
  assert.equal(isSameComposition(track('a3', 'Stay', 'Chris'), track('a4', 'Stay', 'Chris Brown')), false);

  // Sequels / parts / title prefixes / distinct Ukrainian letters must NOT collapse
  assert.equal(
    isSameComposition(track('u1', 'The Unforgiven', 'Metallica'), track('u2', 'The Unforgiven II', 'Metallica')),
    false,
  );
  assert.equal(
    isSameComposition(
      track('p1', 'Another Brick in the Wall, Pt. 1', 'Pink Floyd'),
      track('p2', 'Another Brick in the Wall, Pt. 2', 'Pink Floyd'),
    ),
    false,
  );
  assert.equal(
    isSameComposition(track('f1', 'Amber', 'Field'), track('f2', 'Amber Sky', 'Field')),
    false,
  );
  assert.equal(
    isSameComposition(track('ua1', 'Ніч над містом (Live)', 'Квітка'), track('ua2', 'Ніч над містом', 'Луна')),
    false,
  );
  assert.equal(
    isSameComposition(track('ua3', 'Київ', 'Ґанок'), track('ua4', 'Киів', 'Ґанок')),
    false,
  );

  // Leading words like "Live" in song titles must not be stripped away
  assert.equal(
    isSameComposition(track('o1', 'Live Forever', 'Oasis'), track('o2', 'Forever', 'Oasis')),
    false,
  );

  // Generic filenames with unknown artist should not merge unrelated local recordings
  assert.equal(
    isSameComposition(track('loc1', 'Track 01', '<unknown>', 'local'), track('loc2', 'Track 01', '<unknown>', 'local')),
    false,
  );
  assert.equal(buildCompositionSignature('<unknown>', 'Track 01'), '');
});

test('keeps distinct songs sharing numeric external ID across different sources', () => {
  const yt123 = track('123', 'Silent Harbor', 'Amber', 'youtube', 200_000);
  const sc123 = track('123', 'Northern Lights', 'Cedar', 'soundcloud', 210_000);

  const filtered = filterAutoplayTracksAgainstExisting([sc123], [yt123], new Set([yt123.uid]));
  assert.deepEqual(
    filtered.map((t) => t.uid),
    ['soundcloud:123'],
  );
});

test('selecting a later duplicate still places distinct search tracks next and preserves homonym songs by other artists', () => {
  const results = [
    track('h_adele_orig', 'Hello', 'Adele'),
    track('h_lionel', 'Hello', 'Lionel Richie'),
    track('h_adele_live', 'Hello (Live at BBC)', 'Adele'),
    track('h_skyfall', 'Skyfall', 'Adele'),
  ];

  const queue = buildSearchPlaybackQueue(results, results[2]);
  assert.deepEqual(
    queue.map((t) => t.uid),
    ['youtube:h_adele_live', 'youtube:h_skyfall', 'youtube:h_lionel'],
  );
});

test('autoplay boundary blocks duplicates of seed, earlier queue tracks, and batch-internal variants while keeping distinct homonyms', () => {
  const firstInQueue = track('q1', 'Blinding Lights (Slowed + Reverb)', 'The Weeknd', 'soundcloud', 230_000);
  const lastInQueue = track('q2', 'Save Your Tears', 'The Weeknd', 'youtube', 215_000);
  const currentQueue = [firstInQueue, lastInQueue];

  const ytCandidates = [
    // Duplicate of last track (seed)
    track('ap1', 'Save Your Tears (Official Music Video)', 'TheWeekndVEVO', 'youtube', 248_000),
    // Duplicate of earlier track in queue (remaster / studio original)
    track('ap2', 'Blinding Lights - Remastered 2023', 'The Weeknd - Topic', 'youtube', 200_000),
    // Reupload of earlier track in queue
    track('ap3', 'The Weeknd - Blinding Lights | Lyrics', '7clouds', 'youtube', 201_000),
    // Fresh song + remix duplicate inside same autoplay batch
    track('ap4', 'In Your Eyes', 'The Weeknd', 'youtube', 237_000),
    track('ap5', 'In Your Eyes (Kenny G Remix)', 'The Weeknd', 'youtube', 240_000),
    // Two distinct songs sharing title "Hello"
    track('ap6', 'Hello', 'Adele', 'youtube', 295_000),
    track('ap7', 'Hello', 'Lionel Richie', 'youtube', 249_000),
  ];
  const scCandidates = [
    track('sc1', 'In Your Eyes (Official Audio)', 'The Weeknd', 'soundcloud', 237_000),
    track('sc2', 'Starboy', 'The Weeknd', 'soundcloud', 230_000),
  ];

  const filtered = filterSimilarAndAutoplayCandidates(
    ytCandidates,
    scCandidates,
    lastInQueue,
    new Set(currentQueue.map((t) => t.uid)),
    new Set(currentQueue.map((t) => buildCompositionSignature(t.artist, t.title))),
    10,
    currentQueue,
  );

  // Final append boundary guard
  const toAppend = filterAutoplayTracksAgainstExisting(filtered, currentQueue);

  assert.deepEqual(
    toAppend.map((t) => t.uid),
    ['youtube:ap4', 'soundcloud:sc2', 'youtube:ap6', 'youtube:ap7'],
  );
});

test('radio stations keep their list behavior intact', () => {
  const r1 = track('r1', 'Hit FM', 'Ukraine', 'radio', 0);
  const r2 = track('r2', 'Hit FM', 'Ukraine', 'radio', 0);
  const queue = buildSearchPlaybackQueue([r1, r2], r2);
  assert.deepEqual(queue, [r1, r2]);
});
