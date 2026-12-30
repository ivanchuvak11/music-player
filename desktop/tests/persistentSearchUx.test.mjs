// End-to-end UX & viewport geometry regression test on the real Desktop <App /> entry point
// (PlayerProvider + TopGlassPill + BottomGlassDock + QueueDrawer + TrackActionsMenu + app.css).
import assert from 'node:assert/strict';
import test from 'node:test';
import { build } from 'esbuild';
import { existsSync, globSync, mkdtempSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const cache = process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, 'ms-playwright');
const browser = process.env.SEARCH_BROWSER || (cache && existsSync(cache)
  ? globSync('chromium_headless_shell-*/**/chrome-headless-shell.exe', { cwd: cache })
      .map((name) => join(cache, name)).at(-1)
  : undefined);

async function buildBundle() {
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL('persistentSearchUx.fixture.jsx', import.meta.url))],
    bundle: true,
    write: false,
    outdir: 'out',
    platform: 'browser',
    plugins: [{
      name: 'persistent-ux-mocks',
      setup(builder) {
        builder.onResolve({ filter: /\/audio\/audioEngine(?:\.ts)?$/ }, (args) => ({
          path: args.path, namespace: 'mock-audio',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'mock-audio' }, () => ({
          contents: `
            let cbs = {};
            let hasSrc = false;
            let playing = false;
            const loaded = [];
            window.__mockAudio = {
              loaded,
              isPlaying: () => playing,
              emitEnded: () => { if (cbs.onEnded) cbs.onEnded(); },
            };
            export const audioEngine = {
              setCallbacks: (next) => { cbs = next || {}; },
              loadAndPlay: async (track) => {
                hasSrc = true;
                playing = true;
                loaded.push(track);
                if (cbs.onStateChange) cbs.onStateChange(true, false);
              },
              playFromStart: async () => {
                playing = true;
                if (cbs.onStateChange) cbs.onStateChange(true, false);
              },
              togglePlay: async () => {
                playing = !playing;
                if (cbs.onStateChange) cbs.onStateChange(playing, false);
              },
              pause: () => {
                playing = false;
                if (cbs.onStateChange) cbs.onStateChange(false, false);
              },
              fadeOutAndPause: async () => {
                playing = false;
                if (cbs.onStateChange) cbs.onStateChange(false, false);
              },
              cancelFade: () => {},
              seek: () => {},
              hasSource: () => hasSrc,
              prefetchTrack: () => {},
              setVolume: () => {},
              setEq: () => {},
              getFrequencyData: () => new Uint8Array(64),
            };
          `,
        }));

        builder.onResolve({ filter: /\/api\/lyricsApi(?:\.ts)?$/ }, (args) => ({
          path: args.path, namespace: 'mock-lyrics',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'mock-lyrics' }, () => ({
          contents: `export const fetchLyrics = async () => ({ lines: [], synced: false });`,
        }));

        builder.onResolve({ filter: /\/tauriBridge(?:\.[jt]sx?)?$/ }, (args) => ({
          path: args.path, namespace: 'mock-tauri',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'mock-tauri' }, () => ({
          contents: `
            export const isTauriRuntime = () => false;
            export const isLocalLauncherRuntime = () => false;
            export const getIslandHostHealth = async () => false;
            export const pushIslandStateToHost = async () => {};
            export const registerToggleShortcutInTauri = async () => {};
            export const subscribeHostActions = async () => () => {};
            export const toggleIslandOnHost = async () => {};
            export const closeMainWindow = null;
            export const isMainWindowMaximized = null;
            export const minimizeMainWindow = null;
            export const startMainWindowDragging = null;
            export const toggleMaximizeMainWindow = null;
          `,
        }));
      },
    }],
  });

  const jsFile = outputFiles.find((f) => f.path.endsWith('.js'));
  const cssFile = outputFiles.find((f) => f.path.endsWith('.css'));
  return { js: jsFile.contents, css: cssFile ? cssFile.contents : new Uint8Array() };
}

async function runAtViewport(bundle, width, height, mode) {
  const dir = mkdtempSync(join(tmpdir(), `persistent-ux-${width}x${height}-`));
  const page = join(dir, 'index.html');
  try {
    writeFileSync(join(dir, 'test.js'), bundle.js);
    writeFileSync(join(dir, 'test.css'), bundle.css);
    writeFileSync(join(dir, 'cfg.js'), `window.__UX_MODE = ${JSON.stringify(mode)};`);
    writeFileSync(
      page,
      `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src data:">
      <link rel="stylesheet" href="test.css">
      <div id="root"></div><pre id="report">pending</pre>
      <script src="cfg.js"></script><script src="test.js"></script>`,
    );
    const { stdout } = await promisify(execFile)(browser, [
      '--headless=new',
      `--window-size=${width},${height}`,
      '--no-first-run',
      '--no-default-browser-check',
      '--disable-background-networking',
      '--disable-sync',
      '--disable-extensions',
      '--disable-gpu',
      '--mute-audio',
      '--host-resolver-rules=MAP * ~NOTFOUND',
      '--user-data-dir=' + join(dir, 'profile'),
      '--virtual-time-budget=22000',
      '--dump-dom',
      pathToFileURL(page).href,
    ], { windowsHide: true, timeout: 60000 });
    const report = stdout.match(/<pre id="report">([\s\S]*?)<\/pre>/)?.[1] ?? 'no test output';
    console.log(`[${width}x${height} ${mode}] ${report}`);
    assert.match(report, /^PASS /);
  } finally {
    rmSync(dir, { recursive: true, force: true, maxRetries: 3 });
  }
}

test('Desktop persistent search UX, accessibility, and non-overlapping viewport geometry (860x580, 1280x800, DPI-scaled)', {
  skip: (!browser || !existsSync(browser)) && 'Set SEARCH_BROWSER to a headless Chromium executable',
}, async () => {
  const bundle = await buildBundle();
  await runAtViewport(bundle, 860, 580, 'full');
  await runAtViewport(bundle, 1280, 800, 'geometry');
  await runAtViewport(bundle, 688, 464, 'geometry');
});
