import React, { useEffect, useRef, useState } from 'react';
import {
  IconBarChart,
  IconCopy,
  IconDownload,
  IconExternalLink,
  IconEye,
  IconEyeOff,
  IconRefresh,
} from '../components/AppIcons';
import { getUserStatsSummary } from '../api/musicApi';
import {
  checkDesktopUpdate,
  DESKTOP_APP_VERSION,
  formatBytesMb,
  GITHUB_RELEASES_URL,
  type DesktopReleaseInfo,
} from '../api/updaterApi';
import { isLocalLauncherRuntime, isTauriRuntime, resetIslandPositionOnHost } from '../bridge/tauriBridge';
import { usePlayer } from '../state/PlayerContext';
import { ACCENT_PRESETS, BACKGROUND_PRESETS, hexToHsv, hsvToHex } from '../theme/appearance';
import type { UserStatsSummary } from '../types/music';
import { formatKeyEvent, isSafeGlobalHotkey, prettyBind } from '../utils/format';

export const ProfileView: React.FC = () => {
  const {
    session,
    signIn,
    signUp,
    signOut,
    bgHex,
    accentHex,
    ambientLevel,
    setBgHex,
    setAccentHex,
    setAmbientLevel,
    resetTheme,
    toggleIslandBind,
    setToggleIslandBind,
    resetToggleIslandBind,
    recordingBind,
    setRecordingBind,
    islandHostConnected,
    hotkeyRegistered,
    islandVisible,
    toggleIsland,
    showToast,
    resetAllData,
  } = usePlayer();

  const [authMode, setAuthMode] = useState<'login' | 'register'>('login');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [username, setUsername] = useState('');
  const [authLoading, setAuthLoading] = useState(false);

  const [hsvTarget, setHsvTarget] = useState<'bg' | 'accent'>('accent');
  const initHsv = hexToHsv(accentHex);
  const [hsvHue, setHsvHue] = useState(initHsv.h);
  const [hsvPos, setHsvPos] = useState<{ x: number; y: number }>({ x: initHsv.s, y: 1 - initHsv.v });
  const [hexDraft, setHexDraft] = useState(accentHex.toUpperCase());
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const lastInternalHexRef = useRef<string | null>(null);
  const lastTargetRef = useRef<'bg' | 'accent'>(hsvTarget);

  const [statsPeriod, setStatsPeriod] = useState<'week' | 'month' | 'all'>('week');
  const [stats, setStats] = useState<UserStatsSummary | null>(null);
  const [statsLoading, setStatsLoading] = useState(false);

  const [updateChecking, setUpdateChecking] = useState(false);
  const [updateInfo, setUpdateInfo] = useState<DesktopReleaseInfo | null>(null);
  const [updateCheckedOnce, setUpdateCheckedOnce] = useState(false);
  const [startupEnabled, setStartupEnabled] = useState(false);
  const [startupBusy, setStartupBusy] = useState(false);
  const [confirmReset, setConfirmReset] = useState(false);
  const [confirmSignOut, setConfirmSignOut] = useState(false);

  useEffect(() => {
    if (!confirmReset) return;
    const t = window.setTimeout(() => setConfirmReset(false), 3500);
    return () => window.clearTimeout(t);
  }, [confirmReset]);

  useEffect(() => {
    if (!confirmSignOut) return;
    const t = window.setTimeout(() => setConfirmSignOut(false), 3500);
    return () => window.clearTimeout(t);
  }, [confirmSignOut]);

  const localLauncher = isLocalLauncherRuntime();
  const nativeHostActive = isTauriRuntime() || islandHostConnected;
  const activeHex = hsvTarget === 'bg' ? bgHex : accentHex;

  useEffect(() => {
    if (!localLauncher) return;
    let cancelled = false;
    fetch('/local-proxy/startup')
      .then((r) => (r.ok ? r.json() : null))
      .then((d: { enabled?: boolean } | null) => {
        if (!cancelled && d && typeof d.enabled === 'boolean') setStartupEnabled(d.enabled);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [localLauncher]);

  const toggleStartup = async () => {
    if (startupBusy) return;
    setStartupBusy(true);
    try {
      const res = await fetch('/local-proxy/startup', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled: !startupEnabled }),
      });
      if (res.ok) {
        const data = (await res.json()) as { enabled?: boolean };
        const next = Boolean(data.enabled);
        setStartupEnabled(next);
        showToast(next ? 'Острівець запускатиметься разом із Windows' : 'Автозапуск острівця вимкнено');
      }
    } catch {
      showToast('Не вдалося змінити автозапуск');
    } finally {
      setStartupBusy(false);
    }
  };

  // Sync HSV picker & HEX input whenever target or theme preset changes externally
  useEffect(() => {
    setHexDraft(activeHex.toUpperCase());
    if (lastTargetRef.current === hsvTarget && lastInternalHexRef.current === activeHex.toLowerCase()) {
      return;
    }
    lastTargetRef.current = hsvTarget;
    lastInternalHexRef.current = null;
    const hsv = hexToHsv(activeHex);
    setHsvHue(hsv.h);
    setHsvPos({ x: hsv.s, y: 1 - hsv.v });
  }, [activeHex, hsvTarget]);

  // Load user stats when authenticated
  useEffect(() => {
    if (!session) {
      setStats(null);
      return;
    }
    let cancelled = false;
    setStatsLoading(true);
    getUserStatsSummary(statsPeriod)
      .then((res) => {
        if (!cancelled) setStats(res);
      })
      .catch(() => {
        if (!cancelled) setStats(null);
      })
      .finally(() => {
        if (!cancelled) setStatsLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [session?.userId, statsPeriod]);

  const handleCheckUpdate = async () => {
    setUpdateChecking(true);
    try {
      const info = await checkDesktopUpdate();
      setUpdateInfo(info);
      setUpdateCheckedOnce(true);
      if (!info) {
        showToast('ПК-релізів на GitHub ще немає.');
      } else if (info.isNewer) {
        showToast(`Доступна нова версія v${info.version}!`);
      } else {
        showToast(`У тебе остання версія (v${DESKTOP_APP_VERSION})`);
      }
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Не вдалося перевірити оновлення');
    } finally {
      setUpdateChecking(false);
    }
  };

  useEffect(() => {
    if (!recordingBind) return;
    const onKey = (e: KeyboardEvent) => {
      e.preventDefault();
      e.stopPropagation();
      if (e.code === 'Escape') {
        setRecordingBind(false);
        showToast('Запис клавіші скасовано');
        return;
      }
      const combo = formatKeyEvent(e);
      if (combo) {
        if (!isSafeGlobalHotkey(combo)) {
          showToast('Додай Alt, Ctrl або Shift (або обери F1–F12 / Numpad), щоб не блокувати ввід тексту');
          return;
        }
        setToggleIslandBind(combo);
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [recordingBind, setToggleIslandBind, setRecordingBind, showToast]);

  useEffect(() => {
    const c = canvasRef.current;
    if (!c) return;
    const ctx = c.getContext('2d');
    if (!ctx) return;
    const w = c.width;
    const h = c.height;
    ctx.fillStyle = `hsl(${hsvHue}, 100%, 50%)`;
    ctx.fillRect(0, 0, w, h);
    const gw = ctx.createLinearGradient(0, 0, w, 0);
    gw.addColorStop(0, '#FFFFFF');
    gw.addColorStop(1, 'rgba(255,255,255,0)');
    ctx.fillStyle = gw;
    ctx.fillRect(0, 0, w, h);
    const gb = ctx.createLinearGradient(0, 0, 0, h);
    gb.addColorStop(0, 'rgba(0,0,0,0)');
    gb.addColorStop(1, '#000000');
    ctx.fillStyle = gb;
    ctx.fillRect(0, 0, w, h);
  }, [hsvHue]);

  const pickHsv = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const r = e.currentTarget.getBoundingClientRect();
    const s = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width));
    const v = Math.max(0, Math.min(1, 1 - (e.clientY - r.top) / r.height));
    setHsvPos({ x: s, y: 1 - v });
    const hex = hsvToHex(hsvHue, s, v);
    lastInternalHexRef.current = hex.toLowerCase();
    setHexDraft(hex.toUpperCase());
    if (hsvTarget === 'bg') setBgHex(hex);
    else setAccentHex(hex);
  };

  const applyHexDraft = () => {
    const clean = hexDraft.trim().startsWith('#') ? hexDraft.trim() : `#${hexDraft.trim()}`;
    if (!/^#[0-9a-fA-F]{6}$/.test(clean)) {
      showToast('Формат кольору: #RRGGBB');
      setHexDraft(activeHex.toUpperCase());
      return;
    }
    lastInternalHexRef.current = null;
    if (hsvTarget === 'bg') setBgHex(clean);
    else setAccentHex(clean);
  };

  const handleCopyHex = async () => {
    try {
      await navigator.clipboard.writeText(activeHex.toUpperCase());
      showToast(`Скопійовано ${activeHex.toUpperCase()}`);
    } catch {
      showToast('Не вдалося скопіювати');
    }
  };

  const handleAuthSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setAuthLoading(true);
    try {
      if (authMode === 'login') {
        await signIn(email.trim(), password);
      } else {
        await signUp(username.trim(), email.trim(), password);
      }
      setPassword('');
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Помилка авторизації');
    } finally {
      setAuthLoading(false);
    }
  };

  return (
    <div className="page-inner">
      <section className="hero-row">
        <div>
          <h1 className="page-title">Профіль і налаштування</h1>
          <p className="page-sub">Акаунт і теми спільні з Android, а комбінація острівця — лише для ПК</p>
        </div>
        {confirmReset ? (
          <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
            <button
              className="cta-secondary"
              style={{ borderColor: '#E06C75', color: '#E06C75' }}
              onClick={() => {
                setConfirmReset(false);
                resetAllData();
              }}
            >
              Точно скинути?
            </button>
            <button className="chip" onClick={() => setConfirmReset(false)}>
              Скасувати
            </button>
          </div>
        ) : (
          <button className="cta-secondary" onClick={() => setConfirmReset(true)}>
            Скинути все
          </button>
        )}
      </section>

      {/* BLOCK 1: SHARED ACCOUNT */}
      <section className="surface-card" style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
        {session ? (
          <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: 12 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
              <div
                style={{
                  width: 48,
                  height: 48,
                  borderRadius: '50%',
                  background: 'var(--accent-soft)',
                  color: 'var(--accent)',
                  display: 'grid',
                  placeItems: 'center',
                  fontWeight: 800,
                  fontSize: 18,
                }}
              >
                {session.username.slice(0, 1).toUpperCase()}
              </div>
              <div>
                <div style={{ fontSize: 16, fontWeight: 800 }}>{session.username}</div>
                <div style={{ fontSize: 12.5, color: 'var(--text2)' }}>
                  {session.email} • Синхронізація улюблених, радіо і плейлістів активна
                </div>
              </div>
            </div>
            {confirmSignOut ? (
              <div style={{ display: 'flex', gap: 6, alignItems: 'center' }}>
                <button
                  className="cta-secondary"
                  style={{ borderColor: '#E06C75', color: '#E06C75' }}
                  onClick={() => {
                    setConfirmSignOut(false);
                    signOut();
                  }}
                >
                  Точно вийти?
                </button>
                <button className="chip" onClick={() => setConfirmSignOut(false)}>
                  Скасувати
                </button>
              </div>
            ) : (
              <button className="cta-secondary" onClick={() => setConfirmSignOut(true)}>
                Вийти
              </button>
            )}
          </div>
        ) : (
          <form onSubmit={(e) => void handleAuthSubmit(e)} style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 8 }}>
              <h2 style={{ fontSize: 16.5, fontWeight: 800 }}>
                {authMode === 'login' ? 'Вхід у спільний акаунт з Android' : 'Реєстрація нового акаунту'}
              </h2>
              <div className="chip-row">
                <button type="button" className={`chip ${authMode === 'login' ? 'active' : ''}`} onClick={() => setAuthMode('login')}>
                  Вхід
                </button>
                <button type="button" className={`chip ${authMode === 'register' ? 'active' : ''}`} onClick={() => setAuthMode('register')}>
                  Реєстрація
                </button>
              </div>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', gap: 12 }}>
              {authMode === 'register' && (
                <div className="field-group">
                  <label className="field-label" htmlFor="auth-username">Нікнейм</label>
                  <input
                    id="auth-username"
                    className="inline-input"
                    placeholder="Твій нікнейм"
                    value={username}
                    onChange={(e) => setUsername(e.target.value)}
                    required
                  />
                </div>
              )}
              <div className="field-group">
                <label className="field-label" htmlFor="auth-email">Email</label>
                <input
                  id="auth-email"
                  type="email"
                  className="inline-input"
                  placeholder="name@example.com"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  required
                />
              </div>
              <div className="field-group">
                <label className="field-label" htmlFor="auth-pass">
                  Пароль{authMode === 'register' ? ' (мін. 8 символів)' : ''}
                </label>
                <div style={{ position: 'relative', display: 'flex', alignItems: 'center' }}>
                  <input
                    id="auth-pass"
                    type={showPassword ? 'text' : 'password'}
                    className="inline-input"
                    style={{ paddingRight: 42 }}
                    placeholder="••••••••"
                    minLength={authMode === 'register' ? 8 : undefined}
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    required
                  />
                  <button
                    type="button"
                    className="row-icon-btn"
                    style={{ position: 'absolute', right: 6, width: 30, height: 30 }}
                    onClick={() => setShowPassword((v) => !v)}
                    aria-label={showPassword ? 'Сховати пароль' : 'Показати пароль'}
                  >
                    {showPassword ? <IconEyeOff size={15} /> : <IconEye size={15} />}
                  </button>
                </div>
              </div>
            </div>

            <div>
              <button type="submit" className="cta-primary" style={{ height: 42, minWidth: 132, justifyContent: 'center' }} disabled={authLoading}>
                {authLoading ? 'Зачекайте...' : authMode === 'login' ? 'Увійти' : 'Створити акаунт'}
              </button>
            </div>
          </form>
        )}
      </section>

      {/* BLOCK 1B: USER STATS (WHEN AUTHENTICATED) */}
      {session && (
        <section className="surface-card" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: 10 }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
              <IconBarChart size={18} style={{ color: 'var(--accent)' }} />
              <h2 style={{ fontSize: 17, fontWeight: 800 }}>Статистика активності</h2>
            </div>
            <div className="chip-row">
              {(
                [
                  ['week', 'Тиждень'],
                  ['month', 'Місяць'],
                  ['all', 'Весь час'],
                ] as const
              ).map(([k, lbl]) => (
                <button key={k} className={`chip ${statsPeriod === k ? 'active' : ''}`} onClick={() => setStatsPeriod(k)}>
                  {lbl}
                </button>
              ))}
            </div>
          </div>

          {statsLoading && !stats ? (
            <div style={{ display: 'flex', alignItems: 'center', gap: 8, color: 'var(--text2)', fontSize: 13 }}>
              <span className="spinner" />
              <span>Завантажуємо статистику...</span>
            </div>
          ) : stats ? (
            <>
              <div className="stat-grid">
                <div className="stat-card" style={{ cursor: 'default' }}>
                  <span className="stat-num tabular">{stats.totalSavedItemsCount}</span>
                  <span className="stat-lbl">Збережено всього</span>
                </div>
                <div className="stat-card" style={{ cursor: 'default' }}>
                  <span className="stat-num tabular">{stats.favoritesAddedCount}</span>
                  <span className="stat-lbl">Улюблені треки</span>
                </div>
                <div className="stat-card" style={{ cursor: 'default' }}>
                  <span className="stat-num tabular">{stats.playlistsCreatedCount}</span>
                  <span className="stat-lbl">Плейлісти</span>
                </div>
                <div className="stat-card" style={{ cursor: 'default' }}>
                  <span className="stat-num tabular">{stats.radioFavoritesAddedCount}</span>
                  <span className="stat-lbl">Радіостанції</span>
                </div>
              </div>
              {stats.topArtists.length > 0 && (
                <div style={{ fontSize: 12.5, color: 'var(--text2)' }}>
                  <strong style={{ color: 'var(--text)' }}>Топ виконавці: </strong>
                  {stats.topArtists.map((a) => `${a.artist} (${a.trackCount})`).join(' • ')}
                </div>
              )}
            </>
          ) : (
            <div style={{ fontSize: 13, color: 'var(--text2)' }}>Немає даних для відображення.</div>
          )}
        </section>
      )}

      {/* BLOCK 2: THEMES (SYNCED WITH ANDROID TOKENS) */}
      <section className="surface-card" style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(300px, 1fr))', gap: 18 }}>
        <div style={{ display: 'flex', flexDirection: 'column', gap: 14 }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <h2 style={{ fontSize: 17, fontWeight: 800 }}>Кольори теми (Android)</h2>
            <button className="chip" onClick={resetTheme}>Скинути</button>
          </div>
          <div>
            <div className="field-label" style={{ marginBottom: 8 }}>Фон</div>
            <div className="swatches-grid">
              {BACKGROUND_PRESETS.map((p) => (
                <button
                  key={p.hex}
                  className={`swatch-pill ${bgHex.toLowerCase() === p.hex.toLowerCase() ? 'active' : ''}`}
                  onClick={() => setBgHex(p.hex)}
                >
                  <span className="swatch-dot" style={{ background: p.hex }} />
                  {p.label}
                </button>
              ))}
            </div>
          </div>
          <div>
            <div className="field-label" style={{ marginBottom: 8 }}>Акцент</div>
            <div className="swatches-grid">
              {ACCENT_PRESETS.map((p) => (
                <button
                  key={p.hex}
                  className={`swatch-pill ${accentHex.toLowerCase() === p.hex.toLowerCase() ? 'active' : ''}`}
                  onClick={() => setAccentHex(p.hex)}
                >
                  <span className="swatch-dot" style={{ background: p.hex }} />
                  {p.label}
                </button>
              ))}
            </div>
          </div>
          <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 10 }}>
            <span className="field-label">Сяйво від обкладинки</span>
            <div className="chip-row">
              {(
                [
                  ['off', 'Вимк'],
                  ['soft', "М'який"],
                  ['rich', 'Насичений'],
                ] as const
              ).map(([k, lbl]) => (
                <button key={k} className={`chip ${ambientLevel === k ? 'active' : ''}`} onClick={() => setAmbientLevel(k)}>
                  {lbl}
                </button>
              ))}
            </div>
          </div>
        </div>

        <div style={{ display: 'flex', flexDirection: 'column', gap: 10, background: 'var(--surface)', padding: 14, borderRadius: 15, border: '1px solid var(--divider)' }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            <div style={{ fontSize: 13.5, fontWeight: 700 }}>HSV-палітра: {hsvTarget === 'bg' ? 'Фон' : 'Акцент'}</div>
            <div className="chip-row">
              <button className={`chip ${hsvTarget === 'bg' ? 'active' : ''}`} onClick={() => setHsvTarget('bg')}>Фон</button>
              <button className={`chip ${hsvTarget === 'accent' ? 'active' : ''}`} onClick={() => setHsvTarget('accent')}>Акцент</button>
            </div>
          </div>
          <div className="hsv-box">
            <canvas
              ref={canvasRef}
              width={400}
              height={158}
              onPointerDown={(e) => {
                e.currentTarget.setPointerCapture(e.pointerId);
                pickHsv(e);
              }}
              onPointerMove={(e) => {
                if (e.buttons === 1) pickHsv(e);
              }}
            />
            <span className="hsv-cursor" style={{ left: `${hsvPos.x * 100}%`, top: `${hsvPos.y * 100}%` }} />
          </div>
          <input
            type="range"
            className="hsv-hue"
            min={0}
            max={360}
            value={hsvHue}
            onChange={(e) => {
              const h = Number(e.target.value);
              setHsvHue(h);
              const hex = hsvToHex(h, hsvPos.x, 1 - hsvPos.y);
              lastInternalHexRef.current = hex.toLowerCase();
              setHexDraft(hex.toUpperCase());
              if (hsvTarget === 'bg') setBgHex(hex);
              else setAccentHex(hex);
            }}
            aria-label="Відтінок кольору"
          />
          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            <input
              className="actions-create-input tabular"
              style={{ fontFamily: 'var(--font-mono)', height: 32, maxWidth: 120 }}
              value={hexDraft}
              onChange={(e) => setHexDraft(e.target.value)}
              onBlur={applyHexDraft}
              onKeyDown={(e) => {
                if (e.key === 'Enter') applyHexDraft();
              }}
              aria-label="HEX код кольору"
            />
            <button type="button" className="chip" onClick={applyHexDraft}>
              Застосувати
            </button>
            <button type="button" className="chip" onClick={() => void handleCopyHex()} title="Копіювати HEX">
              <IconCopy size={12} />
              <span>Копіювати</span>
            </button>
          </div>
        </div>
      </section>

      {/* BLOCK 3: PC-ONLY ISLAND TOGGLE HOTKEY */}
      <section className="surface-card" id="pcSettingsSection" style={{ display: 'flex', flexDirection: 'column', gap: 14, borderColor: 'color-mix(in srgb, var(--accent) 34%, var(--border))' }}>
        <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'flex-start', gap: 12 }}>
          <div>
            <span className="pc-only-banner">ЛИШЕ ДЛЯ ПК • НА ANDROID НЕ ВІДОБРАЖАЄТЬСЯ</span>
            <h2 style={{ fontSize: 19, fontWeight: 800, marginTop: 8 }}>Плаваючий острівець</h2>
            <p className="page-sub" style={{ marginTop: 4 }}>
              <span className={`status-dot ${nativeHostActive && hotkeyRegistered ? '' : nativeHostActive ? 'err' : 'pending'}`} />
              <span>
                {nativeHostActive && hotkeyRegistered
                  ? `Системний острівець активний • комбінація ${prettyBind(toggleIslandBind)}`
                  : nativeHostActive && !hotkeyRegistered
                    ? `Комбінація ${prettyBind(toggleIslandBind)} зайнята іншою програмою — вибери іншу`
                    : 'Вбудований острівець (запустіть через ярлик для роботи поверх усіх вікон)'}
              </span>
            </p>
          </div>
          <button className="cta-primary" onClick={toggleIsland}>
            {islandVisible ? <IconEyeOff size={15} /> : <IconEye size={15} />}
            <span>{islandVisible ? 'Сховати острівець' : 'Показати острівець'}</span>
          </button>
        </div>

        <div className="bind-row">
          <div>
            <div style={{ fontSize: 13.5, fontWeight: 700 }}>Комбінація клавіш (показати / сховати)</div>
            <div style={{ fontSize: 12, color: 'var(--text2)' }}>Працює глобально поверх будь-якого вікна, навіть коли плеєр закритий. Острівець можна перетягувати мишею.</div>
          </div>
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
            <button
              className={`bind-btn ${recordingBind ? 'recording' : ''}`}
              onClick={() => setRecordingBind(!recordingBind)}
            >
              {recordingBind ? 'Натисни клавішу... (Esc)' : prettyBind(toggleIslandBind)}
            </button>
            <button className="chip" onClick={resetToggleIslandBind}>
              Скинути
            </button>
            {nativeHostActive && (
              <button
                className="chip"
                onClick={() => {
                  void resetIslandPositionOnHost();
                  showToast('Позицію острівця скинуто на верхній центр');
                }}
              >
                Позиція по центру
              </button>
            )}
          </div>
        </div>

        <div style={{ fontSize: 12, color: 'var(--text2)', lineHeight: 1.5, padding: '2px 2px 0' }}>
          <strong style={{ color: 'var(--text)' }}>Швидкі клавіші:</strong>{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>Space</code> пауза •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>←/→</code> ±5с •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>Alt+←/→</code> трек •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>Ctrl+↑/↓</code> або колесо миші на острівці — гучність •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>M</code> звук •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>Ctrl+K</code> пошук •{' '}
          <code style={{ fontFamily: 'var(--font-mono)' }}>F</code> 3D-сцена
        </div>

        {localLauncher && (
          <div className="bind-row">
            <div>
              <div style={{ fontSize: 13.5, fontWeight: 700 }}>Автозапуск острівця з Windows</div>
              <div style={{ fontSize: 12, color: 'var(--text2)' }}>Запускає лише легкий фон острівця (~40 МБ) без відкриття вікна плеєра.</div>
            </div>
            <button
              type="button"
              className={`toggle-pill ${startupEnabled ? 'on' : ''}`}
              disabled={startupBusy}
              onClick={() => void toggleStartup()}
            >
              <span className="toggle-dot" />
              <span>{startupEnabled ? 'Увімкнено' : 'Вимкнено'}</span>
            </button>
          </div>
        )}
      </section>

      {/* BLOCK 4: GITHUB RELEASES UPDATES */}
      <section className="surface-card" style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
        <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'space-between', alignItems: 'center', gap: 12 }}>
          <div>
            <h2 style={{ fontSize: 17, fontWeight: 800 }}>Оновлення ПК-версії (GitHub Releases)</h2>
            <p style={{ fontSize: 12.5, color: 'var(--text2)', marginTop: 2 }}>
              Поточна версія: <span className="tabular" style={{ fontFamily: 'var(--font-mono)', color: 'var(--text)' }}>v{DESKTOP_APP_VERSION}</span>
              {' • '}Оновлення шукаються за тегом <code style={{ fontFamily: 'var(--font-mono)' }}>pc-v*</code> (не заважають Android APK)
            </p>
          </div>
          <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap' }}>
            <a
              href={GITHUB_RELEASES_URL}
              target="_blank"
              rel="noopener noreferrer"
              className="cta-secondary"
              style={{ height: 36, fontSize: 12.5, textDecoration: 'none' }}
            >
              <IconExternalLink size={14} />
              <span>Сторінка релізів</span>
            </a>
            <button
              className="cta-primary"
              style={{ height: 36, fontSize: 12.5, minWidth: 185, justifyContent: 'center' }}
              disabled={updateChecking}
              onClick={() => void handleCheckUpdate()}
            >
              {updateChecking ? <span className="spinner" /> : <IconRefresh size={14} />}
              <span>{updateChecking ? 'Перевірка...' : 'Перевірити оновлення'}</span>
            </button>
          </div>
        </div>

        {updateInfo && (
          <div
            style={{
              background: 'var(--surface)',
              border: `1px solid ${updateInfo.isNewer ? 'var(--accent)' : 'var(--divider)'}`,
              borderRadius: 14,
              padding: 14,
              display: 'flex',
              flexWrap: 'wrap',
              justifyContent: 'space-between',
              alignItems: 'center',
              gap: 12,
            }}
          >
            <div style={{ flex: 1, minWidth: 220 }}>
              <div style={{ fontSize: 14, fontWeight: 700, color: updateInfo.isNewer ? 'var(--accent)' : 'var(--text)' }}>
                {updateInfo.isNewer
                  ? `Доступне оновлення: v${updateInfo.version}`
                  : `Встановлено актуальну версію: v${updateInfo.version}`}
              </div>
              <div style={{ fontSize: 12, color: 'var(--text2)', marginTop: 3 }}>
                Файл: {updateInfo.installerName}
                {updateInfo.sizeBytes ? ` • ${formatBytesMb(updateInfo.sizeBytes)}` : ''}
              </div>
            </div>
            <a
              href={updateInfo.installerUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="cta-primary"
              style={{ height: 36, fontSize: 12.5, textDecoration: 'none' }}
            >
              <IconDownload size={14} />
              <span>Завантажити інсталятор</span>
            </a>
          </div>
        )}

        {updateCheckedOnce && !updateInfo && (
          <div style={{ fontSize: 12.5, color: 'var(--text2)' }}>
            Поки немає опублікованих релізів із тегом <code style={{ fontFamily: 'var(--font-mono)' }}>pc-v*</code>.
          </div>
        )}
      </section>
    </div>
  );
};
