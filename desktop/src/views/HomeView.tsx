import { sequenceMix } from '../utils/mixSequence';
import React, { useMemo, useRef, useState } from 'react';
import { AppIcon, IconChevronDown, IconChevronUp, IconClose, IconPause, IconPlay, IconRefresh, IconShuffle, type AppIconId } from '../components/AppIcons';
import { HomeCharts } from '../components/HomeCharts';
import { CoverImage } from '../components/CoverImage';
import { TrackActionsMenu } from '../components/TrackActionsMenu';
import { TrackRow } from '../components/TrackRow';
import { usePlayer } from '../state/PlayerContext';
import type { TrackSource, UnifiedTrack } from '../types/music';
import { getTrackSourceLabel, greetingText } from '../utils/format';
import {
  CURATED_PLAYLISTS,
  DEFAULT_MAX_SONG_DURATION_MS,
  loadCollectionTracks,
  MUSIC_GENRES,
  type CuratedPlaylistDef,
  type MusicGenreDef,
} from '../utils/musicDiscovery';

type DiscoveryMode = 'playlist' | 'genre';
// Retain the chosen discovery pane while switching routes within this app session.
let lastDiscoveryMode: DiscoveryMode = 'playlist';

interface ActiveCollection {
  id: string;
  kind: 'playlist' | 'genre';
  title: string;
  description: string;
  iconId: AppIconId;
  gradient: [string, string];
  queries: string[];
  matchTokens: string[];
  maxDurationMs: number;
  isUkrainian: boolean;
}

function shuffleTracks(list: UnifiedTrack[]): UnifiedTrack[] {
  const arr = [...list];
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [arr[i], arr[j]] = [arr[j], arr[i]];
  }
  return arr;
}

export const HomeView: React.FC = () => {
  const {
    featuredTracks,
    similarTracks,
    recentTracks,
    clearRecent,
    currentTrack,
    isPlaying,
    playTrack,
    togglePlay,
    playQueueList,
    serverHealthy,
    feedLoading,
    refreshHomeFeed,
    showToast,
  } = usePlayer();

  const [sourceFilter, setSourceFilter] = useState<'all' | TrackSource>('all');
  const [showAllSimilar, setShowAllSimilar] = useState(false);
  const personalMix = useMemo(() => {
    const [first, ...rest] = featuredTracks;
    return first ? [first, ...sequenceMix(rest, first, first, false, rest.length)] : [];
  }, [featuredTracks]);
  const [discoveryMode, setDiscoveryMode] = useState<DiscoveryMode>(lastDiscoveryMode);
  const [cardMenuUid, setCardMenuUid] = useState<string | null>(null);

  const selectDiscoveryMode = (mode: DiscoveryMode) => {
    lastDiscoveryMode = mode;
    setDiscoveryMode(mode);
  };

  const [activeCollection, setActiveCollection] = useState<ActiveCollection | null>(null);
  const [collectionTracks, setCollectionTracks] = useState<UnifiedTrack[]>([]);
  const [collectionLoading, setCollectionLoading] = useState(false);
  const [quickPlayId, setQuickPlayId] = useState<string | null>(null);
  const collectionCacheRef = useRef(new Map<string, UnifiedTrack[]>());
  const collectionPanelRef = useRef<HTMLElement>(null);
  const collectionRequestRef = useRef(0);

  const filteredSimilar = useMemo(
    () => similarTracks.filter((t) => sourceFilter === 'all' || t.source === sourceFilter),
    [similarTracks, sourceFilter],
  );
  const visibleSimilar = showAllSimilar ? filteredSimilar : filteredSimilar.slice(0, 10);

  const fetchCollection = async (col: ActiveCollection, forceRefresh = false): Promise<UnifiedTrack[]> => {
    if (!forceRefresh) {
      const cached = collectionCacheRef.current.get(col.id);
      if (cached && cached.length > 0) return cached;
    }
    const loaded = await loadCollectionTracks(
      col.queries,
      col.matchTokens,
      col.maxDurationMs,
      32,
      col.isUkrainian,
    );
    if (loaded.length > 0) {
      collectionCacheRef.current.set(col.id, loaded);
    }
    return loaded;
  };

  const openCollection = async (col: ActiveCollection, forceRefresh = false) => {
    const request = ++collectionRequestRef.current;
    setActiveCollection(col);
    setCollectionLoading(true);
    if (forceRefresh) {
      setCollectionTracks([]);
    } else {
      setCollectionTracks(collectionCacheRef.current.get(col.id) || []);
    }
    window.setTimeout(() => {
      if (request === collectionRequestRef.current) collectionPanelRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    }, 60);
    try {
      const tracks = await fetchCollection(col, forceRefresh);
      if (request !== collectionRequestRef.current) return;
      setCollectionTracks(tracks);
      if (tracks.length === 0) {
        showToast('Не знайдено треків для цієї добірки.');
      }
    } catch {
      if (request === collectionRequestRef.current) showToast('Помилка завантаження добірки.');
    } finally {
      if (request === collectionRequestRef.current) setCollectionLoading(false);
    }
  };

  const quickPlayCollection = async (col: ActiveCollection) => {
    setQuickPlayId(col.id);
    try {
      const tracks = await fetchCollection(col, false);
      if (tracks.length > 0) {
        await playQueueList(tracks, col.title, true);
      } else {
        showToast('Не знайдено треків для цієї добірки.');
      }
    } catch {
      showToast('Помилка завантаження добірки.');
    } finally {
      setQuickPlayId(null);
    }
  };

  const playlistToCollection = (p: CuratedPlaylistDef): ActiveCollection => ({
    id: p.id,
    kind: 'playlist',
    title: p.title,
    description: p.description,
    iconId: p.iconId,
    gradient: p.gradient,
    queries: p.queries,
    matchTokens: p.matchTokens,
    maxDurationMs: p.maxDurationMs ?? DEFAULT_MAX_SONG_DURATION_MS,
    isUkrainian: Boolean(p.isUkrainian),
  });

  const genreToCollection = (g: MusicGenreDef): ActiveCollection => ({
    id: `genre_${g.id}`,
    kind: 'genre',
    title: g.name,
    description: 'Жанрова добірка з перевіреним фільтром якості',
    iconId: g.iconId,
    gradient: g.gradient,
    queries: g.queries,
    matchTokens: g.matchTokens,
    maxDurationMs: g.maxDurationMs ?? DEFAULT_MAX_SONG_DURATION_MS,
    isUkrainian: Boolean(g.isUkrainian),
  });

  return (
    <div className="page-inner home-page">
      <section className="hero-row">
        <div>
          <h1 className="page-title">{greetingText()}</h1>
          <p className="page-sub">
            <span className={`status-dot ${serverHealthy === true ? '' : serverHealthy === false ? 'err' : 'pending'}`} />
            <span>
              {serverHealthy === true
                ? 'Онлайн • YouTube, SoundCloud, Радіо та локальні файли'
                : serverHealthy === false
                  ? 'Сервер недоступний — доступні локальні файли'
                  : 'Підключення до сервера...'}
            </span>
          </p>
        </div>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
          <button
            className="cta-primary"
            onClick={() => void playQueueList(personalMix, 'Персональний мікс', true)}
            disabled={!featuredTracks.length}
          >
            <IconPlay size={15} />
            <span>Запустити Мікс</span>
          </button>
        </div>
      </section>

      <HomeCharts />

      <section aria-labelledby="home-recommendations-title">
        <div className="section-hdr">
          <h2 id="home-recommendations-title">Рекомендації</h2>
          <button
            style={{ fontSize: 13, fontWeight: 700, color: 'var(--accent)' }}
            onClick={() => void playQueueList(featuredTracks, 'Рекомендації', true)}
            disabled={!featuredTracks.length}
          >
            ▶ Слухати все ({featuredTracks.length})
          </button>
        </div>

        {feedLoading && featuredTracks.length === 0 ? (
          <div className="home-featured-grid" aria-busy="true">
            {[0, 1, 2, 3, 4, 5, 6, 7].map((i) => (
              <div key={i} className="featured-card home-featured-skeleton">
                <div className="art-box skeleton" />
                <div className="home-featured-meta">
                  <div className="skeleton" style={{ height: 12, width: '48%', marginBottom: 6 }} />
                  <div className="skeleton" style={{ height: 14, width: '85%', marginBottom: 6 }} />
                  <div className="skeleton" style={{ height: 11, width: '60%' }} />
                </div>
              </div>
            ))}
          </div>
        ) : (
          <div className="home-featured-grid">
            {featuredTracks.slice(0, 8).map((item) => (
              <div
                key={item.uid}
                className={`featured-card ${currentTrack?.uid === item.uid ? 'active' : ''}`}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setCardMenuUid(item.uid);
                }}
              >
                <button
                  type="button"
                  className="home-featured-main"
                  aria-label={`${currentTrack?.uid === item.uid && isPlaying ? 'Призупинити' : 'Слухати'} ${item.title} — ${item.artist}`}
                  onClick={() => (currentTrack?.uid === item.uid ? togglePlay() : void playTrack(item, featuredTracks, 0, true))}
                >
                  <span className="art-box">
                    <CoverImage src={item.artworkUrl} title={item.title} source={item.source} />
                    <span className="hover-play" aria-hidden="true">
                      {currentTrack?.uid === item.uid && isPlaying ? <IconPause size={14} /> : <IconPlay size={14} />}
                    </span>
                  </span>
                  <span className="home-featured-meta">
                    <span className="home-card-source">
                      <span className={`source-dot src-${item.source}`} aria-hidden="true" />
                      {getTrackSourceLabel(item.source)}
                    </span>
                    <span className="card-title" title={item.title}>{item.title}</span>
                    <span className="card-sub" title={item.artist}>{item.artist}</span>
                  </span>
                </button>
                <TrackActionsMenu
                  track={item}
                  buttonSize={28}
                  openExternal={cardMenuUid === item.uid}
                  onExternalClose={() => setCardMenuUid(null)}
                />
              </div>
            ))}
          </div>
        )}
      </section>

      <section className="home-discovery" aria-labelledby="home-discovery-title">
        <div className="section-hdr">
          <h2 id="home-discovery-title">Відкрий музику</h2>
          <div className="home-discovery-switch" role="group" aria-label="Спосіб відкриття музики">
            <button
              type="button"
              className={`chip ${discoveryMode === 'playlist' ? 'active' : ''}`}
              aria-pressed={discoveryMode === 'playlist'}
              aria-controls="home-discovery-content"
              onClick={() => selectDiscoveryMode('playlist')}
            >
              Готові плейлисти
            </button>
            <button
              type="button"
              className={`chip ${discoveryMode === 'genre' ? 'active' : ''}`}
              aria-pressed={discoveryMode === 'genre'}
              aria-controls="home-discovery-content"
              onClick={() => selectDiscoveryMode('genre')}
            >
              Жанри та настрій
            </button>
          </div>
        </div>
        <div id="home-discovery-content">
          <p className="home-discovery-note">
            {discoveryMode === 'playlist'
              ? 'Вибери готову добірку або одразу запусти її.'
              : 'Вибери жанр і переглянь відповідні треки.'}
          </p>
          {discoveryMode === 'playlist' ? (
            <div className="curated-grid">
              {CURATED_PLAYLISTS.map((pl) => {
                const col = playlistToCollection(pl);
                const isSelected = activeCollection?.id === pl.id;
                const isBusy = quickPlayId === pl.id;
                return (
                  <div
                    key={pl.id}
                    className={`curated-card-rich ${isSelected ? 'active' : ''}`}
                    style={{
                      background: `linear-gradient(180deg, rgba(10, 12, 18, 0.04), rgba(10, 12, 18, 0.40)), linear-gradient(135deg, ${pl.gradient[0]}f2, ${pl.gradient[1]}b8)`,
                    }}
                  >
                    <div className="home-curated-top">
                      <span className="curated-icon-badge" aria-hidden="true">
                        <AppIcon name={pl.iconId} size={20} />
                      </span>
                      <button
                        type="button"
                        className="curated-play-btn"
                        aria-label={'Запустити ' + pl.title}
                        title={'Слухати «' + pl.title + '»'}
                        disabled={isBusy}
                        onClick={() => void quickPlayCollection(col)}
                      >
                        {isBusy ? <IconRefresh size={15} className="spin-icon" /> : <IconPlay size={15} />}
                      </button>
                    </div>
                    <button
                      type="button"
                      className="home-curated-main"
                      aria-label={'Відкрити ' + pl.title}
                      aria-expanded={isSelected}
                      onClick={() => void openCollection(col)}
                    >
                      <span className="home-curated-meta">
                        <span className="curated-rich-title" title={pl.title}>{pl.title}</span>
                        <span className="curated-rich-desc" title={pl.description}>{pl.description}</span>
                      </span>
                    </button>
                  </div>
                );
              })}
            </div>
          ) : (
            <div className="genre-grid">
              {MUSIC_GENRES.map((genre) => {
                const col = genreToCollection(genre);
                const isSelected = activeCollection?.id === col.id;
                return (
                  <button
                    key={genre.id}
                    type="button"
                    className={`genre-card ${isSelected ? 'active' : ''}`}
                    aria-expanded={isSelected}
                    style={{
                      background: `linear-gradient(135deg, ${genre.gradient[0]}e0, ${genre.gradient[1]}aa)`,
                    }}
                    onClick={() => void openCollection(col)}
                  >
                    <span className="genre-icon-badge" aria-hidden="true">
                      <AppIcon name={genre.iconId} size={18} />
                    </span>
                    <span className="genre-name">{genre.name}</span>
                  </button>
                );
              })}
            </div>
          )}
        </div>
      </section>


      {activeCollection && (
        <section ref={collectionPanelRef} className="collection-panel">
          <div
            className="collection-panel-hdr"
            style={{
              background: `linear-gradient(135deg, ${activeCollection.gradient[0]}48, ${activeCollection.gradient[1]}24)`,
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: 14, minWidth: 0 }}>
              <div
                className="collection-panel-badge"
                style={{
                  background: `linear-gradient(135deg, ${activeCollection.gradient[0]}, ${activeCollection.gradient[1]})`,
                }}
                aria-hidden="true"
              >
                <AppIcon name={activeCollection.iconId} size={26} />
              </div>
              <div style={{ minWidth: 0 }}>
                <div className="collection-panel-kind">
                  {activeCollection.kind === 'playlist' ? 'Добірка' : 'Жанр'}
                </div>
                <h2 className="collection-panel-title">{activeCollection.title}</h2>
                <div className="section-note">
                  {activeCollection.description}
                  {!collectionLoading && collectionTracks.length > 0 ? ` • ${collectionTracks.length} треків` : ''}
                </div>
              </div>
            </div>

            <div className="collection-panel-actions">
              <button
                type="button"
                className="cta-primary"
                disabled={collectionLoading || collectionTracks.length === 0}
                onClick={() => void playQueueList(collectionTracks, activeCollection.title, true)}
              >
                <IconPlay size={15} />
                <span>Грати все</span>
              </button>
              <button
                type="button"
                className="cta-secondary"
                disabled={collectionLoading || collectionTracks.length === 0}
                onClick={() => void playQueueList(shuffleTracks(collectionTracks), `${activeCollection.title} (мікс)`, true)}
              >
                <IconShuffle size={15} />
                <span>Перемішати</span>
              </button>
              <button
                type="button"
                className="chip"
                disabled={collectionLoading}
                onClick={() => void openCollection(activeCollection, true)}
                title="Оновити добірку"
              >
                <IconRefresh size={13} className={collectionLoading ? 'spin-icon' : undefined} />
                <span>Оновити</span>
              </button>
              <button
                type="button"
                className="row-icon-btn"
                aria-label="Закрити добірку"
                title="Закрити"
                onClick={() => {
                  collectionRequestRef.current++;
                  setActiveCollection(null);
                  setCollectionLoading(false);
                }}
              >
                <IconClose size={16} />
              </button>
            </div>
          </div>

          <div className="collection-panel-body">
            {collectionLoading ? (
              <div className="track-list">
                {[0, 1, 2, 3, 4, 5].map((i) => (
                  <div key={i} className="skeleton" style={{ height: 54, borderRadius: 13 }} />
                ))}
              </div>
            ) : collectionTracks.length > 0 ? (
              <div className="track-list">
                {collectionTracks.map((t) => (
                  <TrackRow key={t.uid} track={t} continuous contextList={collectionTracks} />
                ))}
              </div>
            ) : (
              <div style={{ color: 'var(--text2)', fontSize: 13, padding: '12px 4px' }}>
                Треків для цієї добірки поки не знайдено. Спробуй натиснути «Оновити».
              </div>
            )}
          </div>
        </section>
      )}

      <section>
        <div className="section-hdr">
          <div>
            <h2>Схоже за контекстом</h2>
            <div className="section-note">
              {currentTrack ? `На основі «${currentTrack.title}»` : 'Жива добірка з ваших джерел'}
            </div>
          </div>
          <div className="chip-row">
            {(
              [
                ['all', 'Усі'],
                ['youtube', 'YouTube'],
                ['soundcloud', 'SoundCloud'],
              ] as const
            ).map(([k, lbl]) => (
              <button key={k} className={`chip ${sourceFilter === k ? 'active' : ''}`} onClick={() => setSourceFilter(k)}>
                {lbl}
              </button>
            ))}
            <button
              className="chip"
              disabled={feedLoading}
              onClick={() => void refreshHomeFeed(true)}
              title="Оновити стрічку новими треками"
            >
              <IconRefresh size={13} className={feedLoading ? 'spin-icon' : undefined} />
              <span>{feedLoading ? 'Оновлення...' : 'Оновити'}</span>
            </button>
          </div>
        </div>
        <div className="track-list">
          {visibleSimilar.length > 0 ? (
            visibleSimilar.map((t) => <TrackRow key={t.uid} track={t} continuous contextList={filteredSimilar} />)
          ) : (
            <div className="surface-card" style={{ color: 'var(--text2)', fontSize: 13 }}>
              У цьому фільтрі зараз немає треків. Натисни «Усі» або скористайся пошуком `Ctrl+K`.
            </div>
          )}
        </div>
        {filteredSimilar.length > 10 && (
          <div style={{ display: 'flex', justifyContent: 'center', marginTop: 10 }}>
            <button
              type="button"
              className="chip"
              onClick={() => setShowAllSimilar((prev) => !prev)}
            >
              {showAllSimilar ? <IconChevronUp size={14} /> : <IconChevronDown size={14} />}
              <span>
                {showAllSimilar ? 'Згорнути' : `Показати ще (${filteredSimilar.length - 10})`}
              </span>
            </button>
          </div>
        )}
      </section>

      {recentTracks.length > 0 && (
        <section>
          <div className="section-hdr">
            <h2>Нещодавно прослухані</h2>
            <button className="chip" onClick={clearRecent}>
              Очистити
            </button>
          </div>
          <div className="track-list">
            {recentTracks.slice(0, 8).map((t) => (
              <TrackRow key={t.uid} track={t} contextList={recentTracks} />
            ))}
          </div>
        </section>
      )}
    </div>
  );
};
