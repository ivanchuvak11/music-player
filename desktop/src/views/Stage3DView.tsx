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
    nextTrack,
    prevTrack,
    lyrics,
    lyricsSynced,
    lyricsLoading,
    stageLyrics,
    setStageLyrics,
    navigate,
  } = usePlayer();
  const { currentTime, seek } = usePlaybackTime();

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
  const getAt = (offset: number) => (pool.length ? pool[(currentIdx + offset + pool.length * 10) % pool.length] : null);

  let activeLyricIdx = -1;
  if (lyricsSynced) {
    for (let i = 0; i < lyrics.length; i++) {
      if (currentTime >= lyrics[i].timeSec) activeLyricIdx = i;
      else break;
    }
  }

  useEffect(() => {
    if (!stageLyrics || !lyricsSynced || activeLyricIdx < 0) return;
    if (Date.now() < manualScrollPauseUntilRef.current) return;
    activeLyricRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' });
  }, [stageLyrics, lyricsSynced, activeLyricIdx]);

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
              className="lyrics-col"
              onWheel={() => {
                manualScrollPauseUntilRef.current = Date.now() + 6000;
              }}
              onTouchStart={() => {
                manualScrollPauseUntilRef.current = Date.now() + 6000;
              }}
            >
              {lyricsLoading ? (
                <div style={{ display: 'flex', alignItems: 'center', gap: 10, color: '#FAF7F2', opacity: 0.8 }}>
                  <span className="spinner" />
                  <span>Шукаємо текст на LRCLIB...</span>
                </div>
              ) : lyrics.length === 0 ? (
                <div style={{ color: '#FAF7F2', opacity: 0.78, fontSize: 16 }}>
                  Для цього треку текст на LRCLIB не знайдено.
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
                      onClick={() => seek(line.timeSec)}
                    >
                      {line.text}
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
