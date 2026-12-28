import React, { useEffect, useMemo, useRef, useState } from 'react';
import {
  IconAdd,
  IconCheck,
  IconClose,
  IconDelete,
  IconEdit,
  IconFolderOpen,
  IconPlay,
  IconSearch,
  IconShuffle,
} from '../components/AppIcons';
import { mapRadioStationToTrack } from '../api/musicApi';
import { RadioStationCard } from '../components/RadioStationCard';
import { TrackRow } from '../components/TrackRow';
import { usePlayer } from '../state/PlayerContext';
import type { UnifiedTrack } from '../types/music';

function shuffleCopy(list: UnifiedTrack[]): UnifiedTrack[] {
  const arr = [...list];
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [arr[i], arr[j]] = [arr[j], arr[i]];
  }
  return arr;
}

export const MediaView: React.FC = () => {
  const {
    likedTracks,
    favoriteRadios,
    toggleFavRadio,
    playlists,
    localTracks,
    addLocalFiles,
    removeLocalTrack,
    clearLocalTracks,
    currentTrack,
    isPlaying,
    playTrack,
    togglePlay,
    createPlaylist,
    renamePlaylist,
    deletePlaylist,
    addTrackToPlaylist,
    removeTrackFromPlaylist,
    playQueueList,
    mediaTab: tab,
    setMediaTab: setTab,
  } = usePlayer();

  const [newPlName, setNewPlName] = useState('');
  const [selectedPlId, setSelectedPlId] = useState<string | null>(playlists[0]?.id || null);
  const [confirmDeleteId, setConfirmDeleteId] = useState<string | null>(null);
  const [editingPlId, setEditingPlId] = useState<string | null>(null);
  const [editPlDraft, setEditPlDraft] = useState('');
  const [favQuery, setFavQuery] = useState('');
  const [plQuery, setPlQuery] = useState('');
  const fileInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    setPlQuery('');
  }, [selectedPlId]);

  const activePl = playlists.find((p) => p.id === selectedPlId) || playlists[0] || null;
  const favRadioTracks = useMemo(() => favoriteRadios.map(mapRadioStationToTrack), [favoriteRadios]);

  const filteredLikes = useMemo(() => {
    const q = favQuery.trim().toLowerCase();
    if (!q) return likedTracks;
    return likedTracks.filter((t) => t.title.toLowerCase().includes(q) || t.artist.toLowerCase().includes(q));
  }, [likedTracks, favQuery]);

  const filteredPlTracks = useMemo(() => {
    const list = activePl?.tracks || [];
    const q = plQuery.trim().toLowerCase();
    if (!q) return list;
    return list.filter((t) => t.title.toLowerCase().includes(q) || t.artist.toLowerCase().includes(q));
  }, [activePl, plQuery]);

  useEffect(() => {
    if (!confirmDeleteId) return;
    const t = window.setTimeout(() => setConfirmDeleteId(null), 3500);
    return () => window.clearTimeout(t);
  }, [confirmDeleteId]);

  const handleCreate = async () => {
    if (!newPlName.trim()) return;
    const createdId = await createPlaylist(newPlName);
    if (createdId) setSelectedPlId(createdId);
    setNewPlName('');
  };

  const commitRename = () => {
    if (editingPlId && editPlDraft.trim()) {
      renamePlaylist(editingPlId, editPlDraft);
    }
    setEditingPlId(null);
    setEditPlDraft('');
  };

  return (
    <div className="page-inner">
      <section className="hero-row">
        <div>
          <h1 className="page-title">Медіатека</h1>
          <p className="page-sub">Улюблені треки, плейлісти, обране радіо та локальні файли (можна перетягнути прямо у вікно)</p>
        </div>
        <button className="cta-secondary" onClick={() => fileInputRef.current?.click()}>
          <IconFolderOpen size={15} />
          <span>Додати файли з ПК</span>
        </button>
        <input
          ref={fileInputRef}
          type="file"
          accept="audio/*,.mp3,.flac,.wav,.ogg,.opus,.m4a,.aac,.webm,.weba,.wma"
          multiple
          hidden
          onChange={(e) => {
            if (e.target.files) {
              addLocalFiles(e.target.files);
              setTab('local');
              e.target.value = '';
            }
          }}
        />
      </section>

      <div className="stat-grid">
        <button className={`stat-card ${tab === 'favorites' ? 'active' : ''}`} onClick={() => setTab('favorites')}>
          <span className="stat-num tabular">{likedTracks.length}</span>
          <span className="stat-lbl">Улюблені</span>
        </button>
        <button className={`stat-card ${tab === 'playlists' ? 'active' : ''}`} onClick={() => setTab('playlists')}>
          <span className="stat-num tabular">{playlists.length}</span>
          <span className="stat-lbl">Плейлісти</span>
        </button>
        <button className={`stat-card ${tab === 'radio' ? 'active' : ''}`} onClick={() => setTab('radio')}>
          <span className="stat-num tabular">{favoriteRadios.length}</span>
          <span className="stat-lbl">Обране радіо</span>
        </button>
        <button className={`stat-card ${tab === 'local' ? 'active' : ''}`} onClick={() => setTab('local')}>
          <span className="stat-num tabular">{localTracks.length}</span>
          <span className="stat-lbl">Локальні файли</span>
        </button>
      </div>

      {tab === 'favorites' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          {likedTracks.length > 0 && (
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, alignItems: 'center', justifyContent: 'space-between' }}>
              <div className="pill-search" style={{ maxWidth: 320, background: 'var(--card)' }}>
                <IconSearch size={14} style={{ opacity: 0.7, flexShrink: 0 }} />
                <input
                  type="text"
                  value={favQuery}
                  onChange={(e) => setFavQuery(e.target.value)}
                  placeholder="Фільтр улюблених..."
                  aria-label="Фільтр улюблених треків"
                />
                {favQuery && (
                  <button
                    type="button"
                    className="pill-icon-btn"
                    style={{ width: 22, height: 22 }}
                    onClick={() => setFavQuery('')}
                    aria-label="Очистити фільтр"
                  >
                    <IconClose size={12} />
                  </button>
                )}
              </div>
              <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                <button
                  className="cta-secondary"
                  style={{ height: 36, fontSize: 12.5 }}
                  disabled={!filteredLikes.length}
                  onClick={() => void playQueueList(shuffleCopy(filteredLikes), 'Улюблені (випадково)')}
                >
                  <IconShuffle size={14} /> Перемішати
                </button>
                <button
                  className="cta-primary"
                  style={{ height: 36, fontSize: 12.5 }}
                  disabled={!filteredLikes.length}
                  onClick={() => void playQueueList(filteredLikes, 'Улюблені')}
                >
                  <IconPlay size={14} /> Грати все
                </button>
              </div>
            </div>
          )}
          <div className="track-list">
            {filteredLikes.length ? (
              filteredLikes.map((t) => <TrackRow key={t.uid} track={t} contextList={filteredLikes} />)
            ) : (
              <div className="surface-card" style={{ color: 'var(--text2)', fontSize: 13 }}>
                {likedTracks.length
                  ? `Нічого не знайдено за фільтром «${favQuery}».`
                  : 'Поки немає улюблених треків. Натисни сердечко біля будь-якого треку на Головній або в пошуку.'}
              </div>
            )}
          </div>
        </div>
      )}

      {tab === 'radio' && (
        <div>
          {favoriteRadios.length === 0 ? (
            <div className="surface-card" style={{ color: 'var(--text2)', fontSize: 13 }}>
              Ще немає обраних радіостанцій. Відкрий вкладку «Радіо» й натисни сердечко біля улюбленого ефіру.
            </div>
          ) : (
            <section className="cards-2">
              {favoriteRadios.map((st, idx) => {
                const track = favRadioTracks[idx];
                return (
                  <RadioStationCard
                    key={st.stationId}
                    station={st}
                    compact
                    isCurrentPlaying={currentTrack?.uid === track.uid && isPlaying}
                    isFavorite
                    onPlay={() => (currentTrack?.uid === track.uid ? togglePlay() : void playTrack(track, favRadioTracks))}
                    onToggleFavorite={() => void toggleFavRadio(st)}
                  />
                );
              })}
            </section>
          )}
        </div>
      )}

      {tab === 'local' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          {localTracks.length === 0 ? (
            <div className="surface-card" style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 12, padding: 34, textAlign: 'center' }}>
              <IconFolderOpen size={28} style={{ color: 'var(--accent)' }} />
              <div style={{ fontSize: 15, fontWeight: 700 }}>Додай власні MP3, FLAC, WAV, M4A або OGG файли</div>
              <div style={{ fontSize: 13, color: 'var(--text2)', maxWidth: 460 }}>
                Перетягни файли прямо у вікно або натисни кнопку нижче. Локальні файли доступні протягом поточної сесії (браузер не має постійного доступу до диска після перезапуску).
              </div>
              <button className="cta-primary" onClick={() => fileInputRef.current?.click()}>
                Вибрати аудіофайли
              </button>
            </div>
          ) : (
            <>
              <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                <span style={{ fontSize: 12.5, color: 'var(--text2)' }}>
                  Доступні до закриття вікна плеєра • {localTracks.length} файлів
                </span>
                <button className="chip" onClick={clearLocalTracks}>
                  Очистити список
                </button>
              </div>
              <div className="track-list">
                {localTracks.map((t) => (
                  <div key={t.uid} style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                    <div style={{ flex: 1, minWidth: 0 }}>
                      <TrackRow track={t} contextList={localTracks} />
                    </div>
                    <button
                      className="row-icon-btn"
                      title="Прибрати зі списку"
                      aria-label="Прибрати локальний файл"
                      onClick={() => removeLocalTrack(t.uid)}
                    >
                      <IconDelete size={14} />
                    </button>
                  </div>
                ))}
              </div>
            </>
          )}
        </div>
      )}

      {tab === 'playlists' && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div className="surface-card" style={{ display: 'flex', flexWrap: 'wrap', gap: 10, alignItems: 'center' }}>
            <input
              className="inline-input inline-input-grow"
              placeholder="Назва нового плейліста..."
              aria-label="Назва нового плейліста"
              value={newPlName}
              onChange={(e) => setNewPlName(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') void handleCreate();
              }}
            />
            <button className="cta-primary" onClick={() => void handleCreate()}>
              <IconAdd size={15} />
              <span>Створити плейліст</span>
            </button>
          </div>

          <div className="playlists-grid">
            <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
              {playlists.length === 0 && (
                <div className="surface-card" style={{ fontSize: 13, color: 'var(--text2)' }}>
                  Ще немає плейлістів.
                </div>
              )}
              {playlists.map((pl) => {
                const isEditing = editingPlId === pl.id;
                const isConfirming = confirmDeleteId === pl.id;
                return (
                  <div
                    key={pl.id}
                    className="surface-card"
                    style={{
                      padding: '11px 12px',
                      cursor: 'pointer',
                      display: 'flex',
                      justifyContent: 'space-between',
                      alignItems: 'center',
                      gap: 8,
                      borderColor: activePl?.id === pl.id ? 'var(--accent)' : undefined,
                    }}
                    onClick={() => !isEditing && setSelectedPlId(pl.id)}
                  >
                    {isEditing ? (
                      <div style={{ display: 'flex', alignItems: 'center', gap: 6, flex: 1, minWidth: 0 }} onClick={(e) => e.stopPropagation()}>
                        <input
                          className="actions-create-input"
                          value={editPlDraft}
                          autoFocus
                          onChange={(e) => setEditPlDraft(e.target.value)}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter') commitRename();
                            if (e.key === 'Escape') setEditingPlId(null);
                          }}
                        />
                        <button className="row-icon-btn" style={{ width: 26, height: 26, color: 'var(--accent)' }} onClick={commitRename} aria-label="Зберегти назву">
                          <IconCheck size={14} />
                        </button>
                        <button className="row-icon-btn" style={{ width: 26, height: 26 }} onClick={() => setEditingPlId(null)} aria-label="Скасувати">
                          <IconClose size={14} />
                        </button>
                      </div>
                    ) : (
                      <>
                        <div style={{ minWidth: 0, flex: 1 }}>
                          <div style={{ fontWeight: 700, fontSize: 13.5, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>{pl.name}</div>
                          <div style={{ fontSize: 11.5, color: 'var(--text2)' }}>{pl.tracks.length} треків</div>
                        </div>
                        <div style={{ display: 'flex', alignItems: 'center', gap: 2 }} onClick={(e) => e.stopPropagation()}>
                          {!pl.serverId && (
                            <button
                              className="row-icon-btn"
                              style={{ width: 28, height: 28 }}
                              onClick={() => {
                                setEditingPlId(pl.id);
                                setEditPlDraft(pl.name);
                              }}
                              title="Перейменувати"
                              aria-label="Перейменувати плейліст"
                            >
                              <IconEdit size={13} />
                            </button>
                          )}
                          {isConfirming ? (
                            <button
                              className="chip"
                              style={{ height: 26, padding: '0 8px', fontSize: 11, borderColor: '#E06C75', color: '#E06C75' }}
                              onClick={() => {
                                setConfirmDeleteId(null);
                                void deletePlaylist(pl.id);
                              }}
                            >
                              Видалити?
                            </button>
                          ) : (
                            <button
                              className="row-icon-btn"
                              style={{ width: 28, height: 28 }}
                              onClick={() => setConfirmDeleteId(pl.id)}
                              title="Видалити плейліст"
                              aria-label="Видалити плейліст"
                            >
                              <IconDelete size={14} />
                            </button>
                          )}
                        </div>
                      </>
                    )}
                  </div>
                );
              })}
            </div>

            <div className="surface-card" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
              {activePl ? (
                <>
                  <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: 8 }}>
                    <div>
                      <h3 style={{ fontSize: 17, fontWeight: 800 }}>{activePl.name}</h3>
                      <div style={{ fontSize: 12, color: 'var(--text2)' }}>{activePl.tracks.length} треків</div>
                    </div>
                    <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
                      <button
                        className="cta-secondary"
                        style={{ height: 34, fontSize: 12 }}
                        disabled={!currentTrack}
                        onClick={() => currentTrack && void addTrackToPlaylist(activePl.id, currentTrack)}
                      >
                        <IconAdd size={14} /> Поточний трек
                      </button>
                      <button
                        className="cta-secondary"
                        style={{ height: 34, fontSize: 12 }}
                        disabled={!filteredPlTracks.length}
                        onClick={() => void playQueueList(shuffleCopy(filteredPlTracks), `${activePl.name} (випадково)`)}
                      >
                        <IconShuffle size={14} /> Перемішати
                      </button>
                      <button
                        className="cta-primary"
                        style={{ height: 34, fontSize: 12 }}
                        disabled={!filteredPlTracks.length}
                        onClick={() => void playQueueList(filteredPlTracks, activePl.name)}
                      >
                        <IconPlay size={14} /> Грати
                      </button>
                    </div>
                  </div>
                  {activePl.tracks.length > 0 && (
                    <div className="pill-search" style={{ maxWidth: 300, background: 'var(--surface)' }}>
                      <IconSearch size={13} style={{ opacity: 0.7, flexShrink: 0 }} />
                      <input
                        type="text"
                        value={plQuery}
                        onChange={(e) => setPlQuery(e.target.value)}
                        placeholder="Пошук у плейлісті..."
                        aria-label="Пошук у плейлісті"
                      />
                      {plQuery && (
                        <button
                          type="button"
                          className="pill-icon-btn"
                          style={{ width: 22, height: 22 }}
                          onClick={() => setPlQuery('')}
                          aria-label="Очистити фільтр плейліста"
                        >
                          <IconClose size={12} />
                        </button>
                      )}
                    </div>
                  )}
                  <div className="track-list">
                    {filteredPlTracks.length ? (
                      filteredPlTracks.map((t) => (
                        <div key={t.uid} style={{ display: 'flex', alignItems: 'center', gap: 6 }}>
                          <div style={{ flex: 1, minWidth: 0 }}>
                            <TrackRow track={t} contextList={filteredPlTracks} />
                          </div>
                          <button
                            className="row-icon-btn"
                            title="Прибрати з плейліста"
                            aria-label="Прибрати з плейліста"
                            onClick={() => void removeTrackFromPlaylist(activePl.id, t.uid)}
                          >
                            <IconDelete size={14} />
                          </button>
                        </div>
                      ))
                    ) : (
                      <div style={{ color: 'var(--text2)', fontSize: 13 }}>
                        {activePl.tracks.length
                          ? `Нічого не знайдено за фільтром «${plQuery}».`
                          : 'Плейліст порожній — додай трек через меню «⋯» біля будь-якої пісні або кнопкою зверху.'}
                      </div>
                    )}
                  </div>
                </>
              ) : (
                <div style={{ color: 'var(--text2)', fontSize: 13 }}>Створи перший плейліст ліворуч.</div>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
