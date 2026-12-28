import React, { useMemo, useRef, useState } from 'react';
import { AppIcon, IconChevronDown, IconChevronUp, IconClose, IconPause, IconPlay, IconRefresh, IconShuffle, type AppIconId } from '../components/AppIcons';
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
  const [cardMenuUid, setCardMenuUid] = useState<string | null>(null);

  const [activeCollection, setActiveCollection] = useState<ActiveCollection | null>(null);
  const [collectionTracks, setCollectionTracks] = useState<UnifiedTrack[]>([]);
  const [collectionLoading, setCollectionLoading] = useState(false);
  const [quickPlayId, setQuickPlayId] = useState<string | null>(null);
  const collectionCacheRef = useRef(new Map<string, UnifiedTrack[]>());
  const collectionPanelRef = useRef<HTMLElement>(null);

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
    setActiveCollection(col);
    setCollectionLoading(true);
    if (forceRefresh) {
      setCollectionTracks([]);
    } else {
      setCollectionTracks(collectionCacheRef.current.get(col.id) || []);
    }
    window.setTimeout(() => {
      collectionPanelRef.current?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    }, 60);
    try {
      const tracks = await fetchCollection(col, forceRefresh);
      setCollectionTracks(tracks);
      if (tracks.length === 0) {
        showToast('Не знайдено треків для цієї добірки.');
      }
    } catch {
      showToast('Помилка завантаження добірки.');
    } finally {
      setCollectionLoading(false);
    }
  };

  const quickPlayCollection = async (col: ActiveCollection) => {
    setQuickPlayId(col.id);
    try {
      const tracks = await fetchCollection(col, false);
      if (tracks.length > 0) {
        await playQueueList(tracks, col.title);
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
    <div className="page-inner">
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
            onClick={() => void playQueueList(featuredTracks, 'Персональний мікс')}
            disabled={!featuredTracks.length}
          >
            <IconPlay size={15} />
            <span>Запустити Мікс</span>
          </button>
        </div>
      </section>

      <section>
        <div className="section-hdr">
          <h2>Популярне зараз</h2>
          <button
            style={{ fontSize: 13, fontWeight: 700, color: 'var(--accent)' }}
            onClick={() => void playQueueList(featuredTracks, 'Популярне зараз')}
            disabled={!featuredTracks.length}
          >
            ▶ Слухати все ({featuredTracks.length})
          </button>
        </div>

        {feedLoading && featuredTracks.length === 0 ? (
          <div className="cards-4">
            {[0, 1, 2, 3, 4, 5, 6, 7].map((i) => (
              <div key={i} className="featured-card">
                <div className="art-box skeleton" />
                <div className="skeleton" style={{ height: 14, width: '78%', marginBottom: 6 }} />
                <div className="skeleton" style={{ height: 11, width: '52%' }} />
              </div>
            ))}
          </div>
        ) : (
          <div className="cards-4">
            {featuredTracks.slice(0, 8).map((item) => (
              <div
                key={item.uid}
                className="featured-card"
                role="button"
                tabIndex={0}
                onClick={() => (currentTrack?.uid === item.uid ? togglePlay() : void playTrack(item, featuredTracks))}
                onContextMenu={(e) => {
                  e.preventDefault();
                  setCardMenuUid(item.uid);
                }}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    if (currentTrack?.uid === item.uid) togglePlay();
                    else void playTrack(item, featuredTracks);
                  }
                }}
              >
                <div className="art-box">
                  <CoverImage src={item.artworkUrl} title={item.title} source={item.source} quality="high" />
                  <span className="src-badge">{getTrackSourceLabel(item.source)}</span>
                  <div className="hover-play">
                    {currentTrack?.uid === item.uid && isPlaying ? <IconPause size={15} /> : <IconPlay size={15} />}
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 4 }}>
                  <div style={{ flex: 1, minWidth: 0 }}>
                    <div className="card-title">{item.title}</div>
                    <div className="card-sub">{item.artist}</div>
                  </div>
                  <TrackActionsMenu
                    track={item}
                    buttonSize={26}
                    openExternal={cardMenuUid === item.uid}
                    onExternalClose={() => setCardMenuUid(null)}
                  />
                </div>
              </div>
            ))}
          </div>
        )}
      </section>

      <section>
        <div className="section-hdr">
          <h2>Плейлисти для будь-якого настрою</h2>
          <div className="section-note">Українська музика, фонк, тренування, рок і чіл</div>
        </div>
        <div className="curated-grid">
          {CURATED_PLAYLISTS.map((pl) => {
            const col = playlistToCollection(pl);
            const isSelected = activeCollection?.id === pl.id;
            const isBusy = quickPlayId === pl.id;
            return (
              <div
                key={pl.id}
                role="button"
                tabIndex={0}
                className={`curated-card-rich ${isSelected ? 'active' : ''}`}
                style={{
                  background: `linear-gradient(135deg, ${pl.gradient[0]}dd, ${pl.gradient[1]}99)`,
                }}
                onClick={() => void openCollection(col)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter' || e.key === ' ') {
                    e.preventDefault();
                    void openCollection(col);
                  }
                }}
              >
                <div className="curated-rich-top">
                  <span className="curated-icon-badge" aria-hidden="true">
                    <AppIcon name={pl.iconId} size={22} />
                  </span>
                  <button
                    type="button"
                    className="curated-play-btn"
                    aria-label={`Запустити ${pl.title}`}
                    title={`Слухати «${pl.title}»`}
                    disabled={isBusy}
                    onClick={(e) => {
                      e.stopPropagation();
                      void quickPlayCollection(col);
                    }}
                  >
                    {isBusy ? <IconRefresh size={15} className="spin-icon" /> : <IconPlay size={15} />}
                  </button>
                </div>
                <div>
                  <div className="curated-rich-title">{pl.title}</div>
                  <div className="curated-rich-desc">{pl.description}</div>
                </div>
              </div>
            );
          })}
        </div>
      </section>

      <section>
        <div className="section-hdr">
          <h2>Жанри та настрій</h2>
        </div>
        <div className="genre-grid">
          {MUSIC_GENRES.map((genre) => {
            const col = genreToCollection(genre);
            const isSelected = activeCollection?.id === col.id;
            return (
              <button
                key={genre.id}
                type="button"
                className={`genre-card ${isSelected ? 'active' : ''}`}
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
                onClick={() => void playQueueList(collectionTracks, activeCollection.title)}
              >
                <IconPlay size={15} />
                <span>Грати все</span>
              </button>
              <button
                type="button"
                className="cta-secondary"
                disabled={collectionLoading || collectionTracks.length === 0}
                onClick={() => void playQueueList(shuffleTracks(collectionTracks), `${activeCollection.title} (мікс)`)}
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
                onClick={() => setActiveCollection(null)}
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
                  <TrackRow key={t.uid} track={t} contextList={collectionTracks} />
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
                ['radio', 'Радіо'],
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
            visibleSimilar.map((t) => <TrackRow key={t.uid} track={t} contextList={filteredSimilar} />)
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
