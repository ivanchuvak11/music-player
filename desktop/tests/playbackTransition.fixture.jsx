import { Stage3DView } from '../src/views/Stage3DView';
import { MediaView } from '../src/views/MediaView';
import React, { act } from 'react';
import { createRoot } from 'react-dom/client';
import { PlayerProvider, usePlayer, usePlaybackTime } from '../src/state/PlayerContext';
import { TopGlassPill } from '../src/components/TopGlassPill';

const passed = [];
const check = (condition, label) => {
  if (!condition) throw Error(label);
  passed.push(label);
};

const rawItem = (externalId, title, artist, durationMs = 210_000) => ({
  externalId,
  title,
  artist,
  durationMs,
});

// Synthetic search payloads (no live APIs)
const SEARCH_YT = [
  rawItem('sh_orig', 'Silent Harbor', 'Amber', 210_000),
  rawItem('sh_rem', 'Silent Harbor (Remastered 2024)', 'Amber - Topic', 210_000),
  rawItem('sh_vid', 'Amber - Silent Harbor (Official Music Video)', 'AmberVEVO', 218_000),
  rawItem('sh_beacon_rmx', 'Silent Harbor (Beacon Remix)', 'Beacon', 225_000),
  rawItem('nl_1', 'Northern Lights', 'Amber', 195_000),
];
const SEARCH_SC = [
  rawItem('sh_amber_rmx', 'Amber - Silent Harbor (Beacon Remix)', 'Beacon', 220_000),
  rawItem('sh_beacon_slow', 'Silent Harbor (Slowed)', 'Beacon', 240_000),
  rawItem('nl_dup', 'Northern Lights (Official Audio)', 'Amber Official', 196_000),
];

const AUTOPLAY_YT_FRESH = [
  rawItem('drift', 'Festival Noise', 'Unrelated Artist'),
  rawItem('ap_dup1', 'Silent Harbor - Remastered 2011', 'Amber - Topic', 210_000),
  rawItem('ap_dup2', 'Amber - Silent Harbor | Lyrics', '7clouds', 211_000),
  rawItem('ap_dup3', 'Northern Lights (Official Video)', 'AmberVEVO', 198_000),
  rawItem('123', 'Cold Wave', 'Amber', 202_000),
  rawItem('ap_dup_cw', 'Cold Wave (Club Remix)', 'Amber', 220_000),
];
const AUTOPLAY_SC_FRESH = [
  rawItem('123', 'Midnight Pine', 'Amber', 205_000),
  rawItem('ap_sc_dup', 'Silent Harbor (Slowed + Reverb)', 'Slowed + Reverb', 235_000),
];

const AUTOPLAY_YT_DUPS_ONLY = [
  rawItem('dup_ap1', 'Silent Harbor (Official Video)', 'AmberVEVO', 215_000),
  rawItem('dup_ap2', 'Northern Lights - Remastered 2024', 'Amber - Topic', 195_000),
  rawItem('dup_ap3', 'Cold Wave (Official Audio)', 'Amber Official', 202_000),
];
const AUTOPLAY_SC_DUPS_ONLY = [
  rawItem('dup_sc1', 'Midnight Pine (Slowed)', 'Amber', 220_000),
];

let autoplayMode = 'fresh';

// Mock fetch for both TopGlassPill search and musicApi autoplay (zero live network)
window.fetch = async (url) => {
  const parsed = new URL(String(url), 'http://127.0.0.1');
  const path = parsed.pathname;
  const q = (parsed.searchParams.get('q') || '').trim();

  if (path.endsWith('/search') && autoplayMode === 'timeout') return new Promise(() => {});
  if (path.endsWith('/search') && autoplayMode === 'error') throw new Error('fixture offline');
  if (path === '/api/health') {
    return Response.json({ status: 'healthy' });
  }
  if (path.startsWith('/api/radio/')) {
    return Response.json([]);
  }
  if (path === '/api/youtube/search') {
    if (q === 'Silent Harbor') return Response.json(SEARCH_YT);
    if (/(amber|beacon|northern lights|delta|cedar|cold wave|midnight pine|silent harbor)/i.test(q)) {
      return Response.json(autoplayMode === 'duplicatesOnly' ? AUTOPLAY_YT_DUPS_ONLY : AUTOPLAY_YT_FRESH);
    }
    return Response.json([]);
  }
  if (path === '/api/soundcloud/search') {
    if (q === 'Silent Harbor') return Response.json(SEARCH_SC);
    if (/(amber|beacon|northern lights|delta|cedar|cold wave|midnight pine|silent harbor)/i.test(q)) {
      return Response.json(autoplayMode === 'duplicatesOnly' ? AUTOPLAY_SC_DUPS_ONLY : AUTOPLAY_SC_FRESH);
    }
    return Response.json([]);
  }
  return Response.json([]);
};

let latestPlayer = null;
function Harness() {
  latestPlayer = { ...usePlayer(), ...usePlaybackTime() };
  return <TopGlassPill />;
}

window.IS_REACT_ACT_ENVIRONMENT = true;
const find = (sel) => document.querySelector(sel);
const input = () => find('input');
const wait = (ms = 360) => act(async () => new Promise((r) => setTimeout(r, ms)));
const type = (value) =>
  act(async () => {
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input(), value);
    input().dispatchEvent(new Event('input', { bubbles: true }));
  });

async function finishCurrentTrack() {
  await act(async () => {
    window.__mockAudio.emitEnded();
    await new Promise((r) => setTimeout(r, 90));
  });
  await act(async () => {
    await new Promise((r) => setTimeout(r, 90));
  });
}

async function run() {
  window.mediaActions = {};
  Object.defineProperty(navigator,'mediaSession',{value:{
    setActionHandler:(name,fn)=>{window.mediaActions[name]=fn;},setPositionState:()=>{}
  }});
  localStorage.clear();
  const root = createRoot(find('#root'));
  await act(async () =>
    root.render(
      <PlayerProvider>
        <Harness />
      </PlayerProvider>,
    ),
  );
  await wait(80);

  check(latestPlayer.repeatMode === 'off', 'default repeatMode is off');
  check(latestPlayer.autoplayEnabled === true, 'default autoplayEnabled is true');

  // 1. Search returns all versions and keeps all of them visible in UI
  await act(async () => input().focus());
  await type('Silent Harbor');
  await wait(420);

  const rows = [...document.querySelectorAll('.search-row')];
  check(rows.length === SEARCH_YT.length + SEARCH_SC.length, 'all search versions remain visible in results');
  check(
    rows.some((r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Remastered 2024)'),
    'selected remaster version is visible',
  );
  check(
    rows.some((r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Slowed)'),
    'distinct artist slowed song is visible',
  );
  check(
    rows.some((r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Beacon Remix)'),
    'distinct artist remix song is visible',
  );

  // 2. Click exact version: Silent Harbor (Remastered 2024) — Amber - Topic
  const remasterRow = rows.find(
    (r) => r.querySelector('.track-name')?.textContent === 'Silent Harbor (Remastered 2024)',
  );
  await act(async () => remasterRow.click());
  await wait(120);

  check(
    latestPlayer.currentTrack?.uid === 'youtube:sh_rem' &&
      window.__mockAudio.loaded.at(-1)?.uid === 'youtube:sh_rem',
    'exact selected version & ID starts playing',
  );

  const initialQueueUids = latestPlayer.queue.map((t) => t.uid);
  check(initialQueueUids[0] === 'youtube:sh_rem', 'selected version is at queue index 0');
  check(
    !initialQueueUids.includes('youtube:sh_orig') &&
      !initialQueueUids.includes('youtube:sh_vid') &&
      !initialQueueUids.includes('soundcloud:sh_amber_rmx') &&
      !initialQueueUids.includes('soundcloud:nl_dup'),
    'duplicates and remasters of played/queued songs excluded from automatic queue',
  );
  check(
    initialQueueUids.includes('youtube:sh_beacon_rmx') || initialQueueUids.includes('soundcloud:sh_beacon_slow'),
    'distinct artist Silent Harbor (Beacon) preserved in queue',
  );
  check(initialQueueUids.includes('youtube:nl_1'), 'distinct next song Northern Lights preserved in queue');

  // 3. Re-open search dropdown and verify all search versions are still preserved in search UI
  await act(async () => {
    input().blur();
    input().focus();
  });
  await wait(420);
  check(
    document.querySelectorAll('.search-row').length === SEARCH_YT.length + SEARCH_SC.length,
    'search results remain intact after selection',
  );

  const searchTracks = latestPlayer.queue;
  for (const song of searchTracks) await finishCurrentTrack();
  check(!latestPlayer.isPlaying && latestPlayer.currentTrack.uid === searchTracks.at(-1).uid &&
    latestPlayer.queue.length === searchTracks.length, 'ordinary search stops even with autoplay enabled');
  await act(async () => latestPlayer.playQueueList(searchTracks, 'Mix', true));

  // 4. Simulate playback finishing track-by-track with repeatMode='off' across the autoplay boundary
  const playedSequence = [latestPlayer.currentTrack.uid];
  for (let step = 0; step < 5; step++) {
    if (playedSequence.includes('youtube:123') && playedSequence.includes('soundcloud:123')) {
      autoplayMode = 'duplicatesOnly';
    }
    const prevCount = window.__mockAudio.loaded.length;
    await finishCurrentTrack();
    if (window.__mockAudio.loaded.length > prevCount) {
      playedSequence.push(window.__mockAudio.loaded.at(-1).uid);
    }
  }

  check(
    playedSequence.includes('youtube:nl_1') &&
      playedSequence.includes('youtube:123') &&
      playedSequence.includes('soundcloud:123'),
    'automatic transition advances through distinct search and autoplay tracks (including youtube:123 and soundcloud:123)',
  );

  check(!playedSequence.includes('youtube:drift'), 'unrelated provider hit rejected');
  check(new Set(playedSequence).size === playedSequence.length, 'no UID repeated during playback with Repeat OFF');
  check(
    !playedSequence.includes('youtube:sh_orig') &&
      !playedSequence.includes('youtube:sh_vid') &&
      !playedSequence.includes('soundcloud:sh_amber_rmx') &&
      !playedSequence.includes('youtube:ap_dup1') &&
      !playedSequence.includes('youtube:ap_dup2') &&
      !playedSequence.includes('youtube:ap_dup3') &&
      !playedSequence.includes('youtube:ap_dup_cw') &&
      !playedSequence.includes('soundcloud:ap_sc_dup'),
    'zero duplicates or remasters played across search and autoplay boundary',
  );

  // 5. Once only duplicates remain in autoplay and Repeat is OFF, finishing the last track stops without repeating
  autoplayMode = 'duplicatesOnly';
  const countBeforeEnd = window.__mockAudio.loaded.length;
  await finishCurrentTrack();
  check(
    window.__mockAudio.loaded.length === countBeforeEnd && latestPlayer.isPlaying === false,
    'stops cleanly at end when Repeat OFF and no fresh non-duplicate tracks remain',
  );

  // 6. With autoplay disabled and Repeat OFF, finishing last track of a 2-track queue stops without repeating track 0
  await act(async () => latestPlayer.toggleAutoplay());
  check(latestPlayer.autoplayEnabled === false, 'autoplay disabled');
  const twoTracks = [
    {
      uid: 'youtube:end_1',
      externalId: 'end_1',
      title: 'First Song',
      artist: 'Artist One',
      source: 'youtube',
      durationMs: 200_000,
      artworkUrl: null,
      streamUrl: '',
    },
    {
      uid: 'youtube:end_2',
      externalId: 'end_2',
      title: 'Second Song',
      artist: 'Artist Two',
      source: 'youtube',
      durationMs: 200_000,
      artworkUrl: null,
      streamUrl: '',
    },
  ];
  await act(async () => latestPlayer.playTrack(twoTracks[0], twoTracks));
  await finishCurrentTrack();
  check(latestPlayer.currentTrack?.uid === 'youtube:end_2', 'advances from track 1 to track 2 automatically');
  const countAtTrack2 = window.__mockAudio.loaded.length;
  await finishCurrentTrack();
  check(
    window.__mockAudio.loaded.length === countAtTrack2 && latestPlayer.isPlaying === false,
    'stops after last track with Repeat OFF and autoplay OFF without looping back',
  );
  await act(async () => latestPlayer.playQueueList([twoTracks[0], twoTracks[1], twoTracks[0]]));
  await finishCurrentTrack();
  await finishCurrentTrack();
  check(!latestPlayer.isPlaying && latestPlayer.queue.length === 2, 'repeated UID cannot trap finite queue');
  await act(async () => latestPlayer.toggleShuffle());
  await act(async () => latestPlayer.playQueueList(twoTracks));
  await finishCurrentTrack();
  const afterShuffle = window.__mockAudio.loaded.length;
  await finishCurrentTrack();
  check(!latestPlayer.isPlaying && window.__mockAudio.loaded.length === afterShuffle, 'shuffle stops after one pass');
  await act(async () => latestPlayer.prevTrack());
  check(latestPlayer.currentTrack.uid === twoTracks[0].uid, 'shuffle previous follows actual history');
  await act(async () => latestPlayer.toggleShuffle());
  await act(async () => latestPlayer.cycleRepeatMode());
  await act(async () => latestPlayer.playQueueList(twoTracks));
  await finishCurrentTrack();
  await finishCurrentTrack();
  check(latestPlayer.currentTrack.uid === twoTracks[0].uid && latestPlayer.isPlaying, 'repeat all wraps');
  await act(async () => latestPlayer.cycleRepeatMode());
  await finishCurrentTrack();
  check(latestPlayer.currentTrack.uid === twoTracks[0].uid && latestPlayer.isPlaying, 'repeat one replays only current');
  await act(async () => latestPlayer.cycleRepeatMode());
  await act(async () => latestPlayer.toggleAutoplay());
  await act(async () => latestPlayer.playQueueList(twoTracks, 'Mix', true));
  await act(async () => latestPlayer.seek(10));
  await act(async () => latestPlayer.prevTrack());
  check(latestPlayer.currentTime === 0, 'previous after seek restarts current');
  await act(async () => latestPlayer.clearQueue());
  await finishCurrentTrack();
  check(!latestPlayer.isPlaying && latestPlayer.queue.length === 1, 'clear prevents further refill');
  await act(async () => latestPlayer.playQueueList([twoTracks[0]], 'Empty', true));
  await finishCurrentTrack();
  check(!latestPlayer.isPlaying && latestPlayer.queue.length === 1, 'empty provider stops');
  autoplayMode = 'fresh';
  await act(async () => latestPlayer.playQueueList(searchTracks, 'Mix', true));
  await act(async () => latestPlayer.playTrack(searchTracks.at(-1), latestPlayer.queue));
  await act(async () => {
    latestPlayer.nextTrack();
    latestPlayer.nextTrack();
    await latestPlayer.playQueueList(twoTracks);
  });
  await wait();
  check(latestPlayer.queue.length === 2 && latestPlayer.currentTrack.uid === twoTracks[0].uid,
    'parallel Next and delayed page never replace a new queue');
  for (const mode of ['error', 'timeout']) {
    autoplayMode = mode;
    await act(async () => latestPlayer.playQueueList([twoTracks[0]], 'Mix', true));
    await finishCurrentTrack();
    if (mode === 'timeout') await wait(15500);
    check(!latestPlayer.isPlaying && !latestPlayer.autoplayLoading && latestPlayer.queue.length === 1,
      mode + ' leaves exhausted mix stopped');
  }
  autoplayMode = 'fresh';
  await act(async () => root.unmount());
  const stations = ['One','Two'].map(name => ({ stationId:name, name, country:'UA', streamUrl:'' }));
  localStorage.setItem('mp_pc_app_state_v1', JSON.stringify({
    autoplayEnabled:true, repeatMode:'off', likedTracks:twoTracks, favoriteRadios:stations,
    playlists:[{id:'1',name:'Fixture',tracks:twoTracks}], savedQueue:twoTracks, lastTrack:twoTracks[1],
  }));
  const library = createRoot(find('#root'));
  await act(async () => library.render(<PlayerProvider><Harness/><MediaView/><Stage3DView/></PlayerProvider>));
  await wait(80);
  check(latestPlayer.currentTrack.uid===twoTracks[1].uid,'resume selects saved last track');
  await finishCurrentTrack();
  check(!latestPlayer.isPlaying && latestPlayer.currentTrack.uid===twoTracks[1].uid,'resume does not wrap');
  await act(async()=>latestPlayer.addLocalFiles([new File([], 'Artist - North.wav'),new File([], 'Artist - South.wav')]));
  for (const tab of ['favorites','playlists','local','radio']) {
    await act(async()=>latestPlayer.setMediaTab(tab));
    const btn = tab==='local' ? find('.track-list .track-row') :
      tab==='radio' ? [...document.querySelectorAll('[role="button"]')].find(el=>el.textContent.includes('One')) :
      [...document.querySelectorAll('button.cta-primary')].find(el=>el.textContent.includes('Грати'));
    check(!!btn,tab+' entry visible');
    await act(async()=>btn.click());
    const list = latestPlayer.queue;
    check(list.length===2 && latestPlayer.currentTrack.uid===list[0].uid,tab+' starts at selection');
    await finishCurrentTrack();
    await finishCurrentTrack();
    check(!latestPlayer.isPlaying && latestPlayer.currentTrack.uid===list[1].uid,tab+' stops at last');
  }
  const third={...twoTracks[0],uid:'youtube:third',title:'Third'};
  await act(async()=>latestPlayer.playQueueList(twoTracks));
  await act(async()=>latestPlayer.addToQueue(third));
  await act(async()=>latestPlayer.moveQueueItem(2,1));
  await act(async()=>window.mediaActions.nexttrack());
  check(latestPlayer.currentTrack.uid===third.uid,'MediaSession Next follows edited queue');
  await act(async()=>window.hostAction({action:'prev'}));
  check(latestPlayer.currentTrack.uid===twoTracks[0].uid,'island Previous');
  await act(async()=>latestPlayer.removeFromQueue(third.uid));
  await act(async()=>latestPlayer.playNext(third));
  await finishCurrentTrack();
  check(latestPlayer.currentTrack.uid===third.uid,'Play next takes priority');
  for(const event of ['pause','pauseOther','error']){
    await act(async()=>latestPlayer.playQueueList([searchTracks[0]],'Mix',true));
    const before=window.__mockAudio.loaded.length;
    await act(async()=>{
      window.__mockAudio.emitEnded();
      if(event==='pause') window.mediaActions.pause();
      if(event==='pauseOther') window.hostAction({action:event});
      if(event==='error') window.__mockAudio.fail();
    });
    await wait(80);
    check(!latestPlayer.autoplayLoading && window.__mockAudio.loaded.length===before,event+' cancels pending continuation');
  }
  await act(async()=>latestPlayer.playQueueList(twoTracks));
  await act(async()=>latestPlayer.setStageLyrics(true));
  const importText = async raw=>{
    const input = find('.lyrics-col textarea');
    input.value = raw;
    await act(async()=>input.form.requestSubmit());
    if(latestPlayer.lyricsVerified || find('.lyric-btn.active') || find('.lyric-btn:not(:disabled)')) throw Error('automatic approval');
    await act(async()=>find('.lyrics-col [role="status"] button').click());
    if(!latestPlayer.lyricsVerified) throw Error('missing manual approval');
  };
  await importText('[00:01.100]A\n[00:02]B\n[00:03]');
  check(document.querySelectorAll('.lyric-btn').length===2,'stage imports LRC');
  await act(async()=>document.querySelectorAll('.lyric-btn')[1].click());
  check(find('.lyric-btn.active')?.textContent==='B','stage seek second');
  await act(async()=>find('.lyric-btn').click());
  check(find('.lyric-btn.active')?.textContent==='A','stage seek back');
  await act(async()=>latestPlayer.nextTrack());
  check(!find('.lyric-btn'),'stage switch clears lyrics');
  await importText('C\nD');
  check(find('.lyric-plain')?.textContent==='C'&&!find('.lyric-btn'),'stage plain has no seek');
}

const report = (text) => {
  find('#report').textContent = text;
};
run()
  .then(() => report('PASS ' + passed.length + ' ' + passed.join(', ')))
  .catch((err) => report('FAIL ' + (err?.stack || err?.message || String(err)) + ' after ' + passed.length + ' checks'));
