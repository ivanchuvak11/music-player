// Node 24 test-only loader. Run with node --import ./tools/lyrics-audit/ui.mjs --test desktop/tests/playbackTransition.test.mjs
import {registerHooks} from 'node:module';
import {readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {dirname} from 'node:path';
const url=new URL('../../desktop/tests/playbackTransition.test.mjs',import.meta.url);
const fixture=fileURLToPath(new URL('playbackTransition.fixture.jsx',url));
const extra=String.raw`
  await importText('\uFEFF[offset:-201]\r\n[00:02.111]P0\r\n[00:02.872]\r\n[00:04.643]P1\r\n[00:04.643]P2');
  check(document.querySelectorAll('.lyric-btn').length===2,'BOM and duplicate start');
  for(const [ms,label] of [[2311,''],[2312,'P0'],[3072,'P0'],[3073,''],[4844,'P1\nP2'],[4844,'P1\nP2'],[2312,'P0']]){
    await act(async()=>latestPlayer.seek(ms/1000));
    await wait(66);
    check((find('.lyric-btn.active')?.textContent??'')===label,'actual row '+ms);
  }
  const stale=latestPlayer.confirmLyrics;
  const staleImport=latestPlayer.importLyrics;
  const prior=find('.lyrics-col textarea');
  prior.value='for old track';
  await act(async()=>latestPlayer.playQueueList(twoTracks));
  check(!prior.isConnected && find('.lyrics-col textarea').value==='','draft detached when switched');
  for(let j=0;j<12;j++){
    const track=twoTracks[(j+1)%2];
    await act(async()=>latestPlayer.playTrack(track,twoTracks));
    const want=(j%2===0?'P0':'A');
    check(find('.lyric-btn')?.textContent===want,'binding after switch '+j);
  }
  check(!staleImport('obsolete'),'stale editor rejected');
  check(!stale(),'stale approval rejected');
  check(find('.lyric-btn')?.disabled && !find('.lyric-btn.active'),'restoration requires confirmation');
  await act(async()=>find('.lyrics-col [role="status"] button').click());
  check(!find('.lyric-btn').disabled,'manual confirmation enables seek');
  await importText('[00:07.321]<00:07.321>Їх <00:07.728><00:08.191>Zen<00:08.371>');
  for(const [ms,label] of [[7320,''],[7321,'Їх'],[7727,'Їх'],[7728,''],[8131,''],[8191,'Zen'],[8371,''],[7321,'Їх']]){
    await act(async()=>latestPlayer.seek(ms/1000));
    await wait(70);
    check((find('.lyric-word-now')?.textContent.trim()??'')===label,'word boundary '+ms);
  }
  for (const [pos,playing,buffering,label] of [
    [0,true,false,''],[7.4,true,false,'Їх'],[7.4,false,false,'Їх'],[7.4,false,false,'Їх'],
    [7.8,true,false,''],[7.8,true,true,''],[8.2,true,false,'Zen'],[7.4,true,false,'Їх']
  ]){
    await act(async()=>window.__mockAudio.clock(pos,playing,buffering));
    await wait(68);
    check((find('.lyric-word-now')?.textContent.trim()??'')===label,'media sample '+pos);
  }
  const oldApproval=latestPlayer.confirmLyrics;
  await importText('[00:06]Вид\nLun\n[00:07]Ker');
  check([...document.querySelectorAll('.lyric-plain')].map(e=>e.textContent).join('|')==='Вид|Lun|Ker','mixed preserves text');
  check(!oldApproval(),'replaced preview rejects stale action');
  await importText('[00:04]<00:04>Vex <00:05>Jim');
  await act(async()=>latestPlayer.seek(4.5));
  check(find('.lyric-btn.active')?.textContent==='Vex Jim' && !find('.lyric-word-now'),'partial is line only');
`;
const source=readFileSync(fixture,'utf8').replace(/\r\n/g,'\n').replace('\n}\n\nconst report',extra+'\n}\n\nconst report');
if(!source.includes('binding after switch'))throw Error('fixture changed');
registerHooks({load(id,ctx,next){
  if(id!==url.href)return next(id,ctx);
  const runner=readFileSync(url,'utf8')
    .replace(/entryPoints: \[fileURLToPath[^\n]+/,()=> 'stdin: '+JSON.stringify({contents:source,loader:'jsx',resolveDir:dirname(fixture)})+',')
    .replace("assert.match(report, /^PASS /);","assert.match(report, /^PASS 101 /);");
  return {format:'module',shortCircuit:true,source:runner};
}});
