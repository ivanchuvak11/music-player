import test from 'node:test';
import assert from 'node:assert/strict';
import {lyricsKey,localLyrics,activeLine} from '../src/api/lyricsApi.ts';

const track = {uid:'video_1',title:'Іскра',artist:'Я & Ти',source:'youtube',durationMs:60000};
const raw = '[ti:ІСКРА]\n[ar:Я & Ти]\n[00:01]A';
test('exact binding and declared metadata',()=>{
  assert.ok(localLyrics(raw,track,60)?.synced);
  for (const version of ['Live','Remix','Cover','Clean','Explicit','Instrumental','Official Video']) {
    assert.equal(localLyrics(raw,{...track,title:track.title+' '+version},60),null);
  }
  for(const changes of [{artist:'Я'},{artist:'Інші'},{title:'Iskra'}]) assert.equal(localLyrics(raw,{...track,...changes},60),null);
  for(const changes of [{uid:'video_2'},{source:'local'},{artist:'Я'}])
    assert.notEqual(lyricsKey(track,0),lyricsKey({...track,...changes},0));
  assert.equal(localLyrics('A\nB',track,60).synced,false);
});
test('offset, blanks, seek, repeated position, millisecond edges',()=>{
  const {lines} = localLyrics('[offset:+100]\n[00:01.101][00:03.1]A\n[00:02.10]\n[00:04]B',track,60);
  assert.deepEqual(lines.map(l=>l.timeSec),[1.001,3,3.9]);
  assert.deepEqual([1000,1001,1999,2000,3900,3000,1001,1001].map(ms=>activeLine(lines,ms/1000)),[-1,0,0,-1,2,1,0,0]);
  for(const bad of ['[00:99]A','[01:01]B','[offset:bad]\n[00:01]B']) assert.equal(localLyrics(bad,track,60).synced,false);
  assert.equal(localLyrics('[ti:Іскра]',track,60),null);
});
