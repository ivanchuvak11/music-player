import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
const read = (path) => readFileSync(new URL(path, import.meta.url), 'utf8');
test('package, lockfile, Tauri, Cargo and release tag share one version', () => {
  const version = JSON.parse(read('../package.json')).version;
  assert.match(version, /^\d+\.\d+\.\d+$/);
  const lock = JSON.parse(read('../package-lock.json'));
  assert.equal(lock.version, version);
  assert.equal(lock.packages[''].version, version);
  assert.equal(JSON.parse(read('../src-tauri/tauri.conf.json')).version, version);
  assert.equal(read('../src-tauri/Cargo.toml').match(/^version = "([^"]+)"$/m)?.[1], version);
  const expected = process.env.EXPECTED_PC_TAG || (process.env.GITHUB_REF_TYPE === 'tag' ? process.env.GITHUB_REF_NAME : '');
  if (expected) assert.equal(expected, 'pc-v' + version);
});
