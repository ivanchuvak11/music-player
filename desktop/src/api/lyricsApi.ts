import type { LrcLine, LyricsResult, UnifiedTrack } from '../types/music';

const norm = (s: string) => s.normalize('NFC').toLowerCase().trim().replace(/\s+/gu, ' ');
const artist = (s:string) => norm(s).replace(/ - topic$/u,'');
const durationMs = (t: UnifiedTrack,d: number) => Math.round(d > 0 ? d*1000 : t.durationMs || 0);

export function lyricsKey(t: UnifiedTrack | null, _duration = 0) {
  if (!t?.uid?.trim() || t.source === 'radio') return '';
  return 'localLyrics.v2.'+JSON.stringify([t.source,t.uid,t.externalId,
    t.source==='local' ? t.path ?? '' : '',artist(t.artist),norm(t.title)]);
}
export function compatibleDuration(saved: number, current: number) {
  return !saved || !current || Math.abs(saved-current)<=1500;
}
export function storedText(t: UnifiedTrack, duration: number, storage: Storage) {
  const key = lyricsKey(t);
  if (!key) return null;
  const ms = durationMs(t,duration);
  const saved = storage.getItem(key);
  if (saved) {
    const record = JSON.parse(saved);
    if (typeof record.raw !== 'string' || !compatibleDuration(record.ms,ms)) return null;
    return record.raw as string;
  }
  // Legacy associations are read-only until the user explicitly re-saves them.
  if(t.source!=='local' && t.externalId && ![t.externalId,t.source+':'+t.externalId,t.source+'_'+t.externalId].includes(t.uid)) return null;
  const old = [t.source,t.source==='local' ? `local:${t.externalId}` : t.uid,norm(t.artist),norm(t.title)];
  const ids = new Set([ms, t.durationMs || 0, 0]);
  for(const d of ids){
    const raw = storage.getItem('localLyrics.v1.'+JSON.stringify([...old,d]));
    if (raw) return raw;
  }
  return null;
}
export function saveText(t: UnifiedTrack,duration:number,raw:string,storage:Storage) {
  if (!localLyrics(raw,t,duration)) return false;
  const key = lyricsKey(t);
  const previous = storage.getItem(key);
  if (previous && JSON.parse(previous).raw !== raw) storage.setItem(key+'.previous',previous);
  storage.setItem(key, JSON.stringify({raw,ms:durationMs(t,duration)}));
  return true;
}

const stamp = /^\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?\]\s*/;
const wordTag = /<(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?>/g;
const tagMs = (m:RegExpMatchArray, offset:number) =>
  Math.max(0,+m[1]*60000 + +m[2]*1000 + Number((m[3]||'').padEnd(3,'0')) - offset);

function segments(body:string, offset:number, start:number) {
  const tags = [...body.matchAll(wordTag)];
  if (tags.length<2 || tags[0].index!==0 || !body.endsWith(tags.at(-1)![0])) return [];
  const words: NonNullable<LrcLine['words']> = [];
  for(let i=0;i<tags.length-1;i++){
    const a=tags[i], b=tags[i+1];
    const from=tagMs(a,offset), to=tagMs(b,offset);
    const text=body.slice(a.index!+a[0].length,b.index);
    if(from<start || to<=from || /[<>]|\s/u.test(text.trim())) return [];
    if(text.trim()) words.push({text,startMs:from,endMs:to});
  }
  return words;
}

function parseDocument(raw:string, maxMs:number): LyricsResult | null {
  const rows=raw.replace(/^\uFEFF/,'').split(/\r\n?|\n/).map(x=>x.trim());
  const offsets=rows.filter(s=>/^\[offset:/i.test(s));
  const offset=Number(offsets[0]?.match(/^\[offset:\s*([+-]?\d{1,7})\s*\]$/i)?.[1]??0);
  let invalid=offsets.length>1 || offsets.some(s=>!/^\[offset:\s*[+-]?\d{1,7}\s*\]$/i.test(s));
  const plain:LrcLine[]=[];
  const entries=new Map<number, LrcLine>();
  let expanded=0;
  for(const row of rows){
    if(!row || /^\[(ar|ti):.*\]$/i.test(row) || /^\[(al|au|by|re|ve|length|lang|offset):[^\]]*\]$/i.test(row)) continue;
    let body=row;
    const times=new Set<number>();
    for(let m=body.match(stamp);m;m=body.match(stamp)){
      times.add(tagMs(m,offset));
      body=body.slice(m[0].length);
    }
    const text=body.replace(wordTag,'').trim();
    if(text) plain.push({timeSec:-1,text});
    if(!times.size || /\[\d/.test(body)) invalid=true;
    expanded+=times.size*(body.length+1);
    if(expanded>262144) invalid=true;
    if(invalid) continue;
    for(const ms of times){
      const prior=entries.get(ms);
      if(prior?.text){
        if(text && text!==prior.text) {
          prior.text+='\n'+text;
          prior.words=[];
        }
        continue;
      }
      const words=times.size===1 ? segments(body,offset,ms) : [];
      entries.set(ms,{timeSec:ms/1000,text,words});
    }
  }
  if(!plain.length) return null;
  if(invalid) return {lines:plain,synced:false};
  const lines:LrcLine[]=[];
  for(const [,line] of [...entries].sort(([a],[b])=>a-b)){
    if(line.text) lines.push(line);
    else if(lines.length) lines.at(-1)!.endSec??=line.timeSec;
  }
  if(!lines.length || (maxMs>0 && Math.round(lines.at(-1)!.timeSec*1000)>=maxMs)) return {lines:plain,synced:false};
  const complete=lines.every((line,i)=>{
    const end=Math.min(line.endSec??Infinity,lines[i+1]?.timeSec??Infinity);
    return !!line.words?.length && line.words.at(-1)!.endMs<=Math.min(Math.round(end*1000),maxMs || Infinity);
  });
  for(const line of lines){
    if(!complete) delete line.words;
    else line.endSec=line.words!.at(-1)!.endMs/1000;
  }
  return {lines,synced:true};
}

export function parseLrc(raw:string) {
  const parsed=parseDocument(raw,0);
  return parsed?.synced ? parsed.lines : [];
}
export function localLyrics(raw: string, t: UnifiedTrack, duration: number): LyricsResult | null {
  if(!lyricsKey(t) || !raw.trim() || raw.length>65536 || raw.includes('\0')) return null;
  const ms=durationMs(t,duration);
  for(const m of raw.matchAll(/^\s*\[(ar|ti):([^\r\n]*)\]\s*$/gim)) {
    if(m[1].toLowerCase()==='ar' ? artist(m[2])!==artist(t.artist) : norm(m[2])!==norm(t.title)) return null;
  }
  for(const m of raw.matchAll(/^\s*\[length:(\d{1,3}):([0-5]\d)\]\s*$/gim)){
    if(!compatibleDuration(+m[1]*60000 + +m[2]*1000,ms)) return null;
  }
  return parseDocument(raw,ms);
}

export function activeLine(lines: LrcLine[], seconds: number) {
  let lo = 0, hi = lines.length;
  while (lo < hi) {
    const mid = (lo+hi) >>> 1;
    if (lines[mid].timeSec <= seconds) lo = mid+1;
    else hi = mid;
  }
  return lo && seconds < (lines[lo-1].endSec ?? Infinity) ? lo-1 : -1;
}

/** Each selection or import creates a new preview, even for identical text. */
export type LyricsPreview = {key:string, raw:string};
export function approveLyrics(expected: LyricsPreview | null, current: LyricsPreview | null,
                              recordingKey:string, stored:string | null) {
  return expected && current===expected && expected.key===recordingKey && expected.raw===stored ? expected : null;
}
export function manuallyConfirmed(preview: LyricsPreview | null, approved: LyricsPreview | null) {
  return !!preview && preview===approved;
}
