import React, { Suspense, useEffect, useState } from 'react';
import { isTauriRuntime } from './bridge/tauriBridge';
import { DesktopUpdateProvider } from './components/DesktopUpdateProvider';
import { BottomGlassDock } from './components/BottomGlassDock';
import { IslandPillCard } from './components/IslandPillCard';
import { IslandWindow } from './components/IslandWindow';
import { TopGlassPill } from './components/TopGlassPill';
import { PlayerProvider, usePlaybackTime, usePlayer } from './state/PlayerContext';
import { HomeView } from './views/HomeView';

const RadioView = React.lazy(() => import('./views/RadioView').then((m) => ({ default: m.RadioView })));
const MediaView = React.lazy(() => import('./views/MediaView').then((m) => ({ default: m.MediaView })));
const Stage3DView = React.lazy(() => import('./views/Stage3DView').then((m) => ({ default: m.Stage3DView })));
const EqualizerView = React.lazy(() => import('./views/EqualizerView').then((m) => ({ default: m.EqualizerView })));
const ProfileView = React.lazy(() => import('./views/ProfileView').then((m) => ({ default: m.ProfileView })));
const QueueDrawer = React.lazy(() => import('./components/QueueDrawer').then((m) => ({ default: m.QueueDrawer })));

const RouteFallback: React.FC = () => (
  <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
    <span className="spinner" style={{ color: 'var(--accent)' }} />
  </div>
);

const FloatingIslandFallback: React.FC = () => {
  const {
    islandVisible,
    islandHostConnected,
    currentTrack,
    isPlaying,
    isBuffering,
    volume,
    setVolume,
    togglePlay,
    nextTrack,
    prevTrack,
    toggleIsland,
  } = usePlayer();
  const { currentTime, duration, seek } = usePlaybackTime();

  if (!islandVisible || isTauriRuntime() || islandHostConnected) return null;

  return (
    <IslandPillCard
      track={currentTrack}
      isPlaying={isPlaying}
      isBuffering={isBuffering}
      currentTime={currentTime}
      duration={duration}
      volume={volume}
      className="fallback-island"
      onPlayPause={togglePlay}
      onPrev={prevTrack}
      onNext={nextTrack}
      onSeek={seek}
      onClose={toggleIsland}
      onVolumeDelta={(delta) => setVolume(volume + delta)}
    />
  );
};

const AppShell: React.FC = () => {
  const { route, toastMessage, addLocalFiles, setMediaTab, navigate } = usePlayer();
  const [fileDragOver, setFileDragOver] = useState(false);

  // Native desktop app guards: block browser zoom, web shortcuts, and default page context menu
  useEffect(() => {
    const onWheel = (e: WheelEvent) => {
      if (e.ctrlKey || e.metaKey) {
        e.preventDefault();
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (!e.ctrlKey && !e.metaKey) return;
      const key = e.key.toLowerCase();
      if (
        key === '+' ||
        key === '-' ||
        key === '=' ||
        key === '0' ||
        key === 'p' ||
        key === 's' ||
        key === 'u' ||
        e.code === 'NumpadAdd' ||
        e.code === 'NumpadSubtract' ||
        e.code === 'Numpad0'
      ) {
        e.preventDefault();
      }
    };
    const onContextMenu = (e: MouseEvent) => {
      const target = e.target as HTMLElement | null;
      if (!target) return;
      if (target.closest('input, textarea, [contenteditable="true"]')) return;
      if (e.defaultPrevented) return;
      e.preventDefault();
    };
    window.addEventListener('wheel', onWheel, { passive: false });
    window.addEventListener('keydown', onKeyDown);
    document.addEventListener('contextmenu', onContextMenu);
    return () => {
      window.removeEventListener('wheel', onWheel);
      window.removeEventListener('keydown', onKeyDown);
      document.removeEventListener('contextmenu', onContextMenu);
    };
  }, []);

  useEffect(() => {
    let depth = 0;
    const onDragEnter = (e: DragEvent) => {
      if (e.dataTransfer?.types.includes('Files')) {
        e.preventDefault();
        depth++;
        setFileDragOver(true);
      }
    };
    const onDragOver = (e: DragEvent) => {
      if (e.dataTransfer?.types.includes('Files')) {
        e.preventDefault();
      }
    };
    const onDragLeave = () => {
      depth = Math.max(0, depth - 1);
      if (depth === 0) setFileDragOver(false);
    };
    const onDrop = (e: DragEvent) => {
      if (e.dataTransfer?.files && e.dataTransfer.files.length > 0) {
        e.preventDefault();
        depth = 0;
        setFileDragOver(false);
        addLocalFiles(e.dataTransfer.files);
        setMediaTab('local');
        navigate('media');
      }
    };
    window.addEventListener('dragenter', onDragEnter);
    window.addEventListener('dragover', onDragOver);
    window.addEventListener('dragleave', onDragLeave);
    window.addEventListener('drop', onDrop);
    return () => {
      window.removeEventListener('dragenter', onDragEnter);
      window.removeEventListener('dragover', onDragOver);
      window.removeEventListener('dragleave', onDragLeave);
      window.removeEventListener('drop', onDrop);
    };
  }, [addLocalFiles, setMediaTab, navigate]);

  return (
    <>
      <div className={`ambient-backdrop ${route === 'stage' ? 'stage-rich' : ''}`} />
      <TopGlassPill />
      <main className={`app-main ${route === 'stage' ? 'stage-main' : ''}`}>
        {route === 'home' && <HomeView />}
        <Suspense fallback={<RouteFallback />}>
          {route === 'radio' && <RadioView />}
          {route === 'media' && <MediaView />}
          {route === 'stage' && <Stage3DView />}
          {route === 'eq' && <EqualizerView />}
          {route === 'profile' && <ProfileView />}
        </Suspense>
      </main>
      <BottomGlassDock />
      <Suspense fallback={null}>
        <QueueDrawer />
      </Suspense>
      <FloatingIslandFallback />
      {fileDragOver && (
        <div className="drop-overlay">
          <div className="drop-overlay-card">Відпусти аудіофайли сюди, щоб додати в Медіатеку</div>
        </div>
      )}
      {toastMessage && (
        <div className="sys-toast" role="status" aria-live="polite" style={{ opacity: 1, transform: 'translateX(-50%) translateY(0)' }}>
          {toastMessage}
        </div>
      )}
    </>
  );
};

export const App: React.FC = () => {
  const params = new URLSearchParams(window.location.search);
  if (params.get('window') === 'island') {
    return <IslandWindow />;
  }
  return (
    <PlayerProvider>
      <DesktopUpdateProvider><AppShell /></DesktopUpdateProvider>
    </PlayerProvider>
  );
};
