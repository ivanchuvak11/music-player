import test from 'node:test';
import assert from 'node:assert/strict';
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

test('PC update modal and settings notes, postpone and explicit install failure recovery', { skip: (!browser || !existsSync(browser)) && 'Set SEARCH_BROWSER' }, async () => {
  const { outputFiles } = await build({
    entryPoints: [fileURLToPath(new URL('desktopUpdater.fixture.jsx', import.meta.url))],
    bundle: true, write: false, outdir: 'out', platform: 'browser',
    plugins: [{ name: 'tauri-update-mocks', setup(builder) {
      builder.onResolve({ filter: /^@tauri-apps\/api\/(app|core)$/ }, args => ({ path: args.path, namespace: 'tauri-mock' }));
      builder.onLoad({ filter: /.*/, namespace: 'tauri-mock' }, args => ({ contents: args.path.endsWith('/app')
        ? "export async function getVersion() { return window.__installedVersion }"
        : "export async function invoke(cmd,args) { if(cmd !== 'install_desktop_update') throw Error('Unexpected command'); window.__updateInvocations.push(args); await new Promise(r=>setTimeout(r,50)); throw Error('Synthetic download failure'); }" }));
    } }],
  });
  const dir = mkdtempSync(join(tmpdir(), 'desktop-update-'));
  try {
    writeFileSync(join(dir,'test.js'), outputFiles.find(f=>f.path.endsWith('.js')).contents);
    writeFileSync(join(dir,'test.css'), outputFiles.find(f=>f.path.endsWith('.css')).contents);
    const page=join(dir,'index.html');
    writeFileSync(page, '<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="default-src \'none\'; script-src \'self\'; style-src \'self\' \'unsafe-inline\'; img-src data:"><link rel="stylesheet" href="test.css"><div id="root"></div><pre id="report">pending</pre><script src="test.js"></script>');
    for (const [width,height] of [[860,580],[688,464]]) {
      const {stdout}=await promisify(execFile)(browser,['--headless=new','--window-size='+width+','+height,'--no-first-run','--disable-background-networking','--disable-sync','--disable-extensions','--disable-gpu','--mute-audio','--host-resolver-rules=MAP * ~NOTFOUND','--user-data-dir='+join(dir,'profile-'+width),'--virtual-time-budget=15000','--dump-dom',pathToFileURL(page).href],{windowsHide:true,timeout:60000});
      const report=stdout.match(/<pre id="report">([\s\S]*?)<\/pre>/)?.[1]??'no output';
      console.log('['+width+'x'+height+'] '+report); assert.match(report,/^PASS /);
    }
  } finally { rmSync(dir,{recursive:true,force:true,maxRetries:3}); }
});
