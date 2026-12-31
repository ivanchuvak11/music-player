import React, { useState } from 'react';
import { IconAdd, IconHeart } from './AppIcons';
import { usePlayer } from '../state/PlayerContext';
import type { UnifiedTrack } from '../types/music';
import { formatDurationMs, getTrackSourceLabel } from '../utils/format';
import { CoverImage } from './CoverImage';
import { TrackActionsMenu } from './TrackActionsMenu';

interface TrackRowProps {
  track: UnifiedTrack;
  contextList?: UnifiedTrack[];
  continuous?: boolean;
}

const TrackRowInner: React.FC<TrackRowProps> = ({ track, contextList, continuous = false }) => {
  const { currentTrack, isPlaying, playTrack, togglePlay, isLiked, toggleLike, addToQueue } = usePlayer();
  const [menuOpen, setMenuOpen] = useState(false);
  const playing = currentTrack?.uid === track.uid;
  const liked = isLiked(track.uid);

  const sourceLabel = getTrackSourceLabel(track.source);

  return (
    <div
      className={`track-row ${playing ? 'playing' : ''}`}
      onClick={() => (playing ? togglePlay() : void playTrack(track, contextList, 0, continuous))}
      onContextMenu={(e) => {
        e.preventDefault();
        setMenuOpen(true);
      }}
      role="button"
      tabIndex={0}
      onKeyDown={(e) => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          if (playing) togglePlay();
          else void playTrack(track, contextList, 0, continuous);
        }
      }}
    >
      <div className="art-img" style={{ width: 44, height: 44, borderRadius: 10 }}>
        <CoverImage src={track.artworkUrl} title={track.title} source={track.source} />
      </div>
      <div style={{ minWidth: 0 }}>
        <div className="track-name">{track.title}</div>
        <div className="track-artist">
          <span className={`source-dot src-${track.source}`} />
          {track.artist} • {sourceLabel}
        </div>
      </div>
      {playing ? (
        <div className={`eq-bars ${isPlaying ? '' : 'paused'}`}>
          <span />
          <span />
          <span />
        </div>
      ) : (
        <span className="track-dur tabular">{formatDurationMs(track.durationMs, track.source === 'radio')}</span>
      )}
      <button
        className="row-icon-btn hide-sm"
        onClick={(e) => {
          e.stopPropagation();
          addToQueue(track);
        }}
        title="Додати в чергу"
        aria-label="Додати в чергу"
      >
        <IconAdd size={15} />
      </button>
      <button
        className={`row-icon-btn ${liked ? 'liked' : ''}`}
        onClick={(e) => {
          e.stopPropagation();
          void toggleLike(track);
        }}
        title={liked ? 'Прибрати з улюблених' : 'Додати в улюблені'}
        aria-label="Улюблене"
      >
        <IconHeart size={15} filled={liked} />
      </button>
      <TrackActionsMenu
        track={track}
        openExternal={menuOpen}
        onExternalClose={() => setMenuOpen(false)}
      />
    </div>
  );
};

export const TrackRow = React.memo(TrackRowInner);
