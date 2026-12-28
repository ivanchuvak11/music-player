export const DESKTOP_APP_VERSION = '0.1.0';
export const GITHUB_REPO = 'ivanchuvak11/music-player';
export const GITHUB_RELEASES_URL = `https://github.com/${GITHUB_REPO}/releases`;

export interface DesktopReleaseInfo {
  tagName: string;
  version: string;
  notes: string;
  installerUrl: string;
  installerName: string;
  sizeBytes: number;
  releasePageUrl: string;
  isNewer: boolean;
}

interface GitHubAsset {
  name?: string;
  browser_download_url?: string;
  size?: number;
}

interface GitHubRelease {
  tag_name?: string;
  draft?: boolean;
  prerelease?: boolean;
  body?: string;
  html_url?: string;
  assets?: GitHubAsset[];
}

function parseSemver(raw: string): [number, number, number] {
  const clean = raw.replace(/^pc-v/i, '').replace(/^v/i, '').split('-')[0];
  const parts = clean.split('.').map((n) => parseInt(n, 10) || 0);
  return [parts[0] || 0, parts[1] || 0, parts[2] || 0];
}

function isSemverNewer(candidate: string, current: string): boolean {
  const a = parseSemver(candidate);
  const b = parseSemver(current);
  for (let i = 0; i < 3; i++) {
    if (a[i] > b[i]) return true;
    if (a[i] < b[i]) return false;
  }
  return false;
}

function sanitizeGitHubUrl(raw: string | undefined): string {
  if (!raw) return GITHUB_RELEASES_URL;
  try {
    const u = new URL(raw);
    if (
      u.protocol === 'https:' &&
      (u.hostname === 'github.com' ||
        u.hostname === 'objects.githubusercontent.com' ||
        u.hostname.endsWith('.githubusercontent.com'))
    ) {
      return u.toString();
    }
  } catch {
    // ignore invalid URL
  }
  return GITHUB_RELEASES_URL;
}

export async function checkDesktopUpdate(): Promise<DesktopReleaseInfo | null> {
  const res = await fetch(`https://api.github.com/repos/${GITHUB_REPO}/releases?per_page=40`, {
    headers: { Accept: 'application/vnd.github+json' },
  });
  if (!res.ok) {
    throw new Error(`GitHub API HTTP ${res.status}`);
  }
  const releases = (await res.json()) as GitHubRelease[];
  const pcRelease = releases.find(
    (r) => !r.draft && !r.prerelease && typeof r.tag_name === 'string' && r.tag_name.toLowerCase().startsWith('pc-v'),
  );
  if (!pcRelease || !pcRelease.tag_name) return null;

  const assets = pcRelease.assets || [];
  const installer =
    assets.find((a) => (a.name || '').toLowerCase().endsWith('-setup.exe')) ||
    assets.find((a) => (a.name || '').toLowerCase().endsWith('.exe')) ||
    assets.find((a) => (a.name || '').toLowerCase().endsWith('.msi')) ||
    assets.find((a) => (a.name || '').toLowerCase().endsWith('.zip'));

  const version = pcRelease.tag_name.replace(/^pc-v/i, '');
  const releasePageUrl = sanitizeGitHubUrl(pcRelease.html_url);
  return {
    tagName: pcRelease.tag_name,
    version,
    notes: (pcRelease.body || '').trim(),
    installerUrl: sanitizeGitHubUrl(installer?.browser_download_url || releasePageUrl),
    installerName: installer?.name || 'Music Player PC',
    sizeBytes: installer?.size || 0,
    releasePageUrl,
    isNewer: isSemverNewer(version, DESKTOP_APP_VERSION),
  };
}

export function formatBytesMb(bytes: number): string {
  if (!bytes || bytes <= 0) return '';
  return `${(bytes / (1024 * 1024)).toFixed(1)} МБ`;
}
