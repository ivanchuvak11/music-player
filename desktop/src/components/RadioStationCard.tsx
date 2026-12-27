import React from 'react';
import { IconHeart } from './AppIcons';
import type { RadioStation } from '../types/music';
import { CoverImage } from './CoverImage';

interface RadioStationCardProps {
  station: RadioStation;
  isCurrentPlaying: boolean;
  isFavorite: boolean;
  compact?: boolean;
  onPlay: () => void;
  onToggleFavorite: () => void;
}

export const RadioStationCard: React.FC<RadioStationCardProps> = ({
  station,
  isCurrentPlaying,
  isFavorite,
  compact = false,
  onPlay,
  onToggleFavorite,
}) => {
  const artSize = compact ? 58 : 66;
  const metaText = compact
    ? `${station.country || 'Онлайн'} • LIVE`
    : `${station.country || 'Онлайн'} • ${station.codec || 'MP3'}${station.bitrate ? ` ${station.bitrate} kbps` : ''}`;

  return (
    <div
      className="surface-card"
      role="button"
      tabIndex={0}
      style={{
        display: 'flex',
        gap: 14,
        alignItems: 'center',
        cursor: 'pointer',
        borderColor: isCurrentPlaying ? 'var(--accent)' : undefined,
      }}
      onClick={onPlay}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          onPlay();
        }
      }}
    >
      <div className="art-img" style={{ width: artSize, height: artSize, borderRadius: compact ? 12 : 13 }}>
        <CoverImage src={station.logoUrl} title={station.name} source="radio" />
      </div>
      <div style={{ flex: 1, minWidth: 0 }}>
        <div style={{ fontSize: compact ? 14.5 : 15, fontWeight: 700, display: 'flex', alignItems: 'center', gap: 8 }}>
          <span style={{ whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{station.name}</span>
          {isCurrentPlaying && (
            <div className="eq-bars">
              <span />
              <span />
              <span />
            </div>
          )}
        </div>
        <div style={{ fontSize: 12, color: 'var(--text2)', marginTop: 3, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
          {metaText}
        </div>
        {!compact && (
          <div style={{ fontSize: 11.5, color: 'var(--accent)', fontWeight: 700, marginTop: 5 }}>● LIVE</div>
        )}
      </div>
      <button
        type="button"
        className={`row-icon-btn ${isFavorite ? 'liked' : ''}`}
        onClick={(e) => {
          e.stopPropagation();
          onToggleFavorite();
        }}
        title={isFavorite ? 'Прибрати з обраних' : 'Додати в обрані'}
        aria-label="Обрана станція"
      >
        <IconHeart size={16} filled={isFavorite} />
      </button>
    </div>
  );
};
