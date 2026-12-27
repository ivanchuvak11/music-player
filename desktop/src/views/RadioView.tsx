import React, { useEffect, useMemo, useRef, useState } from 'react';
import { IconClose, IconSearch } from '../components/AppIcons';
import {
  getPopularRadio,
  getRadioByCountry,
  getRadioByGenre,
  mapRadioStationToTrack,
  searchRadio,
} from '../api/musicApi';
import { RadioStationCard } from '../components/RadioStationCard';
import { usePlayer } from '../state/PlayerContext';
import type { RadioStation } from '../types/music';

type RadioFilter =
  | { kind: 'popular' }
  | { kind: 'favorites' }
  | { kind: 'country'; code: string }
  | { kind: 'genre'; slug: string };

const CHIPS: Array<{ label: string; filter: RadioFilter; id: string }> = [
  { id: 'popular', label: 'Популярні', filter: { kind: 'popular' } },
  { id: 'favorites', label: 'Обрані', filter: { kind: 'favorites' } },
  { id: 'ua', label: 'Україна', filter: { kind: 'country', code: 'UA' } },
  { id: 'jazz', label: 'Jazz', filter: { kind: 'genre', slug: 'jazz' } },
  { id: 'lofi', label: 'Lofi', filter: { kind: 'genre', slug: 'lofi' } },
  { id: 'electronic', label: 'Electronic', filter: { kind: 'genre', slug: 'electronic' } },
  { id: 'rock', label: 'Rock', filter: { kind: 'genre', slug: 'rock' } },
];

export const RadioView: React.FC = () => {
  const {
    radioStations,
    favoriteRadios,
    isFavRadio,
    toggleFavRadio,
    currentTrack,
    isPlaying,
    playTrack,
    togglePlay,
  } = usePlayer();

  const [activeId, setActiveId] = useState<string>('popular');
  const [query, setQuery] = useState('');
  const [stations, setStations] = useState<RadioStation[]>(radioStations);
  const [loading, setLoading] = useState(false);
  const reqIdRef = useRef(0);

  const activeChip = CHIPS.find((c) => c.id === activeId) || CHIPS[0];
  const stationTracks = useMemo(() => stations.map(mapRadioStationToTrack), [stations]);

  useEffect(() => {
    const trimmed = query.trim();
    if (!trimmed && activeChip.filter.kind === 'favorites') {
      reqIdRef.current++;
      setStations(favoriteRadios);
      setLoading(false);
      return;
    }
    if (!trimmed && activeChip.filter.kind === 'popular') {
      reqIdRef.current++;
      setStations(radioStations);
      setLoading(false);
      return;
    }

    const reqId = ++reqIdRef.current;
    setLoading(true);
    const timer = window.setTimeout(async () => {
      try {
        let list: RadioStation[];
        if (trimmed) {
          list = await searchRadio(trimmed, 24);
        } else if (activeChip.filter.kind === 'country') {
          list = await getRadioByCountry(activeChip.filter.code, 24);
        } else if (activeChip.filter.kind === 'genre') {
          list = await getRadioByGenre(activeChip.filter.slug, 24);
        } else {
          list = await getPopularRadio(24);
        }
        if (reqId === reqIdRef.current) setStations(list);
      } catch {
        if (reqId === reqIdRef.current) setStations([]);
      } finally {
        if (reqId === reqIdRef.current) setLoading(false);
      }
    }, 260);
    return () => {
      window.clearTimeout(timer);
    };
  }, [activeId, query, radioStations, favoriteRadios]);

  return (
    <div className="page-inner">
      <section className="hero-row">
        <div>
          <h1 className="page-title">Інтернет-радіо</h1>
          <p className="page-sub">Прямі ефіри з Radio Browser через локальний проксі з еквалайзером</p>
        </div>
        <div className="pill-search" style={{ maxWidth: 280, background: 'var(--card)' }}>
          <IconSearch size={14} style={{ opacity: 0.7, flexShrink: 0 }} />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Пошук станції..."
            aria-label="Пошук радіостанцій"
          />
          {query && (
            <button
              type="button"
              className="pill-icon-btn"
              style={{ width: 22, height: 22 }}
              onClick={() => setQuery('')}
              aria-label="Очистити пошук станцій"
            >
              <IconClose size={12} />
            </button>
          )}
        </div>
      </section>

      <div className="chip-row">
        {CHIPS.map((c) => {
          const isActive = activeId === c.id && !query.trim();
          const label = c.id === 'favorites' ? `♥ Обрані (${favoriteRadios.length})` : c.label;
          return (
            <button
              key={c.id}
              className={`chip ${isActive ? 'active' : ''}`}
              onClick={() => {
                setQuery('');
                setActiveId(c.id);
              }}
            >
              {label}
            </button>
          );
        })}
      </div>

      {loading ? (
        <div style={{ display: 'flex', alignItems: 'center', gap: 10, color: 'var(--text2)', padding: 18 }}>
          <span className="spinner" />
          <span>Завантажуємо станції...</span>
        </div>
      ) : stations.length === 0 ? (
        <div className="surface-card" style={{ color: 'var(--text2)', fontSize: 13 }}>
          {activeId === 'favorites' && !query.trim()
            ? 'Поки немає обраних станцій. Натисни сердечко біля будь-якої станції.'
            : 'Станцій не знайдено. Спробуйте інший жанр або запит.'}
        </div>
      ) : (
        <section className="cards-2">
          {stations.map((st, idx) => {
            const track = stationTracks[idx];
            return (
              <RadioStationCard
                key={st.stationId}
                station={st}
                isCurrentPlaying={currentTrack?.uid === track.uid && isPlaying}
                isFavorite={isFavRadio(st.stationId)}
                onPlay={() => (currentTrack?.uid === track.uid ? togglePlay() : void playTrack(track, stationTracks))}
                onToggleFavorite={() => void toggleFavRadio(st)}
              />
            );
          })}
        </section>
      )}
    </div>
  );
};
