import type { SyncedIslandState } from '../types/music';

declare global {
  interface Window {
    __TAURI_INTERNALS__?: unknown;
  }
}

export interface HostActionEvent {
  action: string;
  value?: unknown;
}

export interface IslandHostHealth {
  connected: boolean;
  hotkeyRegistered: boolean;
  hotkey: string;
  islandVisible: boolean;
}

const CLIENT_ID =
  typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `tab_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;

export function isTauriRuntime(): boolean {
  return typeof window !== 'undefined' && '__TAURI_INTERNALS__' in window;
}

export function isLocalLauncherRuntime(): boolean {
  if (typeof window === 'undefined' || isTauriRuntime()) return false;
  return window.location.hostname === '127.0.0.1' || window.location.hostname === 'localhost';
}

let cachedProxyPort: number | null = null;

export async function getLocalProxyPort(): Promise<number | null> {
  if (!isTauriRuntime()) return null;
  if (cachedProxyPort) return cachedProxyPort;
  try {
    const { invoke } = await import('@tauri-apps/api/core');
    const port = await invoke<number>('get_proxy_port');
    cachedProxyPort = port;
    return port;
  } catch {
    return null;
  }
}

export async function resolveYouTubeViaTauri(videoId: string, forceRefresh = false): Promise<string | null> {
  if (!isTauriRuntime()) return null;
  try {
    const { invoke } = await import('@tauri-apps/api/core');
    return await invoke<string>('resolve_youtube_stream', { videoId, forceRefresh });
  } catch {
    return null;
  }
}

export async function getIslandHostHealth(): Promise<IslandHostHealth> {
  if (isTauriRuntime()) {
    try {
      const { invoke } = await import('@tauri-apps/api/core');
      const hotkeyRegistered = await invoke<boolean>('get_hotkey_status');
      return { connected: true, hotkeyRegistered: Boolean(hotkeyRegistered), hotkey: 'Alt+Q', islandVisible: false };
    } catch {
      return { connected: true, hotkeyRegistered: false, hotkey: 'Alt+Q', islandVisible: false };
    }
  }
  if (!isLocalLauncherRuntime()) {
    return { connected: false, hotkeyRegistered: false, hotkey: 'Alt+Q', islandVisible: false };
  }
  try {
    const res = await fetch('/local-proxy/health', { cache: 'no-store' });
    if (!res.ok) {
      return { connected: false, hotkeyRegistered: false, hotkey: 'Alt+Q', islandVisible: false };
    }
    const data = (await res.json()) as {
      islandHostConnected?: boolean;
      hotkeyRegistered?: boolean;
      hotkey?: string;
      islandVisible?: boolean;
    };
    return {
      connected: data.islandHostConnected === true,
      hotkeyRegistered: data.hotkeyRegistered === true,
      hotkey: typeof data.hotkey === 'string' && data.hotkey ? data.hotkey : 'Alt+Q',
      islandVisible: data.islandVisible === true,
    };
  } catch {
    return { connected: false, hotkeyRegistered: false, hotkey: 'Alt+Q', islandVisible: false };
  }
}

export async function toggleIslandOnHost(explicitVisible?: boolean): Promise<boolean | null> {
  if (isTauriRuntime()) {
    try {
      const { invoke } = await import('@tauri-apps/api/core');
      await invoke('set_island_state', { visible: Boolean(explicitVisible) });
      return Boolean(explicitVisible);
    } catch {
      return null;
    }
  }
  if (!isLocalLauncherRuntime()) return null;
  try {
    const body = typeof explicitVisible === 'boolean' ? JSON.stringify({ visible: explicitVisible }) : '{}';
    const res = await fetch('/local-proxy/toggle-island', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body,
    });
    if (!res.ok) return null;
    const data = (await res.json()) as { visible?: boolean };
    return typeof data.visible === 'boolean' ? data.visible : null;
  } catch {
    return null;
  }
}

export async function resetIslandPositionOnHost(): Promise<void> {
  if (isTauriRuntime()) {
    try {
      const { invoke } = await import('@tauri-apps/api/core');
      await invoke('reset_island_position');
    } catch {
      // ignore
    }
    return;
  }
  if (!isLocalLauncherRuntime()) return;
  await sendHostAction('resetIslandPos');
}

export async function registerToggleShortcutInTauri(combo: string): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  try {
    const { invoke } = await import('@tauri-apps/api/core');
    return await invoke<boolean>('register_shortcuts', { binds: { toggleIsland: combo } });
  } catch {
    return false;
  }
}

let lastStatePostAt = 0;
let lastImportantKey = '';
let pendingPostTimer: number | null = null;
let latestPendingPayload: string | null = null;
let cachedTauriEmit: ((event: string, payload?: unknown) => Promise<void>) | null = null;
let lastTauriEmitAt = 0;
let lastTauriImportantKey = '';

async function getTauriEmit() {
  if (cachedTauriEmit) return cachedTauriEmit;
  const { emit } = await import('@tauri-apps/api/event');
  cachedTauriEmit = emit;
  return emit;
}

function flushLocalStatePost(payload: string) {
  lastStatePostAt = Date.now();
  void fetch('/local-proxy/state', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'X-MP-Client-Id': CLIENT_ID,
    },
    body: payload,
    keepalive: false,
  }).catch(() => {
    // launcher not connected
  });
}

export async function pushIslandStateToHost(state: SyncedIslandState, force = false): Promise<void> {
  if (isTauriRuntime()) {
    const importantKey = JSON.stringify({
      visible: state.visible,
      volume: state.volume,
      isPlaying: state.isPlaying,
      isBuffering: state.isBuffering === true,
      trackUid: state.track?.uid || null,
      duration: Math.round(state.duration || 0),
      accentHex: state.accentHex,
      toggleIslandBind: state.toggleIslandBind,
      recordingBind: state.recordingBind === true,
    });
    const now = Date.now();
    if (!force && importantKey === lastTauriImportantKey) {
      if (!state.visible || now - lastTauriEmitAt < 250) {
        return;
      }
    }
    lastTauriImportantKey = importantKey;
    lastTauriEmitAt = now;
    try {
      const emit = await getTauriEmit();
      await emit('player-state-sync', state);
    } catch {
      // ignore in non-tauri contexts
    }
    return;
  }

  if (!isLocalLauncherRuntime()) return;

  const { visible: _unused, ...metadata } = state;
  const importantKey = JSON.stringify({
    volume: metadata.volume,
    isPlaying: metadata.isPlaying,
    isBuffering: metadata.isBuffering === true,
    trackUid: metadata.track?.uid || null,
    duration: Math.round(metadata.duration || 0),
    accentHex: metadata.accentHex,
    toggleIslandBind: metadata.toggleIslandBind,
    recordingBind: metadata.recordingBind === true,
  });

  const payload = JSON.stringify(metadata);
  const now = Date.now();

  if (force || importantKey !== lastImportantKey || now - lastStatePostAt >= 250) {
    lastImportantKey = importantKey;
    if (pendingPostTimer !== null) {
      window.clearTimeout(pendingPostTimer);
      pendingPostTimer = null;
      latestPendingPayload = null;
    }
    flushLocalStatePost(payload);
    return;
  }

  latestPendingPayload = payload;
  if (pendingPostTimer === null) {
    pendingPostTimer = window.setTimeout(() => {
      pendingPostTimer = null;
      if (latestPendingPayload) {
        const p = latestPendingPayload;
        latestPendingPayload = null;
        flushLocalStatePost(p);
      }
    }, Math.max(40, 250 - (now - lastStatePostAt)));
  }
}

export async function listenTauriEvent<T>(eventName: string, handler: (payload: T) => void): Promise<() => void> {
  if (!isTauriRuntime()) return () => {};
  try {
    const { listen } = await import('@tauri-apps/api/event');
    const unlisten = await listen<T>(eventName, (event) => handler(event.payload));
    return unlisten;
  } catch {
    return () => {};
  }
}

export async function subscribeHostActions(handler: (ev: HostActionEvent) => void): Promise<() => void> {
  if (isTauriRuntime()) {
    const unsubs: Array<() => void> = [];
    const u1 = await listenTauriEvent<{ action: string }>('hotkey-action', (p) => {
      handler({ action: p.action });
    });
    const u2 = await listenTauriEvent<HostActionEvent>('island-action', (p) => {
      handler(p);
    });
    unsubs.push(u1, u2);
    return () => unsubs.forEach((u) => u());
  }

  if (!isLocalLauncherRuntime() || typeof EventSource === 'undefined') {
    return () => {};
  }

  const es = new EventSource(`/local-proxy/events?role=app&clientId=${encodeURIComponent(CLIENT_ID)}`);
  es.onopen = () => {
    void fetch('/local-proxy/app-ready', { method: 'POST' }).catch(() => {});
  };

  const onAction = (e: MessageEvent) => {
    try {
      const parsed = JSON.parse(e.data) as HostActionEvent;
      if (parsed && typeof parsed.action === 'string') {
        handler(parsed);
      }
    } catch {
      // ignore malformed event
    }
  };

  const onVisibility = (e: MessageEvent) => {
    try {
      const parsed = JSON.parse(e.data) as { visible?: boolean };
      if (typeof parsed.visible === 'boolean') {
        handler({ action: 'visibility', value: parsed.visible });
      }
    } catch {
      // ignore malformed event
    }
  };

  es.addEventListener('action', onAction as EventListener);
  es.addEventListener('visibility', onVisibility as EventListener);

  return () => {
    es.removeEventListener('action', onAction as EventListener);
    es.removeEventListener('visibility', onVisibility as EventListener);
    es.close();
  };
}

export async function sendHostAction(action: string, value?: unknown): Promise<void> {
  if (isTauriRuntime()) {
    try {
      const { emit } = await import('@tauri-apps/api/event');
      await emit('island-action', { action, value });
    } catch {
      // ignore
    }
    return;
  }

  if (!isLocalLauncherRuntime()) return;
  try {
    await fetch('/local-proxy/action', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-MP-Client-Id': CLIENT_ID,
      },
      body: JSON.stringify({ action, value }),
    });
  } catch {
    // ignore
  }
}

export async function emitTauriAction(action: string, value?: unknown): Promise<void> {
  await sendHostAction(action, value);
}

export async function minimizeMainWindow(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    const { getCurrentWindow } = await import('@tauri-apps/api/window');
    await getCurrentWindow().minimize();
  } catch {
    // ignore
  }
}

export async function toggleMaximizeMainWindow(): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  try {
    const { getCurrentWindow } = await import('@tauri-apps/api/window');
    const win = getCurrentWindow();
    await win.toggleMaximize();
    return await win.isMaximized();
  } catch {
    return false;
  }
}

export async function closeMainWindow(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    const { getCurrentWindow } = await import('@tauri-apps/api/window');
    await getCurrentWindow().close();
  } catch {
    // ignore
  }
}

export async function isMainWindowMaximized(): Promise<boolean> {
  if (!isTauriRuntime()) return false;
  try {
    const { getCurrentWindow } = await import('@tauri-apps/api/window');
    return await getCurrentWindow().isMaximized();
  } catch {
    return false;
  }
}

export async function startMainWindowDragging(): Promise<void> {
  if (!isTauriRuntime()) return;
  try {
    const { getCurrentWindow } = await import('@tauri-apps/api/window');
    await getCurrentWindow().startDragging();
  } catch {
    // ignore
  }
}
