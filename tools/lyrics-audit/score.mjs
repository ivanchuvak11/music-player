import fs from 'node:fs';
import {createHash} from 'node:crypto';
import assert from 'node:assert/strict';
import {localLyrics,lyricsKey,activeLine,compatibleDuration} from '../../desktop/src/api/lyricsApi.ts';

const dir='android/app/build/lyrics-audit/';
const raw=fs.readFileSync(dir+'cases.jsonl','utf8');
const sha=createHash('sha256').update(raw).digest('hex');
assert.equal(sha,'10819a2aae79b2827ec299f2080d74c1f2362105f76d0c7b2aaeda081bcf950b');
const rows=raw.trim().split('\n').map(JSON.parse);
const android=fs.readFileSync(dir+'android.jsonl','utf8').trim().split('\n').map(JSON.parse);
assert.equal(android.length,rows.length);
function desktop({group,t,q,raw,probes=[]}){
  const hit=group!=='binding'|| (localLyrics(raw,t,t.durationMs/1000)&&lyricsKey(t,t.durationMs/1000)===lyricsKey(q,q.durationMs/1000)&&compatibleDuration(t.durationMs,q.durationMs));
  const result=hit&&localLyrics(raw,q,q.durationMs/1000);
  const lines=result?.synced?result.lines:[];
  const words=lines.flatMap(line=>line.words??[]);
  return {ok:!!result,texts:result?.lines?.map(x=>x.text)??[],starts:lines.map(x=>Math.round(x.timeSec*1000)),
    active:probes.map(x=>activeLine(lines,x/1000)),words:words.map(w=>w.text.trim()),ws:words.map(w=>w.startMs),we:words.map(w=>w.endMs)};
}
const windows=rows.map(desktop);
const same=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
const pct=(a,b)=>b?+(100*a/b).toFixed(3):null;
function rates({tp,tn,fp,fn}){
  const n=tp+tn+fp+fn;
  return {n,tp,tn,fp,fn,precision:pct(tp,tp+fp),recall:pct(tp,tp+fn),accepted:pct(tp+fp,n),correctYield:pct(tp,n),far:pct(fp,tn+fp),frr:pct(fn,tp+fn)};
}
const report={sha};
for(const split of ['dev','holdout']){
  const all=report[split]={};
  for(const [platform,outputs] of Object.entries({windows,android})){
    const res=all[platform]={};
    const strata={};
    const timing={files:0,exactStarts:0,exactText:0,positions:0,correct:0,taggedTokens:0,wordLabels:0,onsets:0,ends:0,untaggedWithWords:0};
    const stress={};
    rows.forEach((r,i)=>{
      if(r.split!==split)return;
      const o=outputs[i];
      if(r.group==='clock'){
        timing.files++;
        timing.exactStarts+=+same(o.starts,r.starts);
        timing.exactText+=+same(o.texts,r.texts);
        timing.positions+=r.expected.length;
        timing.correct+=r.expected.filter((v,j)=>o.active[j]===v).length;
        if(r.words){
          timing.taggedTokens+=r.words.length;
          r.words.forEach((w,j)=>{
            if(o.words[j]===w){
              timing.wordLabels++;
              timing.onsets+=+(r.ws[j]===o.ws[j]);
              timing.ends+=+(r.we[j]===o.we[j]);
            }
          });
        }else timing.untaggedWithWords+=+(o.words.length>0);
      }else if(r.group==='stress'){
        const s=stress[r.name]??={n:0,accepted:0,wordFiles:0,example:o};
        s.n++; s.accepted+=+o.ok; s.wordFiles+=+(o.words.length>0);
      }else{
        const c=r.truth?(o.ok?'tp':'fn'):(o.ok?'fp':'tn');
        for(const name of [r.group,r.group+'/'+r.name]){
          (strata[name]??={tp:0,tn:0,fp:0,fn:0})[c]++;
        }
      }
    });
    Object.assign(res,{import:rates(strata.import),binding:rates(strata.binding),timing,stress,strata});
  }
  all.disagreement={};
  rows.forEach((r,i)=>{
    if(r.split!==split)return;
    const a=android[i],w=windows[i];
    if(a.ok!==w.ok||(['clock','stress'].includes(r.group)&&(!same(a.texts,w.texts)||!same(a.starts,w.starts)||!same(a.active,w.active)||!same(a.words,w.words)||!same(a.ws,w.ws)||!same(a.we,w.we)))){
      all.disagreement[r.group+'/'+r.name]=(all.disagreement[r.group+'/'+r.name]||0)+1;
    }
  });
}
report.pollModel={};
for (const rate of [.5,1,1.5,2]) {
  const lags=Array.from({length:32},(_,i)=>i*rate);
  report.pollModel[rate]={mean:15.5*rate,p95:lags[30],max:lags[31],after100msStallMax:131*rate};
}
fs.writeFileSync('tools/lyrics-audit/results-after.json',JSON.stringify(report,null,2)+'\n');
for(const [k,v] of Object.entries(report.holdout)){
  if(k==='disagreement'){console.log(k,v);continue}
  console.log(k,v.import,v.binding,v.timing);
  console.log(Object.fromEntries(Object.entries(v.strata).filter(([k,x])=>k.includes('/')&&(x.fp||x.fn)).map(([k,x])=>[k,x.fp||x.fn])));
  console.log(Object.fromEntries(Object.entries(v.stress).map(([k,x])=>[k,[x.accepted,x.wordFiles]])));
}
