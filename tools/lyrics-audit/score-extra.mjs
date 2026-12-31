import fs from 'node:fs';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {localLyrics} from '../../desktop/src/api/lyricsApi.ts';

const path='android/app/build/lyrics-audit/';
const input=fs.readFileSync(path+'extras.jsonl','utf8');
assert.equal(createHash('sha256').update(input).digest('hex'),'17f567272f62fdb647bec326af7123a480340a9c7e873229422e8d17bf4ddf1a');
const rows=input.trim().split('\n').map(JSON.parse);
const android=fs.readFileSync(path+'android-extra.jsonl','utf8').trim().split('\n').map(JSON.parse);
assert.equal(android.length,rows.length);
const report={};
let disagreements=0;
for(const platform of ['windows','android']){
  const stats=report[platform]={};
  rows.forEach((r,i)=>{
    const parsed=platform==='windows'?localLyrics(r.raw,r.t,r.t.durationMs/1000):null;
    const words=parsed?.lines.flatMap(l=>l.words??[])??[];
    const o=platform==='windows'?{ok:!!parsed,texts:parsed?.lines.map(x=>x.text)??[],words:words.map(w=>w.text.trim()),ws:words.map(w=>w.startMs)}:android[i];
    if(platform==='windows'){
      const a=android[i];
      if(a.ok!==o.ok || ['words','ws','texts'].some(k=>JSON.stringify(a[k])!==JSON.stringify(o[k])) ||
          JSON.stringify(a.we)!==JSON.stringify(words.map(w=>w.endMs))) disagreements++;
    }
    const v=stats[r.name]??={n:0,accepted:0,exact:0,refWords:0,retained:0,exactTimeAndWord:0,wrongOrExtra:0};
    const tokens=o.texts.join(' ').trim().split(/\s+/u).filter(Boolean);
    v.n++;
    v.accepted+=+o.ok;
    v.exact+=+(tokens.join(' ')===r.words.join(' '));
    v.refWords+=r.words.length;
    v.retained+=r.words.filter(w=>tokens.includes(w)).length;
    v.wrongOrExtra+=tokens.filter(w=>!r.words.includes(w)).length;
    v.exactTimeAndWord+=r.words.filter((w,j)=>o.words.some((s,k)=>s===w&&o.ws[k]===r.ts[j])).length;
  });
  console.log(platform);
  console.table(stats);
}
report.disagreements=disagreements;
fs.writeFileSync('tools/lyrics-audit/extra-results-after.json',JSON.stringify(report,null,2)+'\n');
