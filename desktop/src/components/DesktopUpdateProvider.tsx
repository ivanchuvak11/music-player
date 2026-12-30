import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react';
import { isTauriRuntime } from '../bridge/tauriBridge';
import {
  checkDesktopUpdate, DESKTOP_APP_VERSION, formatBytesMb, getCurrentDesktopVersion,
  installDesktopUpdate, type DesktopReleaseInfo,
} from '../api/updaterApi';

type UpdateState = {
  currentVersion: string;
  info: DesktopReleaseInfo | null;
  checking: boolean;
  checked: boolean;
  installing: boolean;
  error: string | null;
  check: (manual?: boolean) => Promise<void>;
  openPrompt: () => void;
};
const UpdateContext = createContext<UpdateState | null>(null);

export function useDesktopUpdate(): UpdateState {
  const value = useContext(UpdateContext);
  if (!value) throw new Error('DesktopUpdateProvider missing');
  return value;
}

export function DesktopUpdateProvider({ children }: { children: React.ReactNode }) {
  const [currentVersion, setCurrentVersion] = useState(DESKTOP_APP_VERSION);
  const [info, setInfo] = useState<DesktopReleaseInfo | null>(null);
  const [checking, setChecking] = useState(false);
  const [checked, setChecked] = useState(false);
  const [installing, setInstalling] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [prompt, setPrompt] = useState(false);
  const pending = useRef(false);
  const installingRef = useRef(false);
  const postponed = useRef<string | null>(null);
  const dialog = useRef<HTMLDialogElement>(null);

  const check = useCallback(async (manual = false) => {
    if (pending.current || installingRef.current) return;
    pending.current = true;
    setChecking(true);
    setError(null);
    try {
      const current = await getCurrentDesktopVersion();
      setCurrentVersion(current);
      const release = await checkDesktopUpdate(current);
      setInfo(release);
      setChecked(true);
      if (release?.isNewer && (manual || postponed.current !== release.version)) setPrompt(true);
    } catch (err) {
      // Automatic network failures must never interrupt launch or playback.
      if (manual) setError(err instanceof Error ? err.message : 'Не вдалося перевірити оновлення');
    } finally {
      pending.current = false;
      setChecking(false);
    }
  }, []);

  useEffect(() => {
    if (!isTauriRuntime()) return;
    const timer = window.setTimeout(() => void check(), 1000);
    const periodic = window.setInterval(() => void check(), 60 * 60 * 1000);
    const onOnline = () => void check();
    window.addEventListener('online', onOnline);
    return () => {
      window.clearTimeout(timer);
      window.clearInterval(periodic);
      window.removeEventListener('online', onOnline);
    };
  }, [check]);

  useEffect(() => {
    if (prompt && info?.isNewer && dialog.current && !dialog.current.open) dialog.current.showModal();
  }, [prompt, info]);

  const postpone = () => {
    if (installingRef.current) return;
    postponed.current = info?.version ?? null;
    setPrompt(false);
  };
  const startInstall = async () => {
    if (!info?.isNewer || installingRef.current) return;
    installingRef.current = true;
    setInstalling(true);
    setError(null);
    try {
      await installDesktopUpdate(info);
      // Native app exits only after the verified installer starts successfully.
      if (!isTauriRuntime()) postponeAfterBrowserDownload();
    } catch (err) {
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      installingRef.current = false;
      setInstalling(false);
    }
  };
  const postponeAfterBrowserDownload = () => {
    postponed.current = info?.version ?? null;
    setPrompt(false);
  };

  return (
    <UpdateContext.Provider value={{ currentVersion, info, checking, checked, installing, error, check,
      openPrompt: () => { if (info?.isNewer) { setError(null); setPrompt(true); } } }}>
      {children}
      {prompt && info?.isNewer && (
        <dialog className="desktop-update-dialog surface-card" ref={dialog}
          aria-labelledby="desktop-update-title"
          onCancel={e => { e.preventDefault(); postpone(); }}>
          <h2 id="desktop-update-title">Доступне оновлення</h2>
          <p>Music Player PC v{currentVersion} → v{info.version}</p>
          <p className="desktop-update-detail">{info.installerName} · {formatBytesMb(info.sizeBytes)}</p><p className="desktop-update-detail">Відкласти можна до наступного запуску або перевірити вручну.</p>
          <p>{isTauriRuntime() ? 'Встановлення відкриє інсталятор. Після його успішного запуску плеєр закриється.' : 'Завантажений інсталятор потрібно буде запустити вручну.'}</p>
          {installing && <p role="status">Завантаження та перевірка інсталятора…</p>}
          {error && <p role="alert" className="desktop-update-error">{error}</p>}
          <div className="desktop-update-actions">
            <button type="button" className="cta-secondary" disabled={installing} onClick={postpone}>Відкласти</button>
            <button type="button" className="cta-primary" disabled={installing} onClick={() => void startInstall()}>
              {installing ? 'Підготовка…' : 'Встановити'}
            </button>
          </div>
        </dialog>
      )}
    </UpdateContext.Provider>
  );
}
