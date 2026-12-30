import React, { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { DesktopUpdateProvider, useDesktopUpdate } from '../src/components/DesktopUpdateProvider';
import { DesktopUpdateSection } from '../src/components/DesktopUpdateSection';
import '../src/styles/app.css';

window.__TAURI_INTERNALS__ = {};
window.__updateInvocations = [];
window.__installedVersion = '0.1.6';
const repo = 'https://github.com/ivanchuvak11/music-player/releases';
const notesFor = v => v === '0.1.9'
  ? ['## Що нового', '- **Зручніша навігація.**', '- Виправлено <b>список</b> [пісень](javascript:alert(1))',
     '- ![tracker](https://evil.invalid/image.png)', '<script>window.__unsafeExecuted = true</script>',
     ...Array.from({length:12},(_,i)=>'- Покращення '+(i+1)+': '+('Довга вигадана назва для перевірки читабельності. '.repeat(5))),
     '## Як оновити', '- НЕ ПОКАЗУВАТИ ІНСТРУКЦІЮ'].join('\n')
  : '## Що нового\n- Нова динамічна зміна версії '+v+'.\n## Як оновити\n- Завантажити файл.';
const release = v => {
  const name = 'Music.Player.PC_' + v + '_x64-setup.exe';
  return { tag_name: 'pc-v' + v, draft: false, prerelease: false, body: notesFor(v), assets: [{ name,
    browser_download_url: repo + '/download/pc-v' + v + '/' + name, state: 'uploaded', size: 3400000,
    digest: 'sha256:' + 'a'.repeat(64) }] };
};
let available = '0.1.9';
let offline = false;
let count = 0;
window.fetch = async url => {
  if (String(url).includes('api.github.com/repos/ivanchuvak11/music-player/releases')) {
    count++;
    if (offline) throw Error('Synthetic network failure');
    return Response.json([release(available)]);
  }
  throw Error('Unexpected network request');
};
function Controls() {
  const state = useDesktopUpdate();
  return <><span id="version">{state.currentVersion}</span><button id="manual" onClick={() => state.check(true)}>Manual</button><button id="open" onClick={state.openPrompt}>Open</button>
    <DesktopUpdateSection showToast={()=>{}} /></>;
}
const root = createRoot(document.getElementById('root'));
root.render(<StrictMode><DesktopUpdateProvider><main className="app-main"><Controls /></main></DesktopUpdateProvider></StrictMode>);

const sleep = ms => new Promise(r => setTimeout(r, ms));
const until = async (check, name) => {
  for (let i = 0; i < 200; i++) { if (check()) return; await sleep(20); }
  throw Error(name);
};
const open = () => document.querySelector('dialog[open]');
const action = text => [...document.querySelectorAll('dialog button')].find(b => b.textContent.includes(text));
const report = document.getElementById('report');
const get = selector => document.querySelector(selector);
(async () => {
  let checks = 0;
  function ok(condition, label) { if (!condition) throw Error(label); checks++; }
  await until(open, 'automatic prompt');
  ok(document.getElementById('version').textContent === '0.1.6', 'real mocked Tauri version');
  ok(count === 1, 'one initial request in React StrictMode');
  ok(window.__updateInvocations.length === 0, 'no silent install');
  ok(open().getBoundingClientRect().width < innerWidth && open().getBoundingClientRect().height < innerHeight, 'dialog fits viewport');
  const modalNotes = get('dialog .desktop-release-notes');
  const scroller = get('dialog .desktop-release-notes-scroll');
  const profileNotes = get('.desktop-update-available .desktop-release-notes');
  const installedNotes = get('.desktop-update-current-notes .desktop-release-notes');
  ok(modalNotes.querySelector('h3').textContent==='Що нового','plain-language modal heading');
  ok(modalNotes.querySelector('li').textContent==='Зручніша навігація.','actual GitHub body parsed rather than static future notes');
  ok(modalNotes.querySelectorAll('li').length===8,'bounded long body');
  ok(!modalNotes.querySelector('a,img,script,b')&&!modalNotes.textContent.match(/javascript:|https?:|НЕ ПОКАЗУВАТИ|tracker|__unsafeExecuted/),'unsafe links, HTML, installation section excluded');
  ok(!window.__unsafeExecuted,'remote release body cannot execute');
  ok(scroller.scrollHeight>scroller.clientHeight&&scroller.tabIndex===0,'long notes scroll without stretching modal');
  scroller.focus();ok(document.activeElement===scroller,'keyboard-focusable changes');
  scroller.scrollTop=60;ok(scroller.scrollTop>0,'notes can scroll');
  ok(profileNotes.querySelector('li').textContent===modalNotes.querySelector('li').textContent,'profile and modal show same available changes');
  ok(installedNotes.querySelector('h3').textContent.includes('v0.1.6')&&installedNotes.querySelectorAll('li').length===4,'installed version has bundled notes even without its GitHub listing');
  ok(installedNotes.textContent.includes('після підключення джерел')&&!installedNotes.textContent.includes('Зручніша навігація'),'current notes honest, not future changes');

  action('Відкласти').click();
  await until(() => !open(), 'postponed');
  ok(get('.desktop-update-available .desktop-release-notes li').textContent==='Зручніша навігація.','defer keeps future notes in settings');
  window.dispatchEvent(new Event('online'));
  await until(() => count === 2, 'online checked');
  await sleep(100);
  ok(!open() && window.__updateInvocations.length === 0, 'same postponed version not shown again');
  get('.desktop-update-available-header button').click();
  await until(open, 'profile reopens postponed update');
  action('Відкласти').click(); await until(()=>!open(),'postponed from settings');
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
  ok(get('dialog .desktop-release-notes li').textContent==='Нова динамічна зміна версії 0.1.10.','future releases show dynamically updated notes');
  ok(window.__updateInvocations.length === 1, 'no auto-install after new release');

  // Simulated restart after an external installation; never launch an installer here.
  action('Відкласти').click(); await until(()=>!open(),'new release postponed');
  window.__installedVersion='0.1.10';
  offline=true;
  document.getElementById('manual').click();
  await until(()=>get('.desktop-update-section [role=alert]') && get('.desktop-update-current-notes h3')?.textContent.includes('v0.1.10'), 'offline after install');
  ok(get('.desktop-update-current-notes li')?.textContent==='Нова динамічна зміна версії 0.1.10.','cached notes available immediately after installing future release offline');
  ok(!get('.desktop-update-available'),'offline recheck never offers installed version again');
  offline=false;
  document.getElementById('manual').click();
  await until(()=>get('.desktop-update-current-notes h3')?.textContent.includes('v0.1.10')
    && get('.desktop-update-current-notes li')?.textContent.includes('0.1.10'), 'installed release notes');
  ok(!get('.desktop-update-available')&&!open(),'current installation no longer offered as new');
  ok(get('.desktop-update-current-notes li').textContent==='Нова динамічна зміна версії 0.1.10.','new installed exact tag has its own notes');
  ok(get('.desktop-update-current-status').textContent.includes('актуальна версія'),'up-to-date user-facing state');
  offline=true;
  document.getElementById('manual').click();
  await until(()=>get('.desktop-update-section [role=alert]'),'offline failure');
  ok(get('.desktop-update-current-notes li').textContent.includes('0.1.10'),'offline recheck preserves installed notes');
  ok(window.__updateInvocations.length===1,'no extra install');
  report.textContent = 'PASS ' + checks;
})().catch(e => report.textContent = 'FAIL ' + e.message);
