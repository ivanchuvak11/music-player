import type { TrackSource } from '../types/music';

export function getTrackSourceLabel(source: TrackSource, mode: 'full' | 'badge' | 'short' = 'full'): string {
  if (mode === 'short') {
    if (source === 'radio') return 'LIVE';
    if (source === 'youtube') return 'YT';
    if (source === 'soundcloud') return 'SC';
    if (source === 'audius') return 'AU';
    if (source === 'jamendo') return 'JM';
    return 'MP';
  }
  if (mode === 'badge') {
    if (source === 'radio') return 'LIVE';
    if (source === 'local') return 'Файл';
  }
  if (source === 'youtube') return 'YouTube';
  if (source === 'soundcloud') return 'SoundCloud';
  if (source === 'audius') return 'Audius';
  if (source === 'jamendo') return 'Jamendo';
  if (source === 'radio') return 'Радіо';
  return 'Офлайн';
}

export function formatTime(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return '00:00';
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

export function formatDurationMs(ms: number, isLive = false): string {
  if (isLive) return 'LIVE';
  if (!ms || ms <= 0) return '--:--';
  return formatTime(ms / 1000);
}

export function greetingText(): string {
  const h = new Date().getHours();
  if (h < 6) return 'Доброї ночі';
  if (h < 12) return 'Доброго ранку';
  if (h < 18) return 'Доброго дня';
  return 'Добрий вечір';
}

export function clockParts(): { date: string; time: string } {
  const d = new Date();
  const days = ['НД', 'ПН', 'ВТ', 'СР', 'ЧТ', 'ПТ', 'СБ'];
  const months = [
    'СІЧНЯ',
    'ЛЮТОГО',
    'БЕРЕЗНЯ',
    'КВІТНЯ',
    'ТРАВНЯ',
    'ЧЕРВНЯ',
    'ЛИПНЯ',
    'СЕРПНЯ',
    'ВЕРЕСНЯ',
    'ЖОВТНЯ',
    'ЛИСТОПАДА',
    'ГРУДНЯ',
  ];
  return {
    date: `${days[d.getDay()]}, ${d.getDate()} ${months[d.getMonth()]}`,
    time: `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`,
  };
}

export function formatKeyEvent(e: KeyboardEvent): string | null {
  const mods: string[] = [];
  if (e.ctrlKey) mods.push('Ctrl');
  if (e.altKey) mods.push('Alt');
  if (e.shiftKey) mods.push('Shift');
  const code = e.code;
  if (['ControlLeft', 'ControlRight', 'AltLeft', 'AltRight', 'ShiftLeft', 'ShiftRight', 'MetaLeft', 'MetaRight'].includes(code)) {
    return null;
  }
  let keyLabel = code;
  if (code.startsWith('Key')) keyLabel = code.slice(3);
  else if (code.startsWith('Digit')) keyLabel = code.slice(5);
  else if (code === 'Backquote') keyLabel = '`';
  else if (code === 'Space') keyLabel = 'Space';
  else if (code === 'Minus') keyLabel = '-';
  else if (code === 'Equal') keyLabel = '=';
  return [...mods, keyLabel].join('+');
}

export function matchesBind(e: KeyboardEvent, bindStr: string): boolean {
  if (!bindStr || bindStr.startsWith('Mouse')) return false;
  const ev = formatKeyEvent(e);
  if (!ev) return false;
  return ev.toLowerCase() === bindStr.toLowerCase();
}

export function isSafeGlobalHotkey(combo: string): boolean {
  const trimmed = (combo || '').trim();
  if (!trimmed) return false;
  const parts = trimmed.split('+').map((p) => p.trim()).filter(Boolean);
  if (parts.length >= 2) {
    return parts.slice(0, -1).some((m) => /^(ctrl|control|alt|shift|win|meta)$/i.test(m));
  }
  const key = parts[0];
  return (
    /^F([1-9]|1\d|2[0-4])$/i.test(key) ||
    /^(Pause|ScrollLock|Insert|Home|End|PageUp|PageDown)$/i.test(key) ||
    /^Numpad/i.test(key)
  );
}

export function prettyBind(str: string): string {
  return (str || '—')
    .replace('ArrowRight', '→')
    .replace('ArrowLeft', '←')
    .replace('ArrowUp', '↑')
    .replace('ArrowDown', '↓');
}
