import test from 'node:test';
import assert from 'node:assert/strict';
import { sequenceMix } from '../src/utils/mixSequence.ts';

const song = ([title,artist,genre]) => ({uid:artist+':'+title, title, artist, genre, source:'youtube'});
const cases = [
  ["declared genre beats ambiguous title",["Rock garden","A","jazz"],["Rock garden","A","jazz"],[["Rock anthem","B","rock"],["Live Forever","C","jazz"],["Untitled","C","jazz"]],[1]],
  ["Український джаз",["Мої хвилі","Астра","джаз"],["Мої хвилі","Астра","джаз"],[["Power","Loud","metal"],["Night","Cloud","jazz"],["Світанок","Липа","jazz"]],[2,1]],
  ["artist and versions",["North","Amber",""],["North","Amber",""],[["Else","Guest",""],["South (Remix)","Amber",""],["West","Amber - Topic",""]],[2]],
  ["genre drift",["Start","Alpha","ambient"],["Step","Beta","ambient"],[["Dance","Beta","techno"],["Glow","Gamma","ambient"],["Heat","Alpha","metal"]],[1]],
  ["weak",["Untitled","Unknown",""],["Untitled","Unknown",""],[["Hello","Other",""],["Title","Unknown",""]],[]],
  ["diversity",["Root","Origin","folk"],["Root","Origin","folk"],[["First","Artist A","folk"],["Second","Artist A","folk"],["Third","Artist B","folk"]],[0,2,1]],
  ["explicit mood",["Chill","North","lofi"],["Chill","North","lofi"],[["Day","Guest","lo fi"],["Chill rain","South","lofi"]],[1,0]],
  ["current artist",["Вітер","Бузок","рок"],["Night","Beacon","rock"],[["Sky","Other","rock"],["Dust","Beacon","rock"]],[1,0]],
  ["cross script",["Річка","Ліра","хіп хоп"],["Річка","Ліра","хіп хоп"],[["Місто","Ліра","metal"],["Thin ice","Other","rap"],["Пісня","Тінь","реп"]],[2,1]],
  ["no substring style",["Rocket","North",""],["Rocket","North",""],[["Beat","South","rock"]],[]],
  ["anchor survives sparse metadata",["Shore","Amber",""],["Sun","Beacon",""],[["Cloud","Beacon",""],["Moon","Amber",""]],[1]],
];
for (const [name,origin,current,rows,expected] of cases) {
  test(name, () => {
    const pool = rows.map(song);
    assert.deepEqual(sequenceMix(pool, song(current), song(origin)).map(t => pool.indexOf(t)), expected);
  });
}
