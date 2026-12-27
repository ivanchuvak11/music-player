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
import { searchAllSources, type SmartSearchResponse } from '../api/musicApi';
import {
  closeMainWindow,
  isMainWindowMaximized,
  isTauriRuntime,
  minimizeMainWindow,
  startMainWindowDragging,
  toggleMaximizeMainWindow,
} from '../bridge/tauriBridge';
import { usePlayer } from '../state/PlayerContext';
import type { TrackSource, UnifiedTrack } from '../types/music';
import { formatDurationMs, getTrackSourceLabel } from '../utils/format';
import {
  buildSearchIntent,
  mergeRankedGroups,
  rankAndFilterTracks,
  suggestLayoutFix,
} from '../utils/smartSearch';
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

const EMPTY_RESULTS: SmartSearchResponse = {
  intent: buildSearchIntent(''),
  youtube: [],
  soundcloud: [],
  audius: [],
  radio: [],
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
  const [filter, setFilter] = useState<'all' | TrackSource>('all');
  const [songsOnly, setSongsOnly] = useState(true);
  const [loading, setLoading] = useState(false);
  const [activeIdx, setActiveIdx] = useState(-1);
  const [results, setResults] = useState<SmartSearchResponse>(EMPTY_RESULTS);
  const [usedFallbackQuery, setUsedFallbackQuery] = useState<string | null>(null);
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
  const searchReqIdRef = useRef(0);

  useEffect(() => {
    if (activeIdx < 0) return;
    listRef.current?.querySelector('.search-row.kb-active')?.scrollIntoView({ block: 'nearest' });
  }, [activeIdx]);

  const layoutSuggestion = useMemo(() => suggestLayoutFix(query), [query]);

  useEffect(() => {
    setOpen(false);
    setActiveIdx(-1);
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

  useEffect(() => {
    const trimmed = query.trim();
    if (!trimmed) {
      searchReqIdRef.current++;
      setResults(EMPTY_RESULTS);
      setUsedFallbackQuery(null);
      setLoading(false);
      setActiveIdx(-1);
      return;
    }

    const reqId = ++searchReqIdRef.current;
    setLoading(true);
    setUsedFallbackQuery(null);

    const timer = window.setTimeout(async () => {
      let res = await searchAllSources(trimmed);
      if (reqId !== searchReqIdRef.current) return;

      const totalRaw = res.youtube.length + res.soundcloud.length + res.audius.length + res.radio.length;
      const effectiveStrict = !res.intent.wantsMixOrLong;
      const rankedTotal =
        rankAndFilterTracks(res.youtube, res.intent, effectiveStrict).length +
        rankAndFilterTracks(res.soundcloud, res.intent, effectiveStrict).length +
        rankAndFilterTracks(res.audius, res.intent, effectiveStrict).length +
        rankAndFilterTracks(res.radio, res.intent, false).length;
      const fix = suggestLayoutFix(trimmed);
      if ((totalRaw === 0 || rankedTotal === 0) && fix) {
        const retryRes = await searchAllSources(fix);
        if (reqId !== searchReqIdRef.current) return;
        const retryTotal =
          retryRes.youtube.length + retryRes.soundcloud.length + retryRes.audius.length + retryRes.radio.length;
        if (retryTotal > 0) {
          res = retryRes;
          setUsedFallbackQuery(fix);
        }
      }

      if (res.intent.wantsMixOrLong) {
        setSongsOnly(false);
      }
      setResults(res);
      setLoading(false);
      setActiveIdx(-1);
    }, 300);

    return () => {
      window.clearTimeout(timer);
    };
  }, [query]);

  const effectiveSongsOnly = songsOnly && !results.intent.wantsMixOrLong;

  const localMatches = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return [];
    return localTracks.filter(
      (t) => t.title.toLowerCase().includes(q) || t.artist.toLowerCase().includes(q),
    );
  }, [query, localTracks]);

  const ranked = useMemo(() => {
    const intent = results.intent;
    const localRanked = localMatches.map((track) => ({ track, score: 80 }));
    const ytRanked = rankAndFilterTracks(results.youtube, intent, effectiveSongsOnly);
    const scRanked = rankAndFilterTracks(results.soundcloud, intent, effectiveSongsOnly);
    const auRanked = rankAndFilterTracks(results.audius, intent, effectiveSongsOnly);
    const rdRanked = rankAndFilterTracks(results.radio, intent, false);
    return { localRanked, ytRanked, scRanked, auRanked, rdRanked };
  }, [results, localMatches, effectiveSongsOnly]);

  const allMerged = useMemo(
    () =>
      mergeRankedGroups(
        [ranked.localRanked, ranked.ytRanked, ranked.scRanked, ranked.auRanked, ranked.rdRanked],
        36,
      ),
    [ranked],
  );

  const merged: UnifiedTrack[] = useMemo(() => {
    if (filter === 'all') return allMerged;
    if (filter === 'youtube') return ranked.ytRanked.map((x) => x.track);
    if (filter === 'soundcloud') return ranked.scRanked.map((x) => x.track);
    if (filter === 'audius') return ranked.auRanked.map((x) => x.track);
    if (filter === 'radio') return ranked.rdRanked.map((x) => x.track);
    if (filter === 'local') return localMatches;
    return [];
  }, [filter, allMerged, ranked, localMatches]);

  const handleSelectTrack = (track: UnifiedTrack) => {
    if (query.trim()) saveSearchQuery(usedFallbackQuery || query.trim());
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
              onChange={(e) => {
                const next = e.target.value;
                setQuery(next);
                setSongsOnly(!buildSearchIntent(next).wantsMixOrLong);
                setOpen(true);
              }}
              onKeyDown={(e) => {
                if (!open || !merged.length) return;
                if (e.key === 'ArrowDown') {
                  e.preventDefault();
                  setActiveIdx((i) => (i + 1) % merged.length);
                } else if (e.key === 'ArrowUp') {
                  e.preventDefault();
                  setActiveIdx((i) => (i <= 0 ? merged.length - 1 : i - 1));
                } else if (e.key === 'Enter') {
                  const pick = activeIdx >= 0 ? merged[activeIdx] : merged[0];
                  if (pick) {
                    e.preventDefault();
                    handleSelectTrack(pick);
                  }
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
                  setSongsOnly(true);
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
                      ['all', 'Усі', allMerged.length],
                      ['youtube', 'YouTube', ranked.ytRanked.length],
                      ['soundcloud', 'SoundCloud', ranked.scRanked.length],
                      ['audius', 'Audius', ranked.auRanked.length],
                      ['radio', 'Радіо', ranked.rdRanked.length],
                      ['local', 'Локальні', localMatches.length],
                    ] as const
                  ).map(([k, lbl, count]) => (
                    <button
                      key={k}
                      className={`chip ${filter === k ? 'active' : ''}`}
                      onClick={() => {
                        setFilter(k);
                        setActiveIdx(-1);
                      }}
                    >
                      {query.trim() && !loading ? `${lbl} (${count})` : lbl}
                    </button>
                  ))}
                </div>

                {query.trim() && (
                  <button
                    type="button"
                    className={`chip ${effectiveSongsOnly ? 'active' : ''}`}
                    style={{ fontSize: 11.5 }}
                    onClick={() => setSongsOnly((v) => !v)}
                    title="Фільтрувати годинні компіляції та лайви"
                  >
                    {effectiveSongsOnly ? 'Пісні' : 'Усі + мікси'}
                  </button>
                )}
              </div>

              {(results.intent.label || layoutSuggestion || usedFallbackQuery) && query.trim() && (
                <div className="search-intent-bar">
                  {results.intent.label && (
                    <span className="search-intent-pill">Розумний пошук: {results.intent.label}</span>
                  )}
                  {usedFallbackQuery && (
                    <span className="search-intent-pill">Виправлено розкладку: «{usedFallbackQuery}»</span>
                  )}
                  {layoutSuggestion && !usedFallbackQuery && (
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
                  <span>Шукаємо в YouTube, SoundCloud, Audius і Радіо...</span>
                </div>
              )}

              {!loading && query.trim() && merged.length === 0 && (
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

              {!loading && merged.length > 0 && (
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
