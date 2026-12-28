import React, { useEffect, useState } from 'react';
import { emitTauriAction, listenTauriEvent } from '../bridge/tauriBridge';
import type { SyncedIslandState } from '../types/music';
import { IslandPillCard } from './IslandPillCard';

export const IslandWindow: React.FC = () => {
  const [state, setState] = useState<SyncedIslandState | null>(null);

  useEffect(() => {
    document.body.classList.add('island-mode');
    let unsub: (() => void) | undefined;
    void listenTauriEvent<SyncedIslandState>('player-state-sync', (payload) => {
      setState(payload);
    }).then((u) => {
      unsub = u;
      void emitTauriAction('island-ready');
    });
    return () => {
      document.body.classList.remove('island-mode');
      unsub?.();
    };
  }, []);

  if (!state) return null;

  return (
    <div className="native-island-shell" data-tauri-drag-region>
      <IslandPillCard
        track={state.track}
        isPlaying={state.isPlaying}
        isBuffering={Boolean(state.isBuffering)}
        currentTime={state.currentTime}
        duration={state.duration}
        accentColor={state.accentHex || 'var(--accent)'}
        volume={state.volume}
        draggableRegion
        className="native-island-card"
        onPlayPause={() => void emitTauriAction('playPause')}
        onPrev={() => void emitTauriAction('prev')}
        onNext={() => void emitTauriAction('next')}
        onSeek={(sec) => void emitTauriAction('seek', sec)}
        onClose={() => void emitTauriAction('hide')}
        onVolumeDelta={(delta) => void emitTauriAction('volumeDelta', delta)}
      />
    </div>
  );
};
