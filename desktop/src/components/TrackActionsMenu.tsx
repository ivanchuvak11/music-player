import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { IconAdd, IconCopy, IconListEnd, IconMoreHoriz, IconPlaylistAdd } from './AppIcons';
import { usePlayer } from '../state/PlayerContext';
import type { UnifiedTrack } from '../types/music';

interface TrackActionsMenuProps {
  track: UnifiedTrack;
  openExternal?: boolean;
  onExternalClose?: () => void;
  buttonClassName?: string;
  buttonSize?: number;
}

export const TrackActionsMenu: React.FC<TrackActionsMenuProps> = ({
  track,
  openExternal = false,
  onExternalClose,
  buttonClassName = 'row-icon-btn',
  buttonSize,
}) => {
  const { playlists, playNext, addToQueue, addTrackToPlaylist, createPlaylist, showToast } = usePlayer();
  const [open, setOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [newPlName, setNewPlName] = useState('');
  const [pos, setPos] = useState<{ top: number; left: number; openUp: boolean } | null>(null);
  const wrapRef = useRef<HTMLDivElement>(null);
  const popoverRef = useRef<HTMLDivElement>(null);

  const isOpen = open || openExternal;

  const close = () => {
    setOpen(false);
    setCreating(false);
    setNewPlName('');
    onExternalClose?.();
  };

  useLayoutEffect(() => {
    if (!isOpen || !wrapRef.current) return;
    const rect = wrapRef.current.getBoundingClientRect();
    const measuredH = popoverRef.current?.offsetHeight || 280;
    const spaceBelow = window.innerHeight - rect.bottom - 12;
    const spaceAbove = rect.top - 12;
    const openUp = spaceBelow < measuredH && spaceAbove > spaceBelow;
    const left = Math.max(8, Math.min(window.innerWidth - 244, rect.right - 236));
    const top = openUp
      ? Math.max(8 + measuredH, rect.top - 6)
      : Math.max(8, Math.min(window.innerHeight - measuredH - 8, rect.bottom + 6));
    setPos((prev) =>
      prev && prev.top === top && prev.left === left && prev.openUp === openUp ? prev : { top, left, openUp },
    );
  }, [isOpen, playlists.length, creating]);

  useEffect(() => {
    if (!isOpen) {
      setPos(null);
      return;
    }
    const updatePosition = () => {
      if (!wrapRef.current) return;
      const rect = wrapRef.current.getBoundingClientRect();
      const openUp = window.innerHeight - rect.bottom < 270 && rect.top > 200;
      const left = Math.max(8, Math.min(window.innerWidth - 244, rect.right - 236));
      const top = openUp ? Math.max(8, rect.top - 6) : Math.min(window.innerHeight - 16, rect.bottom + 6);
      setPos({ top, left, openUp });
    };
    updatePosition();

    const onDocClick = (e: MouseEvent) => {
      const path = e.composedPath();
      if (
        (wrapRef.current && path.includes(wrapRef.current)) ||
        (popoverRef.current && path.includes(popoverRef.current))
      ) {
        return;
      }
      close();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopImmediatePropagation();
        close();
      }
    };
    const onScroll = (e: Event) => {
      if (popoverRef.current && popoverRef.current.contains(e.target as Node)) return;
      close();
    };
    document.addEventListener('click', onDocClick);
    window.addEventListener('keydown', onKey, true);
    window.addEventListener('resize', close);
    window.addEventListener('scroll', onScroll, true);
    return () => {
      document.removeEventListener('click', onDocClick);
      window.removeEventListener('keydown', onKey, true);
      window.removeEventListener('resize', close);
      window.removeEventListener('scroll', onScroll, true);
    };
  }, [isOpen]);

  const handleCopy = async () => {
    const label = track.artist ? `${track.artist} — ${track.title}` : track.title;
    try {
      await navigator.clipboard.writeText(label);
      showToast('Скопійовано');
    } catch {
      showToast('Не вдалося скопіювати');
    }
    close();
  };

  const handleCreateAndAdd = async () => {
    const name = newPlName.trim();
    if (!name) return;
    const id = await createPlaylist(name);
    if (id) {
      await addTrackToPlaylist(id, track);
    }
    close();
  };

  return (
    <div
      className="actions-menu-wrap"
      ref={wrapRef}
      onClick={(e) => e.stopPropagation()}
      onMouseDown={(e) => e.stopPropagation()}
    >
      <button
        type="button"
        className={buttonClassName}
        style={buttonSize ? { width: buttonSize, height: buttonSize } : undefined}
        onClick={(e) => {
          e.stopPropagation();
          if (isOpen) close();
          else setOpen(true);
        }}
        title="Дії з треком"
        aria-label="Дії з треком"
        aria-expanded={isOpen}
      >
        <IconMoreHoriz size={15} />
      </button>

      {isOpen &&
        pos &&
        createPortal(
          <div
            ref={popoverRef}
            className={`actions-popover ${pos.openUp ? 'up' : ''}`}
            role="menu"
            style={{
              position: 'fixed',
              top: pos.top,
              left: pos.left,
              right: 'auto',
              bottom: 'auto',
              transform: pos.openUp ? 'translateY(-100%)' : undefined,
            }}
            onClick={(e) => e.stopPropagation()}
            onMouseDown={(e) => e.stopPropagation()}
          >
            <button
              type="button"
              className="actions-item"
              onClick={() => {
                playNext(track);
                close();
              }}
            >
              <IconPlaylistAdd size={14} />
              <span>Грати наступним</span>
            </button>
            <button
              type="button"
              className="actions-item"
              onClick={() => {
                addToQueue(track);
                close();
              }}
            >
              <IconListEnd size={14} />
              <span>Додати в кінець черги</span>
            </button>

            <div className="actions-sep" />

            <div className="actions-heading">Додати у плейліст</div>
            {playlists.length > 0 && (
              <div className="actions-scroll">
                {playlists.map((pl) => (
                  <button
                    key={pl.id}
                    type="button"
                    className="actions-item"
                    onClick={() => {
                      void addTrackToPlaylist(pl.id, track);
                      close();
                    }}
                  >
                    <IconAdd size={13} />
                    <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{pl.name}</span>
                  </button>
                ))}
              </div>
            )}

            {creating ? (
              <div className="actions-create-row">
                <input
                  type="text"
                  className="actions-create-input"
                  placeholder="Назва плейліста..."
                  value={newPlName}
                  autoFocus
                  onChange={(e) => setNewPlName(e.target.value)}
                  onKeyDown={(e) => {
                    e.stopPropagation();
                    if (e.key === 'Enter') void handleCreateAndAdd();
                    if (e.key === 'Escape') close();
                  }}
                />
                <button
                  type="button"
                  className="chip active"
                  style={{ height: 28, padding: '0 10px' }}
                  onClick={() => void handleCreateAndAdd()}
                >
                  OK
                </button>
              </div>
            ) : (
              <button type="button" className="actions-item accent" onClick={() => setCreating(true)}>
                <IconAdd size={14} />
                <span>Новий плейліст...</span>
              </button>
            )}

            <div className="actions-sep" />

            <button type="button" className="actions-item" onClick={() => void handleCopy()}>
              <IconCopy size={14} />
              <span>Копіювати назву</span>
            </button>
          </div>,
          document.body,
        )}
    </div>
  );
};
