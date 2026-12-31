import React, { act } from 'react';
import { createRoot } from 'react-dom/client';
import { PlayerProvider, usePlayer } from '../src/state/PlayerContext';
import { HomeView } from '../src/views/HomeView';
import '../src/styles/app.css';

const checks=[];
const check=(condition,label)=>{if(!condition)throw Error(label);checks.push(label);};
const find=(selector,parent=document)=>parent.querySelector(selector);
const all=(selector,parent=document)=>[...parent.querySelectorAll(selector)];
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const wait=async predicate=>{
  for(let i=0;i<120&&!predicate();i++) await act(async()=>sleep(20));
  if(!predicate())throw Error('Timed out waiting for recommendation feed');
};
const raw=(id,title,artist,durationMs=200000,genre=null)=>({externalId:id,title,artist,durationMs,genre,artworkUrl:null,streamUrl:null});
const typed=(source,row)=>({...row,source,uid:source+':'+row.externalId});
const seed=typed('youtube',raw('seed','Fictional seed song','Seed Artist',200000,'jazz'));
const savedNext=typed('soundcloud',raw('next','Saved next song','Other Saved Artist'));
const taste=typed('youtube',raw('taste','Liked synthetic song','Taste Artist'));
const radio={stationId:'synthetic-radio',name:'Synthetic Radio Station',streamUrl:'http://invalid.local/fixture',country:'UA',countryCode:'UA',genre:'jazz',codec:'mp3',bitrate:128};
const calls=[];
const feedRows={
  youtube:[raw('bad1','MONOTON Top Hits 2025','Catalog',210000),raw('goodA','Fictional Harbor','Artist Alpha'),raw('duplicate','Artist Alpha - Fictional Harbor (Official Audio)','Artist Alpha - Topic')],
  soundcloud:[raw('bad2','2025 Mega Mashup - YEAR MIX','Catalog',225000),raw('goodB','Fictional Harbor','Artist Beta'),raw('bad3','Unknown duration','Artist Gamma',0)],
};
const similarRows={
  youtube:[raw('seed2','Fictional seed song (Official Audio)','Seed Artist - Topic'),raw('bad5','Best Jazz Playlist','Catalog'),raw('similarA','Synthetic jazz song','Context Artist')],
  soundcloud:[raw('cover','Fictional seed song (Cover)','Other Artist'),raw('translation','Fictional seed song (Переклад українською)','Uploader'),raw('similarB','Separate context song','Context Artist 2')],
};
let mixPage=false, round=0;
window.fetch=async url=>{
  const parsed=new URL(String(url),'http://127.0.0.1');
  const path=parsed.pathname;
  const query=(parsed.searchParams.get('q')||'').toLowerCase();
  if(path==='/api/health')return Response.json({status:'healthy'});
  if(path==='/api/radio/popular')return Response.json([radio]);
  if(path==='/api/youtube/search'||path==='/api/soundcloud/search'){
    if(mixPage) return Response.json(path.includes('youtube')?[
      raw('drift','Festival Dub','Unrelated Singer'),
      raw('nextMix','Golden Horizon','Artist Alpha'),
      ...(round===2?[raw('nextMix2','Moonlight Harbor','Artist Alpha')]:[])
    ]:[]);
    calls.push({path,query});
    const contextual=/seed artist|smooth jazz|jazz blues/.test(query);
    const source=path.includes('youtube')?'youtube':'soundcloud';
    return Response.json((contextual?similarRows:feedRows)[source]);
  }
  if(path.startsWith('/api/charts'))return new Response('{}',{status:404});
  return Response.json([]);
};
let latest=null;
function VisibleHome(){
  latest=usePlayer();
  return <main className="app-main"><HomeView /></main>;
}
function visibleSimilar(){
  const section=all('section').find(el=>find('h2',el)?.textContent.includes('Схоже'));
  return section?all('.track-name',section).map(el=>el.textContent):[];
}
async function run(){
  window.IS_REACT_ACT_ENVIRONMENT=true;
  localStorage.clear();
  localStorage.setItem('mp_pc_app_state_v1',JSON.stringify({
    lastTrack:seed,savedQueue:[seed,savedNext],likedTracks:[taste],autoplayEnabled:false,repeatMode:'off',
  }));
  const root=createRoot(find('#root'));
  await act(async()=>{root.render(<PlayerProvider><VisibleHome/></PlayerProvider>);});
  await wait(()=>latest&&!latest.feedLoading&&latest.featuredTracks.length>0&&latest.similarTracks.length>0);
  const featured=()=>all('.home-featured-grid .card-title').map(el=>el.textContent);
  check(featured().join('|')==='Fictional Harbor|Fictional Harbor','visible Home contains two genuinely different artist homonyms, no catalog fallback');
  check(latest.featuredTracks.map(t=>t.artist).join('|')==='Artist Alpha|Artist Beta','artist identity kept');
  check(latest.radioStations.length===1 && latest.featuredTracks.every(t=>t.source!=='radio') && latest.similarTracks.every(t=>t.source!=='radio'),'radio retained only in separate station state');
  check(visibleSimilar().join('|')==='Synthetic jazz song|Separate context song','visible context list excludes same seed uploads/covers/translations: '+visibleSimilar().join('|'));
  check(latest.currentTrack.uid===seed.uid && latest.queue.map(t=>t.uid).join('|')===[seed.uid,savedNext.uid].join('|'),'home refresh preserves previously active selection and queue');
  check(calls.some(c=>c.query.includes('taste artist')) && calls.some(c=>c.query.includes('seed artist')),'existing taste and current song context used separately');
  check(calls.every(c=>!c.query.includes('2025')&&!c.query.includes('fictional seed song')),'no hardcoded year or exact-seed similarity query');
  const previousCalls=calls.length;
  const refresh=find('button[title="Оновити стрічку новими треками"]');
  if(!refresh)throw Error('Missing Home refresh control');
  await act(async()=>{refresh.click();await sleep(10);});
  await wait(()=>!latest.feedLoading&&latest.similarTracks.length>0&&calls.length>previousCalls);
  check(latest.queue.map(t=>t.uid).join('|')===[seed.uid,savedNext.uid].join('|')&&latest.currentTrack.uid===seed.uid,'manual recommendation refresh does not replace playback queue');
  check(visibleSimilar().every(title=>!title.includes('Top Hits')&&!title.includes('Mega Mashup')),'manual refresh keeps context distinct from generic feed');
  const radioTrack=typed('radio',raw('synthetic-radio','Synthetic Radio Station','Radio',0));
  await act(async()=>{await latest.playTrack(radioTrack,[radioTrack]);});
  await wait(()=>latest.currentTrack?.source==='radio'&&latest.similarTracks.length===0);
  check(visibleSimilar().length===0,'non-song seed does not retain stale song context');
  check(window.__mockAudio.loaded.every(t=>t.source==='radio'),'no recommendation triggered audio playback; test playback kick used mocked radio only');
  await act(async()=>{latest.toggleAutoplay();});
  for(const selector of ['.cta-primary','[aria-labelledby="home-recommendations-title"] .section-hdr button']){
    const before=window.__mockAudio.loaded.length;
    await act(async()=>{find(selector).click();await sleep(10);});
    const first=latest.currentTrack.uid;
    await act(async()=>{window.__mockAudio.emitEnded();await sleep(20);});
    check(latest.currentTrack.uid!==first,'Home advances to different artist with same title');
    round++;
    mixPage=true;
    await act(async()=>{window.__mockAudio.emitEnded();await sleep(20);});
    check(latest.currentTrack.uid===(round===1?'youtube:nextMix':'youtube:nextMix2'),'Home skips unrelated and recently played candidates');
    await act(async()=>{window.__mockAudio.emitEnded();await sleep(20);});
    check(!latest.isPlaying&&window.__mockAudio.loaded.length===before+3,'Home stops on repeated page');
    mixPage=false;
  }
  find('#report').textContent='PASS '+checks.length+': '+checks.join('; ');
}
run().catch(error=>{find('#report').textContent='FAIL after '+checks.join('; ')+': '+(error?.stack||String(error));});
