// End-to-end offline simulation of TopGlassPill + PlayerContext search selection,
// automatic track-end transitions, autoplay boundary deduplication, and Repeat=OFF stop behavior.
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

test('TopGlassPill + PlayerContext simulated playback transition with Repeat OFF and no live APIs', {
  skip: (!browser || !existsSync(browser)) && 'Set SEARCH_BROWSER to a headless Chromium executable',
}, async () => {
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL('playbackTransition.fixture.jsx', import.meta.url))],
    bundle: true,
    write: false,
    platform: 'browser',
    plugins: [{
      name: 'playback-transition-mocks',
      setup(builder) {
        builder.onResolve({ filter: /\/audio\/audioEngine(?:\.ts)?$/ }, (args) => ({
          path: args.path, namespace: 'mock-audio',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'mock-audio' }, () => ({
          contents: `
            let cbs = {};
            let hasSrc = false;
            const loaded = [];
            window.__mockAudio = {
              loaded,
              clock: (time,playing,buffering=false) => {
                mediaTime=time;
                cbs.onTimeUpdate(time,0);
                cbs.onStateChange(playing,buffering);
              },
              fail: () => { cbs.onStateChange(false,false); cbs.onError('fixture'); },
              emitEnded: () => { if (cbs.onEnded) cbs.onEnded(); },
            };
            let mediaTime = 0;
            export const audioEngine = {
              positionSeconds: () => mediaTime,
              setCallbacks: (next) => { cbs = next || {}; },
              loadAndPlay: async (track) => {
                mediaTime = 0;
                hasSrc = true;
                loaded.push(track);
                if (cbs.onStateChange) cbs.onStateChange(true, false);
              },
              playFromStart: async () => { if (cbs.onStateChange) cbs.onStateChange(true, false); },
              togglePlay: async () => {},
              pause: () => { if (cbs.onStateChange) cbs.onStateChange(false, false); },
              fadeOutAndPause: async () => { if (cbs.onStateChange) cbs.onStateChange(false, false); },
              cancelFade: () => {},
              seek: t => { mediaTime = t; },
              hasSource: () => hasSrc,
              prefetchTrack: () => {},
              setVolume: () => {},
              setEq: () => {},
            };
          `,
        }));


        builder.onResolve({ filter: /\/(tauriBridge|TrackActionsMenu)(?:\.[jt]sx?)?$/ }, (args) => ({
          path: args.path, namespace: 'mock-misc',
        }));
        builder.onLoad({ filter: /.*/, namespace: 'mock-misc' }, () => ({
          contents: `
            export const TrackActionsMenu = () => null;
            export const isTauriRuntime = () => false;
            export const isLocalLauncherRuntime = () => false;
            export const getIslandHostHealth = async () => false;
            export const pushIslandStateToHost = async () => {};
            export const registerToggleShortcutInTauri = async () => {};
            export const subscribeHostActions = async cb => { window.hostAction=cb; return () => {}; };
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

  const dir = mkdtempSync(join(tmpdir(), 'playback-transition-'));
  const page = join(dir, 'index.html');
  try {
    writeFileSync(join(dir, 'test.js'), outputFiles[0].contents);
    writeFileSync(
      page,
      `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; img-src data:">
      <div id="root"></div><pre id="report">pending</pre><script src="test.js"></script>`,
    );
    const { stdout } = await promisify(execFile)(browser, [
      '--headless=new', '--no-first-run', '--no-default-browser-check', '--disable-background-networking',
      '--disable-sync', '--disable-extensions', '--disable-gpu', '--mute-audio',
      '--host-resolver-rules=MAP * ~NOTFOUND',
      '--user-data-dir=' + join(dir, 'profile'), '--virtual-time-budget=40000', '--dump-dom', pathToFileURL(page).href,
    ], { windowsHide: true, timeout: 60000 });
    const report = stdout.match(/<pre id="report">([\s\S]*?)<\/pre>/)?.[1] ?? 'no test output';
    console.log(report);
    assert.match(report, /^PASS /);
  } finally {
    rmSync(dir, { recursive: true, force: true, maxRetries: 3 });
  }
});
