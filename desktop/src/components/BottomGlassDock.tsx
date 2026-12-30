import React, { useEffect, useRef } from 'react';
import {
  IconHeart,
  IconLyrics,
  IconPause,
  IconPlay,
  IconQueue,
  IconRepeat,
  IconRepeatOne,
  IconShuffle,
  IconSkipNext,
  IconSkipPrev,
  IconVolumeMute,
  IconVolumeUp,
} from './AppIcons';
import { usePlaybackTime, usePlayer } from '../state/PlayerContext';
import { formatTime } from '../utils/format';
import { CoverImage } from './CoverImage';
import { SeekBar } from './SeekBar';
import { TrackActionsMenu } from './TrackActionsMenu';

export const BottomGlassDock: React.FC = () => {
  const {
    currentTrack,
    isPlaying,
    isBuffering,
    shuffle,
    toggleShuffle,
    repeatMode,
    cycleRepeatMode,
    togglePlay,
    nextTrack,
    prevTrack,
    volume,
    muted,
    setVolume,
    toggleMute,
    isLiked,
    toggleLike,
    queueOpen,
    setQueueOpen,
    route,
    stageLyrics,
    setStageLyrics,
    navigate,
  } = usePlayer();
  const { currentTime, duration, seek } = usePlaybackTime();

  const volWrapRef = useRef<HTMLDivElement>(null);
  const volumeRef = useRef(volume);
  volumeRef.current = volume;

  useEffect(() => {
    const el = volWrapRef.current;
    if (!el) return;
    const onWheel = (e: WheelEvent) => {
      e.preventDefault();
      setVolume(volumeRef.current + (e.deltaY < 0 ? 5 : -5));
    };
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => el.removeEventListener('wheel', onWheel);
  }, [setVolume]);

  const liked = currentTrack ? isLiked(currentTrack.uid) : false;
  const isRadio = currentTrack?.source === 'radio';
  const volBg = `linear-gradient(90deg, var(--accent) 0%, var(--accent) ${volume}%, rgba(160, 158, 151, 0.34) ${volume}%, rgba(160, 158, 151, 0.34) 100%)`;

  return (
    <div className="bottom-dock-wrap">
      <footer className="bottom-dock" aria-label="Плеєр">
        <div className="dock-controls">
          <button
            type="button"
            className={`pill-icon-btn ${shuffle ? 'active' : ''}`}
            onClick={toggleShuffle}
            title="Випадковий порядок"
            aria-label="Випадковий порядок"
            aria-pressed={shuffle}
          >
            <IconShuffle size={15} />
          </button>
          <button
            type="button"
            className="pill-icon-btn"
            onClick={prevTrack}
            title="Попередній (Alt+←)"
            aria-label="Попередній трек"
          >
            <IconSkipPrev size={16} />
          </button>
          <button
            type="button"
            className="dock-play-btn"
            onClick={togglePlay}
            title={isPlaying ? 'Пауза (Пробіл)' : 'Відтворити (Пробіл)'}
            aria-label={isPlaying ? 'Пауза' : 'Відтворити'}
          >
            {isBuffering ? <span className="spinner" /> : isPlaying ? <IconPause size={17} /> : <IconPlay size={17} />}
          </button>
          <button
            type="button"
            className="pill-icon-btn"
            onClick={nextTrack}
            title="Наступний (Alt+→)"
            aria-label="Наступний трек"
          >
            <IconSkipNext size={16} />
          </button>
          <button
            type="button"
            className={`pill-icon-btn ${repeatMode !== 'off' ? 'active' : ''}`}
            onClick={cycleRepeatMode}
            title={repeatMode === 'one' ? 'Повтор: один трек' : repeatMode === 'all' ? 'Повтор: уся черга' : 'Повтор вимкнено'}
            aria-label="Режим повтору"
            aria-pressed={repeatMode !== 'off'}
          >
            {repeatMode === 'one' ? <IconRepeatOne size={15} /> : <IconRepeat size={15} />}
          </button>
        </div>

        <div className="dock-track-capsule">
          <button
            className="art-img"
            style={{ width: 38, height: 38, borderRadius: 10 }}
            onClick={() => navigate('stage')}
            title="Відкрити 3D-Сцену"
            aria-label="Відкрити 3D-Сцену"
          >
            <CoverImage
              src={currentTrack?.artworkUrl}
              title={currentTrack?.title || 'Music'}
              source={currentTrack?.source || 'local'}
            />
          </button>
          <div className="dock-track-info">
            <div className="dock-track-top">
              <div className="dock-track-titles">
                <div className="dock-track-title" title={currentTrack?.title}>
                  {currentTrack ? currentTrack.title : 'Оберіть трек для відтворення'}
                </div>
                {currentTrack && (
                  <div className="dock-track-artist" title={currentTrack.artist}>
                    {currentTrack.artist}
                  </div>
                )}
              </div>
              <div className={`eq-bars ${isPlaying ? '' : 'paused'}`}>
                <span />
                <span />
                <span />
              </div>
            </div>
            <div className="dock-seek-row">
              <span className="dock-time tabular">{isRadio ? 'LIVE' : formatTime(currentTime)}</span>
              <SeekBar currentTime={currentTime} duration={duration} disabled={isRadio} onSeek={seek} />
              <span className="dock-time tabular">{isRadio ? '∞' : formatTime(duration)}</span>
            </div>
          </div>
          {currentTrack && (
            <>
              <button
                className={`row-icon-btn ${liked ? 'liked' : ''}`}
                style={{ width: 28, height: 28 }}
                onClick={() => void toggleLike(currentTrack)}
                title="Улюблене"
                aria-label="Улюблене"
              >
                <IconHeart size={14} filled={liked} />
              </button>
              <TrackActionsMenu track={currentTrack} buttonSize={28} />
            </>
          )}
        </div>

        <div className="dock-right">
          <button
            className={`pill-icon-btn ${route === 'stage' && stageLyrics ? 'active' : ''}`}
            onClick={() => {
              if (route === 'stage' && stageLyrics) {
                setStageLyrics(false);
              } else {
                setStageLyrics(true);
                navigate('stage');
              }
            }}
            title="Текст пісні (LRCLIB)"
            aria-label="Текст пісні"
          >
            <IconLyrics size={15} />
          </button>
          <button
            type="button"
            className={`pill-icon-btn ${queueOpen ? 'active' : ''}`}
            onClick={() => setQueueOpen(!queueOpen)}
            title="Черга відтворення"
            aria-label="Черга відтворення"
            aria-expanded={queueOpen}
          >
            <IconQueue size={16} />
          </button>
          <div className="vol-wrap" ref={volWrapRef}>
            <button
              className="pill-icon-btn"
              onClick={toggleMute}
              title={muted || volume <= 0 ? 'Увімкнути звук (M)' : `Вимкнути звук (${volume}%, M)`}
              aria-label={muted || volume <= 0 ? 'Увімкнути звук' : 'Вимкнути звук'}
            >
              {volume <= 0 || muted ? <IconVolumeMute size={15} /> : <IconVolumeUp size={15} />}
            </button>
            <input
              type="range"
              className="vol-range"
              min={0}
              max={100}
              value={volume}
              style={{ background: volBg }}
              title={`Гучність: ${volume}%`}
              onChange={(e) => setVolume(Number(e.target.value))}
              aria-label="Гучність"
            />
            <span className="vol-pct tabular hide-sm">{volume}%</span>
          </div>
        </div>
      </footer>
    </div>
  );
};
