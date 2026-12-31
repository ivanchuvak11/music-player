import fs from 'node:fs';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';
import {approveLyrics,manuallyConfirmed,localLyrics,lyricsKey,activeLine} from '../../desktop/src/api/lyricsApi.ts';
const dir='android/app/build/lyrics-audit/';
fs.mkdirSync(dir,{recursive:true});
const rows=[];
for(const [base,artist] of [['Їжак','А & Ґ'],['Æon','Zed'],['青','千'],['Été','Lumi'],['Nič','Орбіта']])
for(const version of ['', ' (Live)', ' [Edit]', ' Remix'])
for(const variant of ['original','same master','late intro','other lyrics','other take'])
for(const header of ['none','exact','NFD','wrong'])
for(const mode of ['words','lines','plain'])
for(const action of ['skip','review','mistake']){
  const title=base+version, uid='case'+rows.length;
  const truth=['original','same master'].includes(variant);
  const prefix=header==='none'?'':'[ar:'+artist+']\n[ti:'+(header==='wrong'?'Alt '+title:header==='NFD'?title.normalize('NFD'):title)+']\n';
  const word=variant==='other lyrics'?'Ξι':'Жук';
  const body=mode==='plain'?word+' Væ':mode==='lines'?'[00:01.250]'+word+' Væ\n[00:02.700]':
    '[00:01.250]<00:01.250>'+word+' <00:01.501><00:02.300>Væ<00:02.700>\n[00:02.700]';
  // Hidden audio labels are deliberately absent from the input available to the player.
  rows.push({title,artist,uid,variant,mode,header,action,truth,click:action==='review'?truth:action==='mistake',raw:prefix+body});
}
const payload=rows.map(r=>JSON.stringify(r)).join('\n')+'\n';
assert.equal(createHash('sha256').update(payload).digest('hex'),'8d1f545e79b5cac1ae7aa66782e93c5efeedbac77206fd7a5c11655455b1653f');
console.log('SHA256',createHash('sha256').update(payload).digest('hex'));
fs.writeFileSync(dir+'confirmation.jsonl',payload);
// Synthetic media positions. A pause freezes at 1250, speed changes affect only media deltas.
let position=0;
const tick=(elapsed,rate)=>position+=elapsed*rate;
const clock=[0,tick(1249,1),tick(1,1),tick(700,0),tick(20,0),tick(500,.5),tick(1,1),
  tick(150,2),tick(249,2),tick(1,1),tick(399,1),tick(1,1),tick(1,1),1250,2500,900];
assert.deepEqual(clock,[0,1249,1250,1250,1250,1500,1501,1801,2299,2300,2699,2700,2701,1250,2500,900]);
const output=rows.map(r=>{
  const t={...r,source:'youtube',durationMs:47000}, key=lyricsKey(t);
  const doc=localLyrics(r.raw,t,47);
  if(!doc)return '000';
  const p={key,raw:r.raw};
  const auto=manuallyConfirmed(p,null);
  const manual=manuallyConfirmed(p,r.click?approveLyrics(p,p,key,r.raw):null);
  assert.equal(approveLyrics(p,{...p},key,r.raw),null);
  assert.equal(approveLyrics(p,p,key+'x',r.raw),null);
  assert.equal(approveLyrics(p,p,key,r.raw+'x'),null);
  assert.equal(manuallyConfirmed({...p},p),false);
  if(manual)for(const ms of clock){
    const line=doc.synced?activeLine(doc.lines,ms/1000):-1;
    assert.equal(line,r.mode!=='plain'&&ms>=1250&&ms<2700?0:-1,JSON.stringify({r,ms,doc}));
    const word=doc.lines[line]?.words?.findIndex(w=>ms>=w.startMs&&ms<w.endMs)??-1;
    assert.equal(word,r.mode!=='words'?-1:ms>=1250&&ms<1501?0:ms>=2300&&ms<2700?1:-1);
  }
  return '1'+Number(auto)+Number(manual);
});
if(process.argv.includes('--compare')){
  assert.deepEqual(fs.readFileSync(dir+'confirmation-android.txt','utf8').trim().split(/\r?\n/),output);
  console.log('Android parity',rows.length);
}
for(const action of ['all','skip','review','mistake']){
  const ids=rows.flatMap((r,i)=>action==='all'||r.action===action?[i]:[]);
  console.log(action, ['preview','auto','clicked'].map((label,j)=>{
    const counts=[0,0,0,0]; // TP FP FN TN
    for(const i of ids) counts[(output[i][j]==='1'?0:2)+(rows[i].truth?0:1)]++;
    return [label,...counts];
  }));
}
