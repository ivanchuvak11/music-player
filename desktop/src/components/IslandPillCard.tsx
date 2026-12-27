import React, { useEffect, useRef, useState } from 'react';
import {
  IconClose,
  IconPause,
  IconPlay,
  IconSkipNext,
  IconSkipPrev,
} from './AppIcons';
import type { UnifiedTrack } from '../types/music';
import { CoverImage } from './CoverImage';
import { SeekBar } from './SeekBar';

interface IslandPillCardProps {
  track: UnifiedTrack | null;
  isPlaying: boolean;
  isBuffering: boolean;
  currentTime: number;
  duration: number;
  accentColor?: string;
  volume?: number;
  draggableRegion?: boolean;
  className?: string;
  onPlayPause: () => void;
  onPrev: () => void;
  onNext: () => void;
  onSeek: (sec: number) => void;
  onClose: () => void;
  onVolumeDelta?: (delta: number) => void;
}

export const IslandPillCard: React.FC<IslandPillCardProps> = ({
  track,
  isPlaying,
  isBuffering,
  currentTime,
  duration,
  accentColor,
  volume,
  draggableRegion = false,
  className = 'native-island-card',
  onPlayPause,
  onPrev,
  onNext,
  onSeek,
  onClose,
  onVolumeDelta,
}) => {
  const isRadio = track?.source === 'radio';
  const dragProps = draggableRegion ? { 'data-tauri-drag-region': '' } : {};
  const [volFlash, setVolFlash] = useState<number | null>(null);
  const cardRef = useRef<HTMLDivElement>(null);
  const timerRef = useRef<number | null>(null);
  const volRef = useRef(volume ?? 74);
  volRef.current = volume ?? volRef.current;
  const volFlashRef = useRef<number | null>(null);
  volFlashRef.current = volFlash;
  const onVolumeDeltaRef = useRef(onVolumeDelta);
  onVolumeDeltaRef.current = onVolumeDelta;

  useEffect(() => {
    return () => {
      if (timerRef.current) window.clearTimeout(timerRef.current);
    };
  }, []);

  useEffect(() => {
    const el = cardRef.current;
    if (!el || !onVolumeDelta) return;
    const onWheel = (e: WheelEvent) => {
      const cb = onVolumeDeltaRef.current;
      if (!cb) return;
      e.preventDefault();
      const delta = e.deltaY < 0 ? 5 : -5;
      cb(delta);
      const next = Math.max(0, Math.min(100, (volFlashRef.current ?? volRef.current) + delta));
      setVolFlash(next);
      if (timerRef.current) window.clearTimeout(timerRef.current);
      timerRef.current = window.setTimeout(() => setVolFlash(null), 1100);
    };
    el.addEventListener('wheel', onWheel, { passive: false });
    return () => el.removeEventListener('wheel', onWheel);
  }, [Boolean(onVolumeDelta)]);

  const subtitle =
    volFlash !== null
      ? `Гучність: ${volFlash}%`
      : isBuffering
        ? 'Завантаження потоку...'
        : track?.artist || 'Відкрий плеєр';

  return (
    <div
      ref={cardRef}
      className={className}
      style={{ borderColor: isPlaying && accentColor ? accentColor : undefined }}
      role={draggableRegion ? undefined : 'region'}
      aria-label={draggableRegion ? undefined : 'Плаваючий острівець плеєра'}
      {...dragProps}
    >
      <div className="island-art-circle" {...dragProps}>
        <CoverImage
          src={track?.artworkUrl}
          title={track?.title || 'Music'}
          source={track?.source || 'local'}
        />
      </div>
      <div style={{ flex: 1, minWidth: 0 }} {...dragProps}>
        <div
          style={{
            fontSize: 13,
            fontWeight: 600,
            whiteSpace: 'nowrap',
            overflow: 'hidden',
            textOverflow: 'ellipsis',
            color: '#F3EFE6',
          }}
        >
          {track?.title || 'Нічого не грає'}
        </div>
        <div
          style={{
            fontSize: 11,
            color: '#A09E97',
            marginTop: 1,
            whiteSpace: 'nowrap',
            overflow: 'hidden',
            textOverflow: 'ellipsis',
          }}
        >
          {subtitle}
        </div>
        <SeekBar
          currentTime={currentTime}
          duration={duration}
          disabled={isRadio}
          accentColor={accentColor}
          height={3.5}
          onSeek={onSeek}
        />
      </div>
      <div style={{ display: 'flex', alignItems: 'center', gap: 2 }}>
        <button
          className="pill-icon-btn"
          style={{ width: 32, height: 32, color: '#F3EFE6' }}
          onClick={onPrev}
          aria-label="Попередній"
        >
          <IconSkipPrev size={15} />
        </button>
        <button
          className="island-play-circle"
          style={accentColor ? { background: accentColor, color: '#111216' } : undefined}
          onClick={onPlayPause}
          aria-label={isPlaying ? 'Пауза' : 'Відтворити'}
        >
          {isBuffering ? (
            <span className="spinner" style={{ width: 15, height: 15 }} />
          ) : isPlaying ? (
            <IconPause size={16} />
          ) : (
            <IconPlay size={16} />
          )}
        </button>
        <button
          className="pill-icon-btn"
          style={{ width: 32, height: 32, color: '#F3EFE6' }}
          onClick={onNext}
          aria-label="Наступний"
        >
          <IconSkipNext size={15} />
        </button>
        <button
          className="pill-icon-btn"
          style={{ width: 28, height: 28, color: '#A09E97' }}
          onClick={onClose}
          aria-label="Сховати острівець"
        >
          <IconClose size={14} />
        </button>
      </div>
    </div>
  );
};
