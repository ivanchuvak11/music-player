import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  BrandMark,
  IconAdd,
  IconClose,
  IconDisc,
  IconHeart,
  IconLibrary,
  IconMaximizeWindow,
  IconMinimizeWindow,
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
import type { UnifiedTrack } from '../types/music';
import { formatDurationMs, getTrackSourceLabel } from '../utils/format';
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
    playTrack,
    addToQueue,
    isLiked,
    toggleLike,
    searchHistory,
    saveSearchQuery,
    removeSearchQuery,
    clearSearchHistory,
    localTracks,
  } = usePlayer();

  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [filter, setFilter] = useState<SearchScope>('all');
  const [songsOnly, setSongsOnly] = useState<boolean>();
  const [composing, setComposing] = useState(false);
  const { session, intent, ranked, merged, statuses, offline, loading, failed, effectiveSongsOnly } =
    useTrackSearch(query, filter, songsOnly, localTracks, open && !composing);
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
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (activeIdx < 0) return;
    listRef.current?.querySelector('.search-row.kb-active')?.scrollIntoView({ block: 'nearest' });
  }, [activeIdx]);

  const layoutSuggestion = useMemo(() => suggestLayoutFix(query), [query]);

  useEffect(() => {
    setOpen(false);
    setSelection(undefined);
  }, [route]);

  useEffect(() => {
    const onDocClick = (e: MouseEvent) => {
      const path = e.composedPath();
      const clickedPortalMenu = path.some(
        (el) => el instanceof HTMLElement && el.classList?.contains('actions-popover'),
      );
      if (clickedPortalMenu) return;
      if (wrapRef.current && !path.includes(wrapRef.current)) {
        setOpen(false);
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.code === 'KeyK') {
        e.preventDefault();
        inputRef.current?.focus();
        inputRef.current?.select();
        setOpen(true);
      } else if (e.code === 'Escape' && open) {
        setOpen(false);
        inputRef.current?.blur();
      }
    };
    document.addEventListener('click', onDocClick);
    window.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('click', onDocClick);
      window.removeEventListener('keydown', onKey);
    };
  }, [open]);

  const handleSelectTrack = (track: UnifiedTrack) => {
    if (!open || composing || !merged.includes(track)) return;
    saveSearchQuery(query.trim());
    void playTrack(track, merged.length ? merged : undefined);
    setOpen(false);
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
          aria-label="Головна навігація"
          onMouseDown={handlePillMouseDown}
          onDoubleClick={handlePillDoubleClick}
        >
        <nav className="pill-nav-group" aria-label="Розділи">
          <button
            className={`pill-nav-btn pill-home-btn ${route === 'home' ? 'active' : ''}`}
            onClick={() => navigate('home')}
            title="Головна"
          >
            <span className="pill-brand-dot" aria-hidden="true">
              <BrandMark size={14} />
            </span>
            <span className="lbl">Головна</span>
          </button>
          <button className={`pill-nav-btn ${route === 'radio' ? 'active' : ''}`} onClick={() => navigate('radio')}>
            <IconRadio size={15} />
            <span className="lbl">Радіо</span>
          </button>
          <button className={`pill-nav-btn ${route === 'media' ? 'active' : ''}`} onClick={() => navigate('media')}>
            <IconLibrary size={15} />
            <span className="lbl">Медіа</span>
          </button>
        </nav>

        <div className="pill-search-wrap" ref={wrapRef}>
          <div className="pill-search">
            <IconSearch size={15} style={{ opacity: 0.75, flexShrink: 0 }} />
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
              autoComplete="off"
            />
            {query ? (
              <button
                className="pill-icon-btn"
                style={{ width: 24, height: 24 }}
                onClick={() => {
                  setQuery('');
                  setSelection(undefined);
                }}
                aria-label="Очистити пошук"
              >
                <IconClose size={13} />
              </button>
            ) : (
              <span className="search-kbd">Ctrl+K</span>
            )}
          </div>

          {open && (
            <div className="search-popover" onMouseDown={(e) => e.stopPropagation()}>
              <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
                <div className="chip-row">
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
                      className={`chip ${filter === k ? 'active' : ''}`}
                      onClick={() => {
                        setFilter(k);
                        setSelection(undefined);
                      }}
                    >
                      {session.query && count != null && (
                        k === 'all' || (k === 'local' && (filter === 'all' || filter === 'local')) ||
                        statuses.some(s => s.source === k && s.update && s.update.state !== 'error')
                      ) ? `${lbl} (${count})` : lbl}
                    </button>
                  ))}
                </div>

                {query.trim() && filter !== 'radio' && (
                  <button
                    type="button"
                    className={`chip ${effectiveSongsOnly ? 'active' : ''}`}
                    style={{ fontSize: 11.5 }}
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

              {!query.trim() && (
                <>
                  {searchHistory.length > 0 && (
                    <div>
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 }}>
                        <span style={{ fontSize: 11.5, fontWeight: 700, color: 'var(--text2)' }}>Історія пошуку</span>
                        <button style={{ fontSize: 11.5, color: 'var(--accent)', fontWeight: 600 }} onClick={clearSearchHistory}>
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
                                removeSearchQuery(h);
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
                <div style={{ display: 'flex', alignItems: 'center', gap: 10, padding: '14px 8px', color: 'var(--text2)', fontSize: 13 }}>
                  <span className="spinner" />
                  <span role="status">Шукаємо в {statuses.filter(s => s.loading).map(s => SOURCE_LABELS[s.source]).join(', ')}…</span>
                </div>
              )}

              {offline && <div role="status">Немає мережі. Онлайн-пошук недоступний.</div>}
              {statuses.map(({ source, update, retry }) => update?.issue && (
                <div role="status" key={source}>
                  {SOURCE_LABELS[source]} — {ISSUE_LABELS[update.issue]}{' '}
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
                <div className="track-list" ref={listRef}>
                  {merged.map((t, idx) => {
                    const liked = isLiked(t.uid);
                    return (
                      <div
                        key={t.uid}
                        className={`search-row ${idx === activeIdx ? 'kb-active' : ''}`}
                        onClick={() => handleSelectTrack(t)}
                        role="button"
                        tabIndex={0}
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
                          className="row-icon-btn"
                          style={{ width: 28, height: 28 }}
                          onClick={(e) => {
                            e.stopPropagation();
                            addToQueue(t);
                          }}
                          title="Додати в чергу"
                          aria-label="Додати в чергу"
                        >
                          <IconAdd size={14} />
                        </button>
                        <button
                          className={`row-icon-btn ${liked ? 'liked' : ''}`}
                          style={{ width: 28, height: 28 }}
                          onClick={(e) => {
                            e.stopPropagation();
                            void toggleLike(t);
                          }}
                          title={liked ? 'Прибрати з улюблених' : 'Додати в улюблені'}
                          aria-label="Улюблене"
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
          )}
        </div>

        <div className="pill-actions">
          <button
            className={`pill-icon-btn ${route === 'stage' ? 'active' : ''}`}
            onClick={() => navigate(route === 'stage' ? 'home' : 'stage')}
            title="3D-Сцена (F)"
            aria-label="3D-Сцена"
          >
            <IconSparkles size={16} />
          </button>
          <button
            className={`pill-icon-btn ${route === 'eq' ? 'active' : ''}`}
            onClick={() => navigate(route === 'eq' ? 'home' : 'eq')}
            title="Еквалайзер"
            aria-label="Еквалайзер"
          >
            <IconSliders size={16} />
          </button>
          <button
            className={`pill-icon-btn ${route === 'profile' ? 'active' : ''}`}
            onClick={() => navigate(route === 'profile' ? 'home' : 'profile')}
            title="Профіль, теми та налаштування ПК"
            aria-label="Профіль"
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
