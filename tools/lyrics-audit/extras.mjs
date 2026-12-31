import fs from 'node:fs';
import {createHash} from 'node:crypto';
const path='android/app/build/lyrics-audit/';
fs.mkdirSync(path,{recursive:true});
const rows=[];
for(let i=0;i<200;i++){
  const t={uid:'local_z'+i,source:'local',title:'Вісь '+i,artist:'Пік '+i,durationMs:41000+i,path:'synthetic'+i};
  const words=['Pon','Ків','Xo','Мю','Яр','Wex','Же','Az'].map(x=>x+i);
  const ts=words.map((_,j)=>2100+i+j*317);
  const fmt=t=>'00:0'+(t/1000).toFixed(3);
  const tag=j=>'<'+fmt(ts[j])+'>';
  const start='['+fmt(ts[0])+']';
  const full=words.map((w,j)=>tag(j)+w).join(' ')+'<00:05.400>';
  const put=(name,raw)=>rows.push({i,t,q:t,raw,name,group:'stress',words,ts});
  put('bomCRLF','\uFEFF[ar:'+t.artist+']\r\n[ti:'+t.title+']\r\n'+start+full);
  put('grouped',start+words.map((w,j)=>(j%2===0?tag(j):'')+w).join(' ')+'<00:05.400>');
  put('omitted',start+full.replace(tag(5)+words[5]+' ',''));
  put('extra',start+full.replace(words[1],words[1]+' Dup'+i));
  put('substitution',start+full.replace(words[2],'Fake'+i));
  put('identicalRepeat',start+full+'\n'+start+full);
  put('clashingVocals',start+full+'\n'+start+'<00:03.430>Duet'+i+'<00:04.320>');
  put('adjacent',start+full.replaceAll(' ',''));
  put('brokenSeconds',start+full.replace(tag(3),'<00:72.000>'));
  put('unsyncedTail',start+full.slice(0,full.indexOf(tag(4)))+'\n'+words.slice(4).join(' '));
  put('wrongBodyValidHeader','[ti:'+t.title+']\n[ar:'+t.artist+']\n'+start+'Other'+i);
}
const corpus=rows.map(r=>JSON.stringify(r)).join('\n')+'\n';
fs.writeFileSync(path+'extras.jsonl',corpus);
console.log(rows.length,createHash('sha256').update(corpus).digest('hex'));
