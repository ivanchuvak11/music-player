// Home page compact layout and discovery interactions, using actual HomeView + CSS.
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
  ? globSync('chromium_headless_shell-*/**/chrome-headless-shell.exe', { cwd: cache }).map(n => join(cache,n)).at(-1)
  : undefined);

async function runViewport(bundle, width, height, full) {
  const dir = mkdtempSync(join(tmpdir(), 'home-compact-'));
  try {
    writeFileSync(join(dir,'test.js'), bundle.find(f => f.path.endsWith('.js')).contents);
    writeFileSync(join(dir,'test.css'), bundle.find(f => f.path.endsWith('.css')).contents);
    writeFileSync(join(dir,'config.js'), 'window.__HOME_FULL = ' + JSON.stringify(full));
    const page = join(dir,'index.html');
    writeFileSync(page, `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src data:">
      <link rel="stylesheet" href="test.css">
      <div id="root"></div><pre id="report">pending</pre><script src="config.js"></script><script src="test.js"></script>`);
    const { stdout } = await promisify(execFile)(browser, [
      '--headless=new', `--window-size=${width},${height}`, '--no-first-run', '--no-default-browser-check',
      '--disable-background-networking', '--disable-sync', '--disable-extensions', '--disable-gpu', '--mute-audio',
      '--host-resolver-rules=MAP * ~NOTFOUND', '--user-data-dir=' + join(dir,'profile'),
      '--virtual-time-budget=20000', '--dump-dom', pathToFileURL(page).href,
    ], { windowsHide:true, timeout:60000 });
    const report = stdout.match(/<pre id="report">([\s\S]*?)<\/pre>/)?.[1] ?? 'no report';
    console.log(`[${width}x${height}] ${report}`);
    assert.match(report, /^PASS /);
  } finally {
    rmSync(dir, { recursive:true, force:true, maxRetries:3 });
  }
}

test('compact Home discovery modes, preserved actions and responsive geometry', {
  skip: (!browser || !existsSync(browser)) && 'Set SEARCH_BROWSER to a headless Chromium executable',
}, async () => {
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL('homeCompact.fixture.jsx', import.meta.url))],
    bundle:true, write:false, outdir:'out', platform:'browser',
    plugins: [{ name:'home-player-mock', setup(builder) {
      builder.onResolve({ filter:/\/state\/PlayerContext(?:\.[jt]sx?)?$/ }, args => ({ path:args.path, namespace:'home-mock' }));
      builder.onLoad({ filter:/.*/, namespace:'home-mock' }, () => ({ contents:'export const usePlayer = () => window.__homePlayer;' }));
    } }],
  });
  await runViewport(outputFiles, 860, 580, true);
  await runViewport(outputFiles, 1280, 800, false);
  await runViewport(outputFiles, 688, 464, false);
});
