import test from 'node:test';
import assert from 'node:assert/strict';
import { DESKTOP_APP_VERSION, GITHUB_RELEASES_URL, compareVersions, selectDesktopRelease, checkDesktopUpdate } from '../src/api/updaterApi.ts';

const asset = (v, overrides = {}) => {
  const name = `Music.Player.PC_${v}_x64-setup.exe`;
  return { name, browser_download_url: `${GITHUB_RELEASES_URL}/download/pc-v${v}/${name}`,
    state: 'uploaded', digest: 'sha256:' + 'a'.repeat(64), size: 3000000, ...overrides };
};
const release = (v, overrides = {}) => ({ tag_name: `pc-v${v}`, draft: false, prerelease: false, body: '', assets: [asset(v)], ...overrides });

test('latest eligible stable version is numeric, independent of publish order', () => {
  const info = selectDesktopRelease([release('0.1.3'), release('0.1.10'), release('1.2.0', { prerelease: true }), { tag_name: 'v9.9.9' }], '0.1.0');
  assert.equal(info.version, '0.1.10');
  assert.equal(info.isNewer, true);
  assert.equal(compareVersions('0.1.10', '0.1.9'), 1);
});
test('equal or older published builds never prompt a downgrade', () => {
  assert.equal(selectDesktopRelease([release('0.1.3')], '0.1.3').isNewer, false);
  assert.equal(selectDesktopRelease([release('0.1.3')], '0.1.4').isNewer, false);
  assert.throws(() => compareVersions('0.1.2-rc', '0.1.1'));
});
test('skip failed tags, missing/mismatched installer and unverified asset', () => {
  const candidate = selectDesktopRelease([
    release('0.1.9', { assets: [] }),
    release('0.1.8', { assets: [asset('0.1.0')] }),
    release('0.1.7', { assets: [asset('0.1.7', { digest: null })] }),
    release('0.1.6', { assets: [asset('0.1.6', { browser_download_url: 'https://evil.test/file.exe' })] }),
    release('0.1.5', { assets: [asset('0.1.5', { size: 100000000 })] }),
    release('0.1.4', { draft: true }),
    release('0.1.3'),
  ], '0.1.0');
  assert.equal(candidate.version, '0.1.3');
  assert.equal(selectDesktopRelease([], '0.1.3'), null);
});
test('invalid response and network failure are not reported as no update', async () => {
  assert.throws(() => selectDesktopRelease({}, '0.1.3'));
  const original = globalThis.fetch;
  try {
    globalThis.fetch = async () => Response.json({}, { status: 503 });
    await assert.rejects(checkDesktopUpdate('0.1.3'), /503/);
    globalThis.fetch = async () => Response.json([release('0.1.10')]);
    assert.equal((await checkDesktopUpdate('0.1.0')).version, '0.1.10');
  } finally { globalThis.fetch = original; }
});
test('web version comes from package rather than hardcoded 0.1.0', () => {
  assert.notEqual(DESKTOP_APP_VERSION, '0.1.0');
});
