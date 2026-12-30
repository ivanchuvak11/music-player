// Home page compact layout and discovery interactions, using actual HomeView + CSS.
import assert from 'node:assert/strict';
import test from 'node:test';
import { build } from 'esbuild';
import { existsSync, globSync, mkdtempSync, writeFileSync, mkdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { execFile } from 'node:child_process';
import { promisify } from 'node:util';

const cache = process.env.LOCALAPPDATA && join(process.env.LOCALAPPDATA, 'ms-playwright');
const browser = process.env.SEARCH_BROWSER || (cache && existsSync(cache)
  ? globSync('chromium_headless_shell-*/**/chrome-headless-shell.exe', { cwd: cache }).map(n => join(cache,n)).at(-1)
  : undefined);

async function runViewport(bundle, width, height, full, fontScale = 1, screenshot = null) {
  const dir = mkdtempSync(join(tmpdir(), 'home-compact-'));
  try {
    writeFileSync(join(dir,'test.js'), bundle.find(f => f.path.endsWith('.js')).contents);
    writeFileSync(join(dir,'test.css'), bundle.find(f => f.path.endsWith('.css')).contents);
    writeFileSync(join(dir,'config.js'), 'window.__HOME_FULL = ' + JSON.stringify(full) + ';window.__HOME_FONT_SCALE = ' + fontScale + ';window.__HOME_SCREENSHOT = ' + JSON.stringify(screenshot));
    const page = join(dir,'index.html');
    writeFileSync(page, `<!doctype html><meta charset="utf-8">
      <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src data:">
      <link rel="stylesheet" href="test.css">
      <div id="root"></div><pre id="report" style="display:none">pending</pre><script src="config.js"></script><script src="test.js"></script>`);
    const { stdout } = await promisify(execFile)(browser, [
      '--headless=new', `--window-size=${width},${height}`, '--no-first-run', '--no-default-browser-check',
      '--disable-background-networking', '--disable-sync', '--disable-extensions', '--disable-gpu', '--mute-audio',
      '--host-resolver-rules=MAP * ~NOTFOUND', '--user-data-dir=' + join(dir,'profile'),
      '--virtual-time-budget=20000', ...(screenshot ? ['--screenshot='+screenshot.path] : ['--dump-dom']), pathToFileURL(page).href,
    ], { windowsHide:true, timeout:60000 });
    if (screenshot) {
      assert.ok(existsSync(screenshot.path), 'Offline screenshot saved');
      return;
    }
    const report = stdout.match(/<pre id="report"[^>]*>([\s\S]*?)<\/pre>/)?.[1] ?? 'no report';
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
  await runViewport(outputFiles, 1920, 1080, false);
  await runViewport(outputFiles, 1366, 768, false);
  await runViewport(outputFiles, 860, 580, true);
  await runViewport(outputFiles, 688, 464, false);
  await runViewport(outputFiles, 500, 580, false);
  await runViewport(outputFiles, 1366, 768, false, 1.5);
  if (process.env.HOME_SCREENSHOT_DIR) {
    const out = process.env.HOME_SCREENSHOT_DIR;
    mkdirSync(out, { recursive:true });
    for (const [width,height,queue,name] of [
      [1920,1080,false,'home-1920-closed.png'], [1920,1080,true,'home-1920-queue.png'],
      [1366,768,true,'home-1366-queue.png'], [688,464,true,'home-688-queue.png'],
    ]) {
      await runViewport(outputFiles,width,height,false,1,{queue,path:join(out,name)});
    }
  }
});
