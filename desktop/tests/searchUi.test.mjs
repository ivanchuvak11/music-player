// Runs the real search input in a disposable, offline browser profile.
// Set SEARCH_BROWSER to a headless Chromium binary or use Playwright's cached shell.
import assert from 'node:assert/strict';
import test from 'node:test';
import { build } from 'esbuild';
import { existsSync, globSync, mkdtempSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const cache = process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, 'ms-playwright');
const browser = process.env.SEARCH_BROWSER || (cache && existsSync(cache)
  ? globSync('chromium_headless_shell-*/**/chrome-headless-shell.exe', { cwd: cache })
      .map(name => join(cache, name)).at(-1)
  : undefined);

test('TopGlassPill search with mocked network and player', {
  skip: (!browser || !existsSync(browser)) && 'Set SEARCH_BROWSER to a headless Chromium executable',
}, async () => {
  // Optional event-order replay from the synthetic archive. Omit cursor and cache
  // APIs and asynchronous local responses which the desktop search doesn't have.
  const scenarios = process.env.SEARCH_FAULTS
    ? readFileSync(process.env.SEARCH_FAULTS, 'utf8').trim().split(/\r?\n/).map(line => JSON.parse(line))
      .filter(row => row.simulated && (
        ['ime_submit', 'scope_change', 'selection_focus', 'rate_auth', 'timeout_partial'].includes(row.family) ||
        (row.family === 'query_aba' && row.events.at(-1).source !== 'local')
      ))
    : [];
  if (process.env.SEARCH_FAULTS) assert(scenarios.length > 0);
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL('searchUi.fixture.jsx', import.meta.url))],
    bundle: true, write: false, platform: 'browser',
    plugins: [{
      name: 'search-mocks',
      setup(builder) {
        builder.onResolve({ filter: /\/(PlayerContext|tauriBridge|TrackActionsMenu)$/ }, args => ({
          path: args.path, namespace: 'stubs',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'stubs' }, () => ({
          contents: `
            export const usePlayer = () => window.fixture;
            export const TrackActionsMenu = () => null;
            export const isTauriRuntime = () => false, isLocalLauncherRuntime = () => false;
            export const closeMainWindow = null, isMainWindowMaximized = null, minimizeMainWindow = null,
              startMainWindowDragging = null, toggleMaximizeMainWindow = null;
          `,
        }));
      },
    }],
  });
  const dir = mkdtempSync(join(tmpdir(), 'search-ui-'));
  const page = join(dir, 'index.html');
  try {
    writeFileSync(join(dir, 'events.js'), 'window.scenarios = ' + JSON.stringify(scenarios));
    writeFileSync(join(dir, 'test.js'), outputFiles[0].contents);
    writeFileSync(page, `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; img-src data:">
      <div id="root"></div><pre id="report">pending</pre><script src="events.js"></script><script src="test.js"></script>`);
    const { stdout } = await promisify(execFile)(browser, [
      '--headless=new', '--no-first-run', '--no-default-browser-check', '--disable-background-networking',
      '--disable-sync', '--disable-extensions', '--disable-gpu', '--mute-audio',
      '--host-resolver-rules=MAP * ~NOTFOUND',
      '--user-data-dir=' + join(dir, 'profile'), '--virtual-time-budget=15000', '--dump-dom', pathToFileURL(page).href,
    ], { windowsHide: true, timeout: scenarios.length ? 240000 : 60000 });
    const report = stdout.match(/<pre id="report">([\s\S]*?)<\/pre>/)?.[1] ?? 'no test output';
    console.log(report);
    assert.match(report, /^PASS /);
    if (scenarios.length) assert.match(report, new RegExp('replayed ' + scenarios.length + ' scenarios'));
  } finally {
    rmSync(dir, { recursive: true, force: true, maxRetries: 3 });
  }
});
