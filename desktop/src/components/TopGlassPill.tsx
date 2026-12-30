import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  BrandMark,
  IconAdd,
  IconArrowBack,
  IconClose,
  IconDisc,
  IconHeart,
  IconLibrary,
  IconMaximizeWindow,
  IconMinimizeWindow,
  IconPause,
  IconPlay,
  IconProfile,
  IconRadio,
  IconRestoreWindow,
  IconSearch,
  IconSliders,
  IconSparkles,
} from './AppIcons';
import type { SearchIssue, SearchScope, SearchSource } from '../api/musicApi';
import { useTrackSearch } from './useTrackSearch';
import {
  closeMainWindow,
  isMainWindowMaximized,
  isTauriRuntime,
  minimizeMainWindow,
  startMainWindowDragging,
  toggleMaximizeMainWindow,
} from '../bridge/tauriBridge';
import { usePlayer } from '../state/PlayerContext';
import type { AppRoute, UnifiedTrack } from '../types/music';
import { formatDurationMs, getTrackSourceLabel } from '../utils/format';
import { buildSearchPlaybackQueue } from '../utils/playbackQueue';
import { suggestLayoutFix } from '../utils/smartSearch';
import { CoverImage } from './CoverImage';
import { TrackActionsMenu } from './TrackActionsMenu';

const QUICK_CHIPS = [
  'Японська музика',
  'Українські хіти',
  'Phonk',
  'Lofi',
  'Anime OST',
  'Jazz',
];

const SOURCE_LABELS: Record<SearchSource, string> = {
  youtube: 'YouTube', soundcloud: 'SoundCloud', radio: 'Радіо',
};
const ISSUE_LABELS: Record<SearchIssue, string> = {
  timeout: 'Час очікування вичерпано',
  rate: 'Ліміт запитів вичерпано',
  auth: 'Потрібен доступ',
  invalid: 'Не вдалося прочитати відповідь',
  unavailable: 'Джерело недоступне',
};

export const TopGlassPill: React.FC = () => {
  const {
    route,
    navigate,
    currentTrack,
    isPlaying,
    togglePlay,
    playTrack,
    addToQueue,
    isLiked,
    toggleLike,
    queueOpen,
    searchHistory = [],
    saveSearchQuery,
    removeSearchQuery,
    clearSearchHistory,
    localTracks = [],
  } = usePlayer();

  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<SearchScope>('all');
  const [songsOnly, setSongsOnly] = useState<boolean>();
  const [composing, setComposing] = useState(false);

  const hasActiveQuery = Boolean(query.trim());
  // Keep active search session alive even if user temporarily minimizes search view,
  // so reopening search does not re-issue network requests or drop loaded results.
  const searchSessionEnabled = (open || hasActiveQuery) && !composing;

  const { session, intent, ranked, merged, statuses, offline, loading, failed, effectiveSongsOnly } =
    useTrackSearch(query, filter, songsOnly, localTracks, searchSessionEnabled);
  const [selection, setSelection] = useState<{ session: typeof session; track: UnifiedTrack }>();
  const activeIdx = selection?.session === session ? merged.indexOf(selection.track) : -1;
  const tauriMode = isTauriRuntime();
  const [winMaximized, setWinMaximized] = useState(true);

  useEffect(() => {
    if (!tauriMode) return;
    let active = true;
    const syncMax = () => {
      void isMainWindowMaximized().then((m) => {
        if (active) setWinMaximized(m);
      });
    };
    syncMax();
    window.addEventListener('resize', syncMax);
    return () => {
      active = false;
      window.removeEventListener('resize', syncMax);
    };
  }, [tauriMode]);

  const handleToggleMaximize = async () => {
    const next = await toggleMaximizeMainWindow();
    setWinMaximized(next);
  };

  const handlePillMouseDown = (e: React.MouseEvent<HTMLElement>) => {
    if (!tauriMode || e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, a, .pill-search-wrap')) return;
    if (e.detail === 2) return;
    void startMainWindowDragging();
  };

  const handlePillDoubleClick = (e: React.MouseEvent<HTMLElement>) => {
    if (!tauriMode) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, a, .pill-search-wrap')) return;
    void handleToggleMaximize();
  };

  const wrapRef = useRef<HTMLDivElement>(null);
  const popoverRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const bodyScrollRef = useRef<HTMLDivElement>(null);
  const savedScrollTopRef = useRef(0);
  const lastSessionKeyRef = useRef('');

  // Reset saved scroll offset only when query or source filter genuinely changes
  const sessionScrollKey = `${session.query}::${filter}::${String(effectiveSongsOnly)}`;
  if (lastSessionKeyRef.current !== sessionScrollKey) {
    lastSessionKeyRef.current = sessionScrollKey;
    savedScrollTopRef.current = 0;
  }

  useLayoutEffect(() => {
    if (open && bodyScrollRef.current) {
      bodyScrollRef.current.scrollTop = savedScrollTopRef.current;
    }
  }, [open, sessionScrollKey]);

  useEffect(() => {
    if (activeIdx < 0) return;
    bodyScrollRef.current?.querySelector('.search-row.kb-active')?.scrollIntoView({ block: 'nearest' });
  }, [activeIdx]);

  const layoutSuggestion = useMemo(() => suggestLayoutFix(query), [query]);

  // Close search overlay only when route actually changes via external navigation
  const prevRouteRef = useRef(route);
  useEffect(() => {
    if (prevRouteRef.current !== route) {
      prevRouteRef.current = route;
      setOpen(false);
      setSelection(undefined);
    }
  }, [route]);

  const closeSearch = () => {
    if (bodyScrollRef.current) {
      savedScrollTopRef.current = bodyScrollRef.current.scrollTop;
    }
    setOpen(false);
  };

  const navigateAndCloseSearch = (targetRoute: AppRoute) => {
    if (bodyScrollRef.current) {
      savedScrollTopRef.current = bodyScrollRef.current.scrollTop;
    }
    setOpen(false);
    setSelection(undefined);
    navigate?.(targetRoute);
  };

  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      if (!open) return;
      const path = e.composedPath();
      const clickedProtectedSurface = path.some(
        (el) =>
          el instanceof HTMLElement &&
          (el === wrapRef.current ||
            el === popoverRef.current ||
            el.classList?.contains('actions-popover') ||
            el.classList?.contains('bottom-dock') ||
            el.classList?.contains('queue-drawer') ||
            el.classList?.contains('sys-toast')),
      );
      if (clickedProtectedSurface) return;
      // Persistent search workspace stays open while there is an active search query;
      // only dismiss automatically when the search box is empty (quick suggestions).
      if (!hasActiveQuery) {
        closeSearch();
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.code === 'KeyK') {
        e.preventDefault();
        setOpen(true);
        inputRef.current?.focus();
        inputRef.current?.select();
      } else if (e.code === 'Escape' && open) {
        if (document.querySelector('.actions-popover')) return;
        const active = document.activeElement;
        if (queueOpen && !wrapRef.current?.contains(active) && !popoverRef.current?.contains(active)) return;
        e.preventDefault();
        closeSearch();
        inputRef.current?.blur();
      }
    };
    document.addEventListener('click', onDocClick);
    window.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('click', onDocClick);
      window.removeEventListener('keydown', onKey);
    };
  }, [open, hasActiveQuery, queueOpen]);

  const handleSelectTrack = (track: UnifiedTrack) => {
    if (!open || composing || !merged.includes(track)) return;
    saveSearchQuery?.(query.trim());
    const queue = merged.length ? buildSearchPlaybackQueue(merged, track) : undefined;
    void playTrack(track, queue);
  };

  const handleRowPlayPause = (e: React.MouseEvent, track: UnifiedTrack) => {
    e.stopPropagation();
    if (!open || composing || !merged.includes(track)) return;
    if (currentTrack?.uid === track.uid && togglePlay) {
      togglePlay();
    } else {
      handleSelectTrack(track);
    }
  };

  return (
    <>
      {tauriMode && (
        <div
          className="tauri-drag-strip"
          data-tauri-drag-region
          onDoubleClick={() => void handleToggleMaximize()}
        />
      )}
      <div className="top-pill-wrap">
        <header
          className="top-pill"
          aria-label="Головна панель"
          onMouseDown={handlePillMouseDown}
          onDoubleClick={handlePillDoubleClick}
        >
          <nav className="pill-nav-group" aria-label="Розділи">
            <button
              type="button"
              className={`pill-nav-btn pill-home-btn ${!open && route === 'home' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch('home')}
              title="Головна"
              aria-label="Головна"
              aria-current={!open && route === 'home' ? 'page' : undefined}
            >
              <span className="pill-brand-dot" aria-hidden="true">
                <BrandMark size={14} />
              </span>
              <span className="lbl">Головна</span>
            </button>
            <button
              type="button"
              className={`pill-nav-btn ${!open && route === 'radio' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch('radio')}
              title="Радіо"
              aria-label="Радіо"
              aria-current={!open && route === 'radio' ? 'page' : undefined}
            >
              <span aria-hidden="true" style={{ display: 'inline-flex' }}>
                <IconRadio size={15} />
              </span>
              <span className="lbl">Радіо</span>
            </button>
            <button
              type="button"
              className={`pill-nav-btn ${!open && route === 'media' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch('media')}
              title="Медіатека"
              aria-label="Медіа"
              aria-current={!open && route === 'media' ? 'page' : undefined}
            >
              <span aria-hidden="true" style={{ display: 'inline-flex' }}>
                <IconLibrary size={15} />
              </span>
              <span className="lbl">Медіа</span>
            </button>
          </nav>

          <div className="pill-search-wrap" ref={wrapRef}>
            <div className={`pill-search ${open ? 'search-open' : ''}`}>
              <span aria-hidden="true" style={{ display: 'inline-flex', opacity: 0.75, flexShrink: 0 }}>
                <IconSearch size={15} />
              </span>
              <input
                ref={inputRef}
                type="text"
                value={query}
                onFocus={() => setOpen(true)}
                onCompositionStart={() => setComposing(true)}
                onCompositionEnd={(e) => {
                  setQuery(e.currentTarget.value);
                  setComposing(false);
                }}
                onChange={(e) => {
                  setQuery(e.target.value);
                  setSelection(undefined);
                  setOpen(true);
                }}
                onKeyDown={(e) => {
                  if (!open || composing || e.nativeEvent.isComposing || !merged.length) return;
                  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
                    e.preventDefault();
                    const next = e.key === 'ArrowDown'
                      ? (activeIdx + 1) % merged.length
                      : activeIdx <= 0 ? merged.length - 1 : activeIdx - 1;
                    setSelection({ session, track: merged[next] });
                  } else if (e.key === 'Enter' && activeIdx >= 0 && !e.repeat) {
                    e.preventDefault();
                    handleSelectTrack(merged[activeIdx]);
                  }
                }}
                placeholder="Пошук треку, артиста або «японська музика»..."
                aria-label="Пошук музики"
                aria-expanded={open}
                autoComplete="off"
              />
              {!open && hasActiveQuery && (
                <button
                  type="button"
                  className="search-resume-pill"
                  onClick={() => setOpen(true)}
                  title="Повернутися до результатів пошуку"
                  aria-label="Показати результати пошуку"
                >
                  Результати{merged.length > 0 ? ` (${merged.length})` : ''}
                </button>
              )}
              {query ? (
                <button
                  type="button"
                  className="pill-icon-btn"
                  style={{ width: 24, height: 24 }}
                  onClick={() => {
                    setQuery('');
                    setSelection(undefined);
                    savedScrollTopRef.current = 0;
                    inputRef.current?.focus();
                  }}
                  title="Очистити запит"
                  aria-label="Очистити пошук"
                >
                  <IconClose size={13} />
                </button>
              ) : (
                <span className="search-kbd" aria-hidden="true">Ctrl+K</span>
              )}
            </div>

            {open && createPortal(
              <div
                ref={popoverRef}
                className={`search-popover ${hasActiveQuery ? 'search-workspace' : ''} ${queueOpen ? 'queue-is-open' : ''}`}
                role="region"
                aria-label="Пошук музики"
                onMouseDown={(e) => e.stopPropagation()}
              >
                <div className="search-popover-header">
                  <div className="search-toolbar-row">
                    <div className="chip-row">
                      <button
                        type="button"
                        className="chip search-back-btn"
                        onClick={closeSearch}
                        title="Закрити пошук і повернутися до сторінки (Esc)"
                        aria-label="Закрити пошук"
                      >
                        <IconArrowBack size={14} />
                        <span>Назад</span>
                      </button>

                      {(
                        [
                          ['all', 'Усі', filter === 'all' ? merged.length : null],
                          ['youtube', 'YouTube', ranked.youtube.length],
                          ['soundcloud', 'SoundCloud', ranked.soundcloud.length],
                          ['radio', 'Радіо', ranked.radio.length],
                          ['local', 'Локальні', ranked.local.length],
                        ] as const
                      ).map(([k, lbl, count]) => (
                        <button
                          key={k}
                          type="button"
                          className={`chip ${filter === k ? 'active' : ''}`}
                          aria-pressed={filter === k}
                          onClick={() => {
                            setFilter(k);
                            setSelection(undefined);
                          }}
                        >
                          {session.query && count != null && (
                            k === 'all' || (k === 'local' && (filter === 'all' || filter === 'local')) ||
                            statuses.some((s) => s.source === k && s.update && s.update.state !== 'error')
                          ) ? `${lbl} (${count})` : lbl}
                        </button>
                      ))}
                    </div>

                    {query.trim() && filter !== 'radio' && (
                      <button
                        type="button"
                        className={`chip ${effectiveSongsOnly ? 'active' : ''}`}
                        style={{ fontSize: 11.5 }}
                        aria-pressed={effectiveSongsOnly}
                        onClick={() => {
                          setSelection(undefined);
                          setSongsOnly(!effectiveSongsOnly);
                        }}
                        title="Фільтрувати годинні компіляції та лайви"
                      >
                        {effectiveSongsOnly ? 'Пісні' : 'Усі + мікси'}
                      </button>
                    )}
                  </div>

                  {(intent.label || layoutSuggestion) && session.query && (
                    <div className="search-intent-bar">
                      {intent.label && (
                        <span className="search-intent-pill">Розумний пошук: {intent.label}</span>
                      )}
                      {layoutSuggestion && (
                        <button
                          type="button"
                          className="search-layout-fix"
                          onClick={() => setQuery(layoutSuggestion)}
                        >
                          Можливо: «{layoutSuggestion}»?
                        </button>
                      )}
                    </div>
                  )}
                </div>

                <div
                  className="search-popover-body"
                  ref={bodyScrollRef}
                  onScroll={(e) => {
                    savedScrollTopRef.current = e.currentTarget.scrollTop;
                  }}
                >
                  {!query.trim() && (
                    <>
                      {searchHistory.length > 0 && (
                        <div>
                          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 }}>
                            <span style={{ fontSize: 11.5, fontWeight: 700, color: 'var(--text2)' }}>Історія пошуку</span>
                            <button
                              type="button"
                              style={{ fontSize: 11.5, color: 'var(--accent)', fontWeight: 600 }}
                              onClick={clearSearchHistory}
                            >
                              Очистити
                            </button>
                          </div>
                          <div className="chip-row">
                            {searchHistory.map((h) => (
                              <div key={h} className="chip-split">
                                <button type="button" className="chip-split-main" onClick={() => setQuery(h)}>
                                  {h}
                                </button>
                                <button
                                  type="button"
                                  className="chip-split-del"
                                  aria-label={`Видалити запит ${h}`}
                                  onClick={(e) => {
                                    e.stopPropagation();
                                    removeSearchQuery?.(h);
                                  }}
                                >
                                  <IconClose size={12} />
                                </button>
                              </div>
                            ))}
                          </div>
                        </div>
                      )}

                      <div>
                        <div style={{ fontSize: 11.5, fontWeight: 700, color: 'var(--text2)', marginBottom: 6 }}>Швидкі добірки</div>
                        <div className="chip-row">
                          {QUICK_CHIPS.map((c) => (
                            <button key={c} type="button" className="chip" onClick={() => setQuery(c)}>
                              {c}
                            </button>
                          ))}
                        </div>
                      </div>
                    </>
                  )}

                  {loading && (
                    <div style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '10px 8px', color: 'var(--text2)', fontSize: 13 }}>
                      <span className="spinner" aria-hidden="true" />
                      <span role="status">Шукаємо в {statuses.filter((s) => s.loading).map((s) => SOURCE_LABELS[s.source]).join(', ')}…</span>
                    </div>
                  )}

                  {offline && (
                    <div className="search-status-banner" role="status">
                      Немає мережі. Онлайн-пошук недоступний.
                    </div>
                  )}
                  {statuses.map(({ source, update, retry }) => update?.issue && (
                    <div className="search-status-banner" role="status" key={source}>
                      <span>{SOURCE_LABELS[source]} — {ISSUE_LABELS[update.issue]}</span>
                      {update.issue !== 'rate' && update.issue !== 'auth' && (
                        <button type="button" className="chip" onClick={retry}>Повторити</button>
                      )}
                    </div>
                  ))}
                  {!loading && !failed && !offline && session.query && merged.length === 0 && (
                    <div style={{ padding: 18, textAlign: 'center', color: 'var(--text2)', fontSize: 13 }}>
                      Нічого не знайдено за запитом «{query}»
                      {effectiveSongsOnly && (
                        <div style={{ marginTop: 8 }}>
                          <button type="button" className="chip active" onClick={() => setSongsOnly(false)}>
                            Показати мікси та плейлісти
                          </button>
                        </div>
                      )}
                    </div>
                  )}

                  {merged.length > 0 && (
                    <div className="track-list">
                      {merged.map((t, idx) => {
                        const liked = Boolean(isLiked?.(t.uid));
                        const isCurrent = Boolean(currentTrack && currentTrack.uid === t.uid);
                        const isTrackPlaying = Boolean(isCurrent && isPlaying);
                        return (
                          <div
                            key={t.uid}
                            className={`search-row ${idx === activeIdx ? 'kb-active' : ''} ${isCurrent ? 'playing' : ''}`}
                            onClick={() => handleSelectTrack(t)}
                            role="button"
                            tabIndex={0}
                            aria-current={isCurrent ? 'true' : undefined}
                            onKeyDown={(e) => {
                              if (e.target !== e.currentTarget || e.nativeEvent.isComposing || e.repeat) return;
                              if (e.key === 'Enter' || e.key === ' ') {
                                e.preventDefault();
                                handleSelectTrack(t);
                              }
                            }}
                          >
                            <div className="art-img" style={{ width: 40, height: 40, borderRadius: 9 }}>
                              <CoverImage src={t.artworkUrl} title={t.title} source={t.source} />
                              {isCurrent && (
                                <div className="art-playing-overlay" aria-hidden="true">
                                  <div className={`eq-bars ${isTrackPlaying ? '' : 'paused'}`}>
                                    <span />
                                    <span />
                                    <span />
                                  </div>
                                </div>
                              )}
                            </div>
                            <div style={{ minWidth: 0 }}>
                              <div className="track-name">{t.title}</div>
                              <div className="track-artist" style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                                <span className={`source-dot src-${t.source}`} style={{ marginRight: 0, flexShrink: 0 }} />
                                <span style={{ overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}>{t.artist}</span>
                                <span className="search-src-tag">{getTrackSourceLabel(t.source, 'badge')}</span>
                              </div>
                            </div>
                            <span className="track-dur tabular">{formatDurationMs(t.durationMs, t.source === 'radio')}</span>
                            <button
                              type="button"
                              className={`row-icon-btn search-play-btn ${isCurrent ? 'active' : ''}`}
                              style={{ width: 28, height: 28 }}
                              onClick={(e) => handleRowPlayPause(e, t)}
                              title={isTrackPlaying ? 'Пауза' : 'Відтворити'}
                              aria-label={isTrackPlaying ? `Пауза: ${t.title}` : `Відтворити: ${t.title}`}
                            >
                              {isTrackPlaying ? <IconPause size={13} /> : <IconPlay size={13} />}
                            </button>
                            <button
                              type="button"
                              className="row-icon-btn"
                              style={{ width: 28, height: 28 }}
                              onClick={(e) => {
                                e.stopPropagation();
                                addToQueue?.(t);
                              }}
                              title="Додати в чергу"
                              aria-label="Додати в чергу"
                            >
                              <IconAdd size={14} />
                            </button>
                            <button
                              type="button"
                              className={`row-icon-btn ${liked ? 'liked' : ''}`}
                              style={{ width: 28, height: 28 }}
                              onClick={(e) => {
                                e.stopPropagation();
                                void toggleLike?.(t);
                              }}
                              title={liked ? 'Прибрати з улюблених' : 'Додати в улюблені'}
                              aria-label={liked ? 'Прибрати з улюблених' : 'Додати в улюблені'}
                              aria-pressed={liked}
                            >
                              <IconHeart size={14} filled={liked} />
                            </button>
                            <TrackActionsMenu track={t} buttonSize={28} />
                          </div>
                        );
                      })}
                    </div>
                  )}

                  {!query.trim() && !loading && (
                    <div style={{ display: 'flex', alignItems: 'center', gap: 8, padding: '4px 4px 0', color: 'var(--text2)', fontSize: 12 }}>
                      <IconDisc size={14} />
                      <span>Розуміє запити українською («японська музика», «фонк», «аніме»), латиницю та збиту розкладку.</span>
                    </div>
                  )}
                </div>
              </div>,
              document.getElementById('root') || document.body,
            )}
          </div>

          <div className="pill-actions">
            <button
              type="button"
              className={`pill-icon-btn ${!open && route === 'stage' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch(route === 'stage' && !open ? 'home' : 'stage')}
              title="3D-Сцена (F)"
              aria-label="3D-Сцена"
              aria-pressed={!open && route === 'stage'}
            >
              <IconSparkles size={16} />
            </button>
            <button
              type="button"
              className={`pill-icon-btn ${!open && route === 'eq' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch(route === 'eq' && !open ? 'home' : 'eq')}
              title="Еквалайзер"
              aria-label="Еквалайзер"
              aria-pressed={!open && route === 'eq'}
            >
              <IconSliders size={16} />
            </button>
            <button
              type="button"
              className={`pill-icon-btn ${!open && route === 'profile' ? 'active' : ''}`}
              onClick={() => navigateAndCloseSearch(route === 'profile' && !open ? 'home' : 'profile')}
              title="Профіль, теми та налаштування ПК"
              aria-label="Профіль"
              aria-pressed={!open && route === 'profile'}
            >
              <IconProfile size={16} />
            </button>
            {tauriMode && (
              <>
                <span className="pill-win-sep" aria-hidden="true" />
                <div className="pill-win-controls" role="group" aria-label="Керування вікном">
                  <button
                    type="button"
                    className="pill-win-btn"
                    onClick={() => void minimizeMainWindow()}
                    title="Згорнути"
                    aria-label="Згорнути вікно"
                  >
                    <IconMinimizeWindow size={14} />
                  </button>
                  <button
                    type="button"
                    className="pill-win-btn"
                    onClick={() => void handleToggleMaximize()}
                    title={winMaximized ? 'Відновити розмір' : 'Розгорнути'}
                    aria-label={winMaximized ? 'Відновити розмір вікна' : 'Розгорнути вікно'}
                  >
                    {winMaximized ? <IconRestoreWindow size={12} /> : <IconMaximizeWindow size={12} />}
                  </button>
                  <button
                    type="button"
                    className="pill-win-btn close"
                    onClick={() => void closeMainWindow()}
                    title="Закрити"
                    aria-label="Закрити вікно"
                  >
                    <IconClose size={14} />
                  </button>
                </div>
              </>
            )}
          </div>
        </header>
      </div>
    </>
  );
};
