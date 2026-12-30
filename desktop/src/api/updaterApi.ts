import packageJson from '../../package.json' with { type: 'json' };
import { isTauriRuntime } from '../bridge/tauriBridge.ts';
import { bundledDesktopNotes, parseDesktopReleaseNotes } from './desktopReleaseNotes.ts';

export const DESKTOP_APP_VERSION = packageJson.version;
export const GITHUB_REPO = 'ivanchuvak11/music-player';
export const GITHUB_RELEASES_URL = `https://github.com/${GITHUB_REPO}/releases`;

export interface DesktopReleaseInfo {
  tagName: string;
  version: string;
  notes: readonly string[];
  installerUrl: string;
  installerName: string;
  sizeBytes: number;
  releasePageUrl: string;
  digest: string;
  isNewer: boolean;
}
interface GitHubAsset {
  name?: string;
  browser_download_url?: string;
  size?: number;
  digest?: string;
  state?: string;
}
interface GitHubRelease {
  tag_name?: string;
  draft?: boolean;
  prerelease?: boolean;
  body?: string;
  assets?: GitHubAsset[];
}

function parts(version: string): number[] | null {
  if (!/^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$/.test(version)) return null;
  const values = version.split('.').map(Number);
  return values.every(Number.isSafeInteger) ? values : null;
}

export function compareVersions(a: string, b: string): number {
  const left = parts(a);
  const right = parts(b);
  if (!left || !right) throw new Error('Некоректний номер версії');
  for (let i = 0; i < 3; i++) {
    if (left[i] !== right[i]) return left[i] > right[i] ? 1 : -1;
  }
  return 0;
}

export function selectDesktopRelease(releases: unknown, currentVersion: string): DesktopReleaseInfo | null {
  if (!Array.isArray(releases) || !parts(currentVersion)) throw new Error('Некоректні дані оновлення');
  const candidates: DesktopReleaseInfo[] = [];
  for (const r of releases as GitHubRelease[]) {
    if (!r || r.draft || r.prerelease || typeof r.tag_name !== 'string' || !r.tag_name.startsWith('pc-v')) continue;
    const version = r.tag_name.slice(4);
    if (!parts(version)) continue;
    const name = `Music.Player.PC_${version}_x64-setup.exe`;
    const url = `${GITHUB_RELEASES_URL}/download/${r.tag_name}/${name}`;
    const installer = (Array.isArray(r.assets) ? r.assets : []).find(a =>
      a?.name === name && a.browser_download_url === url && a.state === 'uploaded' &&
      Number.isSafeInteger(a.size) && a.size! > 0 && a.size! <= 64 * 1024 * 1024 &&
      typeof a.digest === 'string' && /^sha256:[a-f0-9]{64}$/.test(a.digest)
    );
    if (!installer) continue;
    candidates.push({
      tagName: r.tag_name, version, notes: parseDesktopReleaseNotes(r.body),
      installerUrl: url, installerName: name, sizeBytes: installer.size!,
      releasePageUrl: `${GITHUB_RELEASES_URL}/tag/${r.tag_name}`,
      digest: installer.digest!, isNewer: compareVersions(version, currentVersion) > 0,
    });
  }
  return candidates.sort((a, b) => compareVersions(b.version, a.version))[0] ?? null;
}

export async function getCurrentDesktopVersion(): Promise<string> {
  if (isTauriRuntime()) {
    const { getVersion } = await import('@tauri-apps/api/app');
    const version = await getVersion();
    if (!parts(version)) throw new Error('Не вдалося визначити встановлену версію');
    return version;
  }
  return DESKTOP_APP_VERSION;
}

export interface DesktopUpdateDetails {
  latest: DesktopReleaseInfo | null;
  currentNotes: readonly string[];
}

export function selectDesktopUpdateDetails(releases: unknown, currentVersion: string): DesktopUpdateDetails {
  const latest = selectDesktopRelease(releases, currentVersion);
  // Only the exact installed PC tag may supply current-version notes. A future
  // version's notes must never be shown as already installed.
  const installed = (releases as GitHubRelease[]).find(r =>
    r && r.tag_name === 'pc-v' + currentVersion && !r.draft && !r.prerelease
  );
  const remote = parseDesktopReleaseNotes(installed?.body);
  return { latest, currentNotes: remote.length ? remote : bundledDesktopNotes(currentVersion) };
}

export async function checkDesktopUpdateDetails(currentVersion?: string): Promise<DesktopUpdateDetails> {
  const current = currentVersion ?? await getCurrentDesktopVersion();
  const res = await fetch('https://api.github.com/repos/' + GITHUB_REPO + '/releases?per_page=40', {
    headers: { Accept: 'application/vnd.github+json' },
    signal: AbortSignal.timeout(12000), cache: 'no-store',
  });
  if (!res.ok) throw new Error('GitHub API HTTP ' + res.status);
  return selectDesktopUpdateDetails(await res.json(), current);
}

export async function checkDesktopUpdate(currentVersion?: string): Promise<DesktopReleaseInfo | null> {
  return (await checkDesktopUpdateDetails(currentVersion)).latest;
}

export async function installDesktopUpdate(info: DesktopReleaseInfo): Promise<void> {
  if (!info.isNewer) throw new Error('Оновлення не потрібне');
  if (isTauriRuntime()) {
    const { invoke } = await import('@tauri-apps/api/core');
    await invoke('install_desktop_update', { version: info.version });
  } else {
    const a = document.createElement('a');
    a.href = info.installerUrl;
    a.download = info.installerName;
    a.rel = 'noopener noreferrer';
    a.target = '_blank';
    a.click();
  }
}

export async function openDesktopReleases(): Promise<void> {
  if (isTauriRuntime()) {
    const { invoke } = await import('@tauri-apps/api/core');
    await invoke('open_desktop_releases');
  } else window.open(GITHUB_RELEASES_URL, '_blank', 'noopener,noreferrer');
}

export function formatBytesMb(bytes: number): string {
  return bytes > 0 ? `${(bytes / (1024 * 1024)).toFixed(1)} МБ` : '';
}
