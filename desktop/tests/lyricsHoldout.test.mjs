import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {localLyrics,storedText,saveText,lyricsKey} from '../src/api/lyricsApi.ts';
const track={uid:'video_A',source:'youtube',title:'Небо',artist:'Q',durationMs:78000};
const samples=JSON.parse(fs.readFileSync(new URL('../../tools/lyrics-audit/holdout.json',import.meta.url)));
for(const [name,raw,mode,text,bounds=[]] of samples) test(name,()=>{
  const parsed=localLyrics(raw,track,78);
  const lines=parsed?.lines??[], words=lines.flatMap(l=>l.words??[]);
  assert.equal(!parsed?'reject':words.length?'words':parsed.synced?'line':'plain',mode);
  assert.equal(lines.map(l=>l.text).join('\n'),text);
  assert.deepEqual(words.map(w=>[w.startMs,w.endMs]),bounds);
});
test('stable binding, legacy read, drift, version conflict',()=>{
  const map=new Map();
  const storage={getItem:key=>map.get(key)??null,setItem:(key,v)=>map.set(key,v)};
  const key='localLyrics.v1.'+JSON.stringify(['youtube',track.uid,'q','небо',0]);
  map.set(key,'Phase A');
  assert.equal(storedText(track,78,storage),'Phase A');
  assert.equal(lyricsKey(track,0),lyricsKey({...track,durationMs:0},78));
  assert.ok(saveText(track,78,'Phase B',storage));
  assert.equal(storedText(track,78.9,storage),'Phase B');
  assert.equal(storedText(track,80.5,storage),null);
  assert.equal(storedText({...track,externalId:'new'},78,storage),null);
  assert.equal(map.get(key),'Phase A');
  assert.equal(saveText(track,78,'[ti:Wrong]\n[00:01]Q',storage),false);
  assert.equal(storedText(track,78,storage),'Phase B');
});
