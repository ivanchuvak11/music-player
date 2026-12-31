import { audioEngine } from '../audio/audioEngine';
import { activeLine, lyricsKey } from '../api/lyricsApi';
import React, { useEffect, useRef, useState } from 'react';
import {
  IconArrowBack,
  IconDisc,
  IconExitFullscreen,
  IconFullscreen,
  IconLyrics,
} from '../components/AppIcons';
import { CoverImage } from '../components/CoverImage';
import { usePlaybackTime, usePlayer } from '../state/PlayerContext';
import { clockParts } from '../utils/format';

export const Stage3DView: React.FC = () => {
  const {
    queue,
    featuredTracks,
    currentTrack,
    playTrack,
    togglePlay,
    repeatMode,
    nextTrack,
    prevTrack,
    lyrics,
    lyricsSynced,
    lyricsLoading, importLyrics, confirmLyrics, isPlaying, isBuffering, lyricRaw, lyricsVerified,
    stageLyrics,
    setStageLyrics,
    navigate,
  } = usePlayer();
  const { currentTime, duration, seek } = usePlaybackTime();

  const [clock, setClock] = useState(() => clockParts());
  const [isFullscreen, setIsFullscreen] = useState(Boolean(document.fullscreenElement));
  const wheelLockRef = useRef(0);
  const manualScrollPauseUntilRef = useRef(0);
  const activeLyricRef = useRef<HTMLButtonElement | null>(null);

  useEffect(() => {
    const timer = window.setInterval(() => setClock(clockParts()), 10000);
    const onFsChange = () => setIsFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener('fullscreenchange', onFsChange);
    return () => {
      window.clearInterval(timer);
      document.removeEventListener('fullscreenchange', onFsChange);
    };
  }, []);

  const pool = queue.length > 0 ? queue : featuredTracks;
  const currentIdx = Math.max(0, pool.findIndex((t) => t.uid === currentTrack?.uid));
  const getAt = (offset: number) => {
    const index = currentIdx + offset;
    if (repeatMode !== 'all' || !pool.length) return pool[index] ?? null;
    return pool[(index + pool.length) % pool.length];
  };

  // HTML timeupdate can be hundreds of milliseconds apart. Sample the media clock
  // only while this panel is visible. No wall-clock extrapolation across buffering.
  const [sample,setSample] = useState<{lines:typeof lyrics,time:number,position:number}>();
  useEffect(() => {
    if (!stageLyrics || !lyricsSynced || !lyricsVerified || !isPlaying || isBuffering) {
      setSample(undefined);
      return;
    }
    const tick = () => {
      const position=audioEngine.positionSeconds();
      setSample(old=>old?.lines===lyrics && old.time===currentTime && old.position===position
        ? old : {lines:lyrics,time:currentTime,position});
    };
    const timer=window.setInterval(tick,32);
    return ()=>window.clearInterval(timer);
  },[stageLyrics,lyricsSynced,lyricsVerified,isPlaying,isBuffering,lyrics,currentTime]);
  const position = isPlaying && !isBuffering && sample?.lines===lyrics && sample.time===currentTime
    ? sample.position : currentTime;
  const activeLyricIdx = lyricsSynced && lyricsVerified ? activeLine(lyrics,position) : -1;
  const positionMs = Math.floor(position*1000+1e-6);
  const key = lyricsKey(currentTrack,duration);
  const [errorKey,setErrorKey] = useState('');
  useEffect(() => { manualScrollPauseUntilRef.current = 0; setErrorKey(''); }, [key]);

  useEffect(() => {
    if (!stageLyrics || !lyricsSynced || activeLyricIdx < 0) return;
    if (Date.now() < manualScrollPauseUntilRef.current) return;
    activeLyricRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }, [stageLyrics, lyricsSynced, activeLyricIdx, key, lyrics]);

  const rawOffsets = pool.length <= 1 ? [0] : pool.length <= 3 ? [-1, 0, 1] : [-2, -1, 0, 1, 2];
  const seenUids = new Set<string>();
  const carouselItems = rawOffsets
    .map((off) => ({ off, item: getAt(off) }))
    .filter(({ off, item }) => {
      if (!item) return false;
      if (off === 0) {
        seenUids.add(item.uid);
        return true;
      }
      if (seenUids.has(item.uid)) return false;
      seenUids.add(item.uid);
      return true;
    });

  const toggleFullscreen = () => {
    if (!document.fullscreenElement) {
      void document.documentElement.requestFullscreen?.().catch(() => {});
    } else {
      void document.exitFullscreen?.().catch(() => {});
    }
  };

  return (
    <>
      <div className="stage-clock">
        <div className="date">
          {clock.date}
          {currentTrack ? ` • ${currentTrack.source.toUpperCase()}` : ''}
        </div>
        <div className="time tabular">{clock.time}</div>
      </div>

      <div
        className="stage-center"
        onWheel={(e) => {
          if (stageLyrics || pool.length <= 1) return;
          const now = Date.now();
          if (now - wheelLockRef.current < 350) return;
          wheelLockRef.current = now;
          if (e.deltaY > 0 || e.deltaX > 0) nextTrack();
          else prevTrack();
        }}
      >
        {stageLyrics && currentTrack ? (
          <div className="stage-lyrics-split">
            <div className="bh-card pos-0" style={{ margin: '0 auto' }} onClick={togglePlay}>
              <div className="bh-card-art">
                <CoverImage src={currentTrack.artworkUrl} title={currentTrack.title} source={currentTrack.source} eager quality="high" />
              </div>
              <div className="meta">
                <div style={{ fontSize: 15, fontWeight: 800, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {currentTrack.title}
                </div>
                <div style={{ fontSize: 12, opacity: 0.82, marginTop: 2, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {currentTrack.artist}
                </div>
              </div>
            </div>
            <div
              className="lyrics-col" key={key}
              onWheel={() => {
                manualScrollPauseUntilRef.current = Date.now() + 6000;
              }}
              onTouchStart={() => {
                manualScrollPauseUntilRef.current = Date.now() + 6000;
              }}
            >
              {key && <details style={{marginBottom:12}}>
                <summary>Додати свій текст або LRC</summary>
                <form onSubmit={e=>{
                  e.preventDefault();
                  const form = e.currentTarget;
                  if (importLyrics(String(new FormData(form).get('lyrics') ?? ''))) {
                    setErrorKey('');
                    form.reset();
                    form.closest('details')!.open=false;
                  } else setErrorKey(key);
                }}>
                  <textarea name="lyrics" aria-label="Текст пісні" maxLength={65536} required rows={5} style={{width:'100%'}} />
                  {lyricRaw && <button type="button" onClick={e=>{
                    const input=e.currentTarget.form?.querySelector('textarea');
                    if(input && !input.value) input.value=lyricRaw;
                  }}>Вставити збережений оригінал</button>}
                  <button type="submit">Зберегти для перегляду</button>
                  {errorKey===key && <p role="alert">Перевірте назву, виконавця, час і доступне місце.</p>}
                </form>
              </details>}
              {lyrics.length>0 && !lyricsVerified && lyricRaw && <div role="status">
                Версію не підтверджено. Звірте запис і вступ.
                <button type="button" onClick={()=>{ if(!confirmLyrics()) setErrorKey(key); }}>
                  Звірив текст, запис і вступ
                </button>
              </div>}
              {lyricsVerified && <div>Підтверджено вручну</div>}
              {lyricsSynced && lyricsVerified && <div>{lyrics.every(l=>l.words?.length)
                ? 'За словами · мітки з файла' : 'За рядками · мітки з файла'}</div>}
              {lyricsLoading ? (
                <div style={{ display: 'flex', alignItems: 'center', gap: 10, color: '#FAF7F2', opacity: 0.8 }}>
                  <span className="spinner" />
                  <span>Завантаження…</span>
                </div>
              ) : lyrics.length === 0 ? (
                <div style={{ color: '#FAF7F2', opacity: 0.78, fontSize: 16 }}>
                  Для цього запису немає підтвердженого тексту.
                </div>
              ) : !lyricsSynced ? (
                <>
                  <div style={{ marginBottom: 6 }}>
                    <span className="src-badge" style={{ position: 'static', display: 'inline-block' }}>
                      Текст без таймкодів
                    </span>
                  </div>
                  {lyrics.map((line, i) => (
                    <div key={i} className="lyric-plain">
                      {line.text}
                    </div>
                  ))}
                </>
              ) : (
                lyrics.map((line, i) => {
                  const active = i === activeLyricIdx;
                  return (
                    <button
                      key={`${line.timeSec}-${i}`}
                      ref={active ? activeLyricRef : null}
                      className={`lyric-btn ${active ? 'active' : ''}`}
                      disabled={!lyricsVerified} style={{whiteSpace:'pre-wrap'}}
                      onClick={() => seek(line.timeSec)}
                    >
                      {active && line.words?.length ? line.words.map((w,j)=>
                        <span key={j} className={positionMs>=w.startMs && positionMs<w.endMs?'lyric-word-now':''}>{w.text}</span>
                      ) : line.text}
                    </button>
                  );
                })
              )}
            </div>
          </div>
        ) : (
          <div className="bh-carousel">
            {carouselItems.map(({ off, item }) => {
              if (!item) return null;
              const cls = off === 0 ? 'pos-0' : off === -1 ? 'pos-m1' : off === 1 ? 'pos-p1' : off === -2 ? 'pos-m2' : 'pos-p2';
              return (
                <div
                  key={`${item.uid}-${off}`}
                  className={`bh-card ${cls}`}
                  onClick={() => (off === 0 ? togglePlay() : void playTrack(item, pool))}
                >
                  <div className="bh-card-art">
                    <CoverImage src={item.artworkUrl} title={item.title} source={item.source} eager quality="high" />
                  </div>
                  <div className="meta">
                    <div style={{ fontSize: off === 0 ? 15 : 12.5, fontWeight: 800, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                      {item.title}
                    </div>
                    <div style={{ fontSize: 11.5, opacity: 0.82, marginTop: 2, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                      {item.artist}
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </div>

      <div className="stage-controls-bar" role="toolbar" aria-label="Керування 3D-сценою">
        <button
          type="button"
          className={`stage-ctrl-btn ${stageLyrics ? 'active' : ''}`}
          onClick={() => setStageLyrics(!stageLyrics)}
        >
          {stageLyrics ? <IconDisc size={14} /> : <IconLyrics size={14} />}
          <span>{stageLyrics ? '3D-карусель' : 'Текст пісні'}</span>
        </button>
        <button
          type="button"
          className="stage-ctrl-btn"
          onClick={toggleFullscreen}
          title={isFullscreen ? 'Вийти з повноекранного режиму' : 'На весь екран'}
        >
          {isFullscreen ? <IconExitFullscreen size={14} /> : <IconFullscreen size={14} />}
          <span>{isFullscreen ? 'Згорнути' : 'На весь екран'}</span>
        </button>
        <button
          type="button"
          className="stage-ctrl-btn"
          onClick={() => navigate('home')}
        >
          <IconArrowBack size={14} />
          <span>До стрічки</span>
        </button>
      </div>
    </>
  );
};
