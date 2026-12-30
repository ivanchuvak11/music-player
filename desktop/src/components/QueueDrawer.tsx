import React, { useEffect, useRef, useState } from 'react';
import {
  IconChevronDown,
  IconChevronUp,
  IconClose,
  IconInfinity,
  IconRefresh,
} from './AppIcons';
import { usePlayer } from '../state/PlayerContext';
import { CoverImage } from './CoverImage';

export const QueueDrawer: React.FC = () => {
  const {
    queue,
    queueOpen,
    setQueueOpen,
    currentTrack,
    playTrack,
    removeFromQueue,
    moveQueueItem,
    clearQueue,
    autoplayEnabled,
    toggleAutoplay,
    autoplayLoading,
  } = usePlayer();

  const drawerRef = useRef<HTMLElement>(null);
  const [dragIdx, setDragIdx] = useState<number | null>(null);
  const [dragOverIdx, setDragOverIdx] = useState<number | null>(null);

  useEffect(() => {
    if (!queueOpen) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (document.querySelector('.actions-popover')) return;
        setQueueOpen(false);
      }
    };
    const onDocDown = (e: MouseEvent) => {
      const target = e.target as HTMLElement | null;
      if (!drawerRef.current || drawerRef.current.contains(target)) return;
      // Home has a real side-by-side queue at this width. Keep the queue open
      // while users interact with cards, so mousedown does not resize a target
      // before click and keyboard activation still reach the intended item.
      if (window.innerWidth > 590 && target?.closest('.app-main > .home-page')) return;
      if (target?.closest('[aria-label="Черга відтворення"], [aria-label="Черга"], .search-popover, .bottom-dock')) return;
      setQueueOpen(false);
    };
    window.addEventListener('keydown', onKey);
    document.addEventListener('mousedown', onDocDown);
    return () => {
      window.removeEventListener('keydown', onKey);
      document.removeEventListener('mousedown', onDocDown);
    };
  }, [queueOpen, setQueueOpen]);

  return (
    <aside ref={drawerRef} className={`queue-drawer ${queueOpen ? 'open' : ''}`} aria-label="Черга відтворення">
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
        <div>
          <h3 style={{ fontSize: 15.5, fontWeight: 800 }}>Черга відтворення</h3>
          <div style={{ fontSize: 11.5, color: 'var(--text2)' }}>
            {queue.length} треків • перетягуй рядки{autoplayLoading ? ' • добираю схожі...' : ''}
          </div>
        </div>
        <div style={{ display: 'flex', gap: 4, alignItems: 'center', flexWrap: 'wrap', justifyContent: 'flex-end' }}>
          <button
            type="button"
            className={`chip ${autoplayEnabled ? 'active' : ''}`}
            onClick={toggleAutoplay}
            title="Автоматично додавати схожі треки в кінець черги"
          >
            {autoplayLoading ? <IconRefresh size={12} className="spin-icon" /> : <IconInfinity size={13} />}
            <span>Автопідбір</span>
          </button>
          <button className="chip" onClick={clearQueue}>
            Очистити
          </button>
          <button className="row-icon-btn" onClick={() => setQueueOpen(false)} aria-label="Закрити чергу">
            <IconClose size={16} />
          </button>
        </div>
      </div>

      <div className="queue-list">
        {queue.length === 0 ? (
          <div style={{ padding: 16, textAlign: 'center', fontSize: 13, color: 'var(--text2)' }}>
            Черга порожня
          </div>
        ) : (
          queue.map((t, idx) => (
            <div
              key={t.uid}
              draggable
              onDragStart={() => setDragIdx(idx)}
              onDragOver={(e) => {
                e.preventDefault();
                if (dragOverIdx !== idx) setDragOverIdx(idx);
              }}
              onDragLeave={() => {
                if (dragOverIdx === idx) setDragOverIdx(null);
              }}
              onDrop={(e) => {
                e.preventDefault();
                if (dragIdx !== null && dragIdx !== idx) {
                  moveQueueItem(dragIdx, idx);
                }
                setDragIdx(null);
                setDragOverIdx(null);
              }}
              onDragEnd={() => {
                setDragIdx(null);
                setDragOverIdx(null);
              }}
              className={`queue-item ${currentTrack?.uid === t.uid ? 'current' : ''} ${dragOverIdx === idx && dragIdx !== idx ? 'drag-over' : ''}`}
              onClick={() => void playTrack(t, queue)}
            >
              <div className="art-img" style={{ width: 38, height: 38, borderRadius: 9 }}>
                <CoverImage src={t.artworkUrl} title={t.title} source={t.source} />
              </div>
              <div style={{ minWidth: 0 }}>
                <div className="track-name" style={{ fontSize: 12.5 }}>
                  {t.title}
                </div>
                <div className="track-artist" style={{ fontSize: 11 }}>
                  <span className={`source-dot src-${t.source}`} />
                  {t.artist}
                </div>
              </div>
              <div style={{ display: 'flex', gap: 3 }} onClick={(e) => e.stopPropagation()}>
                {idx > 0 && (
                  <button
                    className="row-icon-btn"
                    style={{ width: 28, height: 28 }}
                    title="Вгору"
                    aria-label="Перемістити вгору"
                    onClick={() => moveQueueItem(idx, idx - 1)}
                  >
                    <IconChevronUp size={14} />
                  </button>
                )}
                {idx < queue.length - 1 && (
                  <button
                    className="row-icon-btn"
                    style={{ width: 28, height: 28 }}
                    title="Вниз"
                    aria-label="Перемістити вниз"
                    onClick={() => moveQueueItem(idx, idx + 1)}
                  >
                    <IconChevronDown size={14} />
                  </button>
                )}
                <button
                  className="row-icon-btn"
                  style={{ width: 28, height: 28 }}
                  title="Прибрати"
                  aria-label="Прибрати з черги"
                  onClick={() => removeFromQueue(t.uid)}
                >
                  <IconClose size={14} />
                </button>
              </div>
            </div>
          ))
        )}
      </div>
    </aside>
  );
};
