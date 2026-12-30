import React, { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { DesktopUpdateProvider, useDesktopUpdate } from '../src/components/DesktopUpdateProvider';
import '../src/styles/app.css';

window.__TAURI_INTERNALS__ = {};
window.__updateInvocations = [];
const repo = 'https://github.com/ivanchuvak11/music-player/releases';
const release = v => {
  const name = 'Music.Player.PC_' + v + '_x64-setup.exe';
  return { tag_name: 'pc-v' + v, draft: false, prerelease: false, assets: [{ name,
    browser_download_url: repo + '/download/pc-v' + v + '/' + name, state: 'uploaded', size: 3400000,
    digest: 'sha256:' + 'a'.repeat(64) }] };
};
let available = '0.1.9';
let count = 0;
window.fetch = async url => {
  if (String(url).includes('api.github.com/repos/ivanchuvak11/music-player/releases')) {
    count++;
    return Response.json([release(available)]);
  }
  throw Error('Unexpected network request');
};
function Controls() {
  const state = useDesktopUpdate();
  return <><span id="version">{state.currentVersion}</span><button id="manual" onClick={() => state.check(true)}>Manual</button><button id="open" onClick={state.openPrompt}>Open</button></>;
}
const root = createRoot(document.getElementById('root'));
root.render(<StrictMode><DesktopUpdateProvider><Controls /></DesktopUpdateProvider></StrictMode>);

const sleep = ms => new Promise(r => setTimeout(r, ms));
const until = async (check, name) => {
  for (let i = 0; i < 200; i++) { if (check()) return; await sleep(20); }
  throw Error(name);
};
const open = () => document.querySelector('dialog[open]');
const action = text => [...document.querySelectorAll('dialog button')].find(b => b.textContent.includes(text));
const report = document.getElementById('report');
(async () => {
  let checks = 0;
  function ok(condition, label) { if (!condition) throw Error(label); checks++; }
  await until(open, 'automatic prompt');
  ok(document.getElementById('version').textContent === '0.1.4', 'real mocked Tauri version');
  ok(count === 1, 'one initial request in React StrictMode');
  ok(window.__updateInvocations.length === 0, 'no silent install');
  ok(open().getBoundingClientRect().width < innerWidth && open().getBoundingClientRect().height < innerHeight, 'dialog fits viewport');
  action('Відкласти').click();
  await until(() => !open(), 'postponed');
  window.dispatchEvent(new Event('online'));
  await until(() => count === 2, 'online checked');
  await sleep(100);
  ok(!open() && window.__updateInvocations.length === 0, 'same postponed version not shown again');
  document.getElementById('manual').click();
  await until(open, 'manual overrides postponement');
  action('Встановити').click();
  await until(() => document.querySelector('dialog [role=alert]'), 'native failure visible');
  ok(window.__updateInvocations.length === 1 && window.__updateInvocations[0].version === '0.1.9', 'single explicit native install of selected version');
  ok(open() && !action('Встановити').disabled, 'retry remains possible');
  action('Відкласти').click(); await until(() => !open(), 'second postpone');
  available = '0.1.10';
  window.dispatchEvent(new Event('online'));
  await until(open, 'new version is not suppressed');
  ok(open().textContent.includes('v0.1.10'), 'correct new version');
  ok(window.__updateInvocations.length === 1, 'no auto-install after new release');
  report.textContent = 'PASS ' + checks;
})().catch(e => report.textContent = 'FAIL ' + e.message);
