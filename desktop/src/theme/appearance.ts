import { isLocalLauncherRuntime } from '../bridge/tauriBridge';
import type { AmbientLevel, TrackSource } from '../types/music';
import { getTrackSourceLabel } from '../utils/format';

export interface ColorSwatch {
  label: string;
  hex: string;
}

export const LIGHT_MODE_LUMINANCE_THRESHOLD = 0.183;

export const DEFAULT_BACKGROUND_HEX = '#111216';
export const DEFAULT_ACCENT_HEX = '#E5955D';

export const BACKGROUND_PRESETS: ColorSwatch[] = [
  { label: 'Графіт', hex: '#111216' },
  { label: 'Глибокий', hex: '#090A0D' },
  { label: 'Бежевий', hex: '#EFE6D8' },
  { label: 'Кава', hex: '#1C1714' },
  { label: 'Океан', hex: '#0F1722' },
  { label: 'Ліс', hex: '#111B16' },
];

export const ACCENT_PRESETS: ColorSwatch[] = [
  { label: 'Бурштин', hex: '#E5955D' },
  { label: 'Карамель', hex: '#B07244' },
  { label: 'Смарагд', hex: '#4CA88B' },
  { label: 'Кобальт', hex: '#5B8DEF' },
  { label: 'Рубін', hex: '#D9626B' },
  { label: 'Лаванда', hex: '#9B7DF2' },
];

interface Rgb {
  r: number;
  g: number;
  b: number;
}

export function hexToRgb(hex: string): Rgb {
  const clean = hex.replace('#', '');
  const full = clean.length === 3 ? clean.split('').map((c) => c + c).join('') : clean.padEnd(6, '0');
  return {
    r: parseInt(full.slice(0, 2), 16) || 0,
    g: parseInt(full.slice(2, 4), 16) || 0,
    b: parseInt(full.slice(4, 6), 16) || 0,
  };
}

export function rgbToHex({ r, g, b }: Rgb): string {
  const f = (v: number) => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0');
  return `#${f(r)}${f(g)}${f(b)}`;
}

export function hsvToHex(h: number, s: number, v: number): string {
  const c = v * s;
  const x = c * (1 - Math.abs(((h / 60) % 2) - 1));
  const m = v - c;
  let r = 0;
  let g = 0;
  let b = 0;
  if (h < 60) {
    r = c;
    g = x;
  } else if (h < 120) {
    r = x;
    g = c;
  } else if (h < 180) {
    g = c;
    b = x;
  } else if (h < 240) {
    g = x;
    b = c;
  } else if (h < 300) {
    r = x;
    b = c;
  } else {
    r = c;
    b = x;
  }
  return rgbToHex({ r: (r + m) * 255, g: (g + m) * 255, b: (b + m) * 255 });
}

export function hexToHsv(hex: string): { h: number; s: number; v: number } {
  const { r: r255, g: g255, b: b255 } = hexToRgb(hex);
  const r = r255 / 255;
  const g = g255 / 255;
  const b = b255 / 255;
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const d = max - min;
  let h = 0;
  if (d > 0.0001) {
    if (max === r) h = ((g - b) / d + (g < b ? 6 : 0)) * 60;
    else if (max === g) h = ((b - r) / d + 2) * 60;
    else h = ((r - g) / d + 4) * 60;
  }
  const s = max <= 0.0001 ? 0 : d / max;
  const v = max;
  return { h: Math.round(h) % 360, s, v };
}

export function lerpColor(aHex: string, bHex: string, t: number): string {
  const a = hexToRgb(aHex);
  const b = hexToRgb(bHex);
  return rgbToHex({
    r: a.r + (b.r - a.r) * t,
    g: a.g + (b.g - a.g) * t,
    b: a.b + (b.b - a.b) * t,
  });
}

export function luminance(hex: string): number {
  const { r, g, b } = hexToRgb(hex);
  const lin = (c: number) => {
    const s = c / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

export function contrastRatio(a: string, b: string): number {
  const la = luminance(a) + 0.05;
  const lb = luminance(b) + 0.05;
  return la > lb ? la / lb : lb / la;
}

export function deriveSurfaceColors(bg: string): { surface: string; card: string; elevated: string; isLight: boolean } {
  const lum = luminance(bg);
  const isLight = lum > LIGHT_MODE_LUMINANCE_THRESHOLD;
  if (isLight) {
    return {
      surface: lerpColor(bg, '#1B1917', 0.04),
      card: lerpColor(bg, '#FFFFFF', 0.56),
      elevated: lerpColor(bg, '#FFFFFF', 0.8),
      isLight,
    };
  }
  if (lum <= 0.08) {
    return {
      surface: lerpColor(bg, '#F3EFE6', 0.036),
      card: lerpColor(bg, '#F3EFE6', 0.068),
      elevated: lerpColor(bg, '#F3EFE6', 0.115),
      isLight,
    };
  }
  return {
    surface: lerpColor(bg, '#111216', 0.16),
    card: lerpColor(bg, '#111216', 0.24),
    elevated: lerpColor(bg, '#111216', 0.32),
    isLight,
  };
}

export function ensureContrast(raw: string, surfaces: string[], minRatio: number, isLight: boolean): string {
  const ok = (c: string) => surfaces.every((s) => contrastRatio(c, s) >= minRatio);
  if (ok(raw)) return raw;
  const target = isLight ? '#141210' : '#FAF7F2';
  for (let t = 0.18; t <= 0.94; t += 0.12) {
    const candidate = lerpColor(raw, target, t);
    if (ok(candidate)) return candidate;
  }
  return target;
}

export function artworkPaletteForSeed(seed: string, source?: TrackSource): [string, string, string] {
  let hash = 0;
  for (let i = 0; i < seed.length; i++) {
    hash = (hash * 31 + seed.charCodeAt(i)) >>> 0;
  }
  const palettes: [string, string, string][] = [
    ['#F59B3A', '#23473C', '#D64F33'],
    ['#D95B38', '#4A1F42', '#E5955D'],
    ['#4CA88B', '#183C47', '#6AA6A0'],
    ['#3D7EAA', '#16243D', '#5B8DEF'],
    ['#8B66E8', '#33205E', '#D96295'],
    ['#C98A46', '#3A2319', '#E5955D'],
    ['#C43C54', '#261529', '#E5955D'],
  ];
  if (source === 'radio') return palettes[3];
  return palettes[hash % palettes.length];
}

const extractedPaletteCache = new Map<string, [string, string, string]>();

function loadImageForCanvas(url: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.decoding = 'async';
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error('image load failed'));
    img.src = url;
  });
}

function extractPaletteFromImageElement(img: HTMLImageElement): [string, string, string] | null {
  const size = 24;
  const canvas = document.createElement('canvas');
  canvas.width = size;
  canvas.height = size;
  const ctx = canvas.getContext('2d', { willReadFrequently: true });
  if (!ctx) return null;
  ctx.drawImage(img, 0, 0, size, size);
  let data: Uint8ClampedArray;
  try {
    data = ctx.getImageData(0, 0, size, size).data;
  } catch {
    return null;
  }

  const bins = new Array(36).fill(0);
  const rSum = new Array(36).fill(0);
  const gSum = new Array(36).fill(0);
  const bSum = new Array(36).fill(0);

  for (let i = 0; i < data.length; i += 4) {
    const a = data[i + 3];
    if (a < 200) continue;
    const r = data[i] / 255;
    const g = data[i + 1] / 255;
    const b = data[i + 2] / 255;
    const max = Math.max(r, g, b);
    const min = Math.min(r, g, b);
    const d = max - min;
    const sat = max > 0.01 ? d / max : 0;
    const luma = 0.299 * r + 0.587 * g + 0.114 * b;
    if (sat < 0.16 || luma < 0.12 || luma > 0.9) continue;
    let h = 0;
    if (d > 0.001) {
      if (max === r) h = ((g - b) / d + (g < b ? 6 : 0)) * 60;
      else if (max === g) h = ((b - r) / d + 2) * 60;
      else h = ((r - g) / d + 4) * 60;
    }
    const idx = Math.max(0, Math.min(35, Math.floor(h / 10)));
    const weight = sat * (1 - Math.abs(luma - 0.5) * 0.8);
    bins[idx] += weight;
    rSum[idx] += data[i] * weight;
    gSum[idx] += data[i + 1] * weight;
    bSum[idx] += data[i + 2] * weight;
  }

  const ranked = bins
    .map((score, idx) => ({ idx, score }))
    .filter((x) => x.score > 0.05)
    .sort((a, b) => b.score - a.score);

  if (!ranked.length) return null;

  const toColor = (idx: number): string => {
    const w = bins[idx];
    return rgbToHex({ r: rSum[idx] / w, g: gSum[idx] / w, b: bSum[idx] / w });
  };

  const c1 = toColor(ranked[0].idx);
  const distinct2 = ranked.find((x) => {
    const diff = Math.abs(x.idx - ranked[0].idx);
    return Math.min(diff, 36 - diff) >= 4;
  });
  const distinct3 = ranked.find((x) => {
    const d1 = Math.abs(x.idx - ranked[0].idx);
    const d2 = distinct2 ? Math.abs(x.idx - distinct2.idx) : 18;
    return Math.min(d1, 36 - d1) >= 4 && Math.min(d2, 36 - d2) >= 4;
  });

  const c2 = distinct2 ? toColor(distinct2.idx) : lerpColor(c1, '#1A2433', 0.58);
  const c3 = distinct3 ? toColor(distinct3.idx) : lerpColor(c1, '#E5955D', 0.35);
  return [c1, c2, c3];
}

export async function extractColorsFromArtwork(
  artworkUrl: string | null | undefined,
  fallbackSeed: string,
  source?: TrackSource,
): Promise<[string, string, string]> {
  if (!artworkUrl) {
    return artworkPaletteForSeed(fallbackSeed, source);
  }
  const cached = extractedPaletteCache.get(artworkUrl);
  if (cached) return cached;

  const isLocalLauncher = isLocalLauncherRuntime();

  const preferProxyFirst =
    isLocalLauncher && /^https?:\/\/([^/]*\.)?(sndcdn\.com|soundcloud\.com|audiusindex\.org)\//i.test(artworkUrl);
  const candidates = preferProxyFirst
    ? [`/local-proxy/stream?url=${encodeURIComponent(artworkUrl)}`]
    : isLocalLauncher && /^https?:\/\//i.test(artworkUrl)
      ? [artworkUrl, `/local-proxy/stream?url=${encodeURIComponent(artworkUrl)}`]
      : [artworkUrl];

  for (const url of candidates) {
    try {
      const img = await loadImageForCanvas(url);
      const palette = extractPaletteFromImageElement(img);
      if (palette) {
        if (extractedPaletteCache.size > 60) extractedPaletteCache.clear();
        extractedPaletteCache.set(artworkUrl, palette);
        return palette;
      }
    } catch {
      // try next candidate
    }
  }

  const fallback = artworkPaletteForSeed(fallbackSeed, source);
  extractedPaletteCache.set(artworkUrl, fallback);
  return fallback;
}

export function makeFallbackCover(title: string, source: TrackSource = 'local'): string {
  const [c1, c2, c3] = artworkPaletteForSeed(title || 'track', source);
  const label = getTrackSourceLabel(source, 'short');
  const svg = `<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 320 320'>
    <defs>
      <linearGradient id='g' x1='0' y1='0' x2='1' y2='1'>
        <stop offset='0%' stop-color='${c1}'/>
        <stop offset='100%' stop-color='${c2}'/>
      </linearGradient>
      <radialGradient id='glow' cx='50%' cy='35%' r='60%'>
        <stop offset='0%' stop-color='${c3}' stop-opacity='0.52'/>
        <stop offset='100%' stop-color='${c3}' stop-opacity='0'/>
      </radialGradient>
    </defs>
    <rect width='320' height='320' fill='url(#g)'/>
    <rect width='320' height='320' fill='url(#glow)'/>
    <circle cx='160' cy='148' r='64' fill='none' stroke='#FAF7F2' stroke-opacity='0.34' stroke-width='3'/>
    <circle cx='160' cy='148' r='36' fill='#141210' fill-opacity='0.48' stroke='#FAF7F2' stroke-opacity='0.55' stroke-width='2.5'/>
    <text x='160' y='262' text-anchor='middle' font-family='sans-serif' font-weight='800' font-size='28' fill='#FAF7F2' letter-spacing='4'>${label}</text>
  </svg>`;
  return 'data:image/svg+xml;utf8,' + encodeURIComponent(svg);
}

export function applyThemeToDocument(params: {
  bgHex: string;
  accentHex: string;
  ambientLevel: AmbientLevel;
  artColors: [string, string, string];
  isStage?: boolean;
}) {
  const { bgHex, accentHex, ambientLevel, artColors, isStage = false } = params;
  const root = document.documentElement;
  const { surface, card, elevated, isLight } = deriveSurfaceColors(bgHex);
  const accent = ensureContrast(accentHex, [bgHex, card, elevated], 3.2, isLight);
  const onAccent = contrastRatio('#141210', accent) >= contrastRatio('#FAF7F2', accent) ? '#141210' : '#FAF7F2';
  const textPrimary = isLight ? '#1B1917' : '#F3EFE6';
  const textSecondary = isLight ? '#5B544C' : '#A6A39B';
  const textMuted = isLight ? '#827A6F' : '#76736C';
  const glowAlpha = ambientLevel === 'off' ? 0 : ambientLevel === 'rich' ? 0.44 : 0.25;

  root.style.setProperty('--bg', bgHex);
  root.style.setProperty('--surface', surface);
  root.style.setProperty('--card', card);
  root.style.setProperty('--elevated', elevated);
  root.style.setProperty('--text', textPrimary);
  root.style.setProperty('--text2', textSecondary);
  root.style.setProperty('--muted', textMuted);
  root.style.setProperty('--accent', accent);
  root.style.setProperty('--accent-soft', `color-mix(in srgb, ${accent} 18%, transparent)`);
  root.style.setProperty('--on-accent', onAccent);
  root.style.setProperty('--cta-bg', textPrimary);
  root.style.setProperty('--cta-fg', isLight ? '#FAF7F2' : '#141210');
  root.style.setProperty('--border', isLight ? 'rgba(27,25,23,0.14)' : 'rgba(243,239,230,0.13)');
  root.style.setProperty('--border-strong', isLight ? 'rgba(27,25,23,0.24)' : 'rgba(243,239,230,0.24)');
  root.style.setProperty('--divider', isLight ? 'rgba(27,25,23,0.08)' : 'rgba(243,239,230,0.08)');
  root.style.setProperty('--pill-bg', isLight ? 'rgba(250,245,238,0.78)' : 'rgba(24,26,34,0.74)');
  root.style.setProperty('--pill-inner', isLight ? 'rgba(255,255,255,0.72)' : 'rgba(13,14,19,0.70)');
  root.style.setProperty('--pill-border', isLight ? 'rgba(27,25,23,0.15)' : 'rgba(243,239,230,0.18)');
  root.style.setProperty('--pill-text', textPrimary);
  root.style.setProperty('--pill-text2', textSecondary);
  root.style.setProperty('--art-c1', artColors[0]);
  root.style.setProperty('--art-c2', artColors[1]);
  root.style.setProperty('--art-c3', artColors[2]);
  root.style.setProperty('--art-glow-alpha', String(glowAlpha));

  document.body.classList.toggle('stage-view', isStage);
}
