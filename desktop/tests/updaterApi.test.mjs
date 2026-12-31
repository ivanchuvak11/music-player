import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { DESKTOP_APP_VERSION, GITHUB_RELEASES_URL, compareVersions, selectDesktopRelease, checkDesktopUpdate, selectDesktopUpdateDetails, checkDesktopUpdateDetails } from '../src/api/updaterApi.ts';
import { bundledDesktopNotes, parseDesktopReleaseNotes, localDesktopNotes, rememberDesktopNotes } from '../src/api/desktopReleaseNotes.ts';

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

test('actual user-facing GitHub release notes exclude installation and programmer sections', () => {
  const body = '# Music Player PC\nTechnical introduction\n## Що нового\n- **Картки стали читабельнішими.**\n1. Рекомендації без повторів.\n- [Додано рейтинги](https://example.invalid/details).\n\n## Як оновити\n- Не показувати інструкцію\n## Technical\n- SHA256: deadbeef';
  assert.deepEqual(parseDesktopReleaseNotes(body), [
    'Картки стали читабельнішими.', 'Рекомендації без повторів.', 'Додано рейтинги.',
  ]);
  assert.deepEqual(parseDesktopReleaseNotes('Що нового:\n- Нова кнопка.\nЯк оновити:\n- Скачати файл.'), ['Нова кнопка.']);
  assert.deepEqual(parseDesktopReleaseNotes('Покращено пошук.\nОновлено дизайн.'), ['Покращено пошук.','Оновлено дизайн.']);
  assert.deepEqual(parseDesktopReleaseNotes('## Technical\n- Build: abc1234\n## Install\n- Download file'), []);
  assert.deepEqual(parseDesktopReleaseNotes('## Installation\n- Download installer.exe\n- SHA256: aa'), []);
});

test('malformed and oversized Markdown is bounded, inert, and contains no linked targets or raw tags', () => {
  const nasty = [
    '<!-- private comment -->', '<script>SHOULD-NOT-SHOW</script>',
    '## What’s new', '- <b>Useful text</b> [nice label](javascript:alert(1))',
    '- ![pixel](https://example.invalid/tracker.png)',
    '- Visit https://example.invalid/malware or file:///C:/test.exe',
    '- <img src=x onerror=alert(1)>Plain text',
    '~~~js', 'should-not-render-code()', '~~~',
    '- \u202eControl-free text', '- A'.concat(' very long'.repeat(200)),
    ...Array.from({length:60},(_,i)=>'- Additional item '+i),
  ].join('\r\n');
  const notes = parseDesktopReleaseNotes(nasty);
  assert.equal(notes.length, 8);
  assert.ok(notes.every(item=>Array.from(item).length<=240));
  assert.ok(notes.some(item=>item.includes('Useful text') && item.includes('nice label')));
  assert.ok(notes.includes('Plain text'));
  assert.ok(notes.includes('Control-free text'));
  assert.ok(notes.some(item=>item.endsWith('…')));
  assert.ok(!notes.join(' ').match(/<|>|https?:|javascript:|file:|SHOULD-NOT-SHOW|private comment|tracker|onerror|should-not-render-code|\u202e/i));
  assert.deepEqual(parseDesktopReleaseNotes(null), []);
  assert.deepEqual(parseDesktopReleaseNotes({body:'faked'}), []);
  assert.equal(parseDesktopReleaseNotes('A'.repeat(100000))[0].length, 240);
  assert.deepEqual(parseDesktopReleaseNotes('~~~js\n<script>no'), []);
});

test('available and installed version notes are selected independently; offline bundled 0.1.6 notes are accurate', () => {
  const next = release('0.1.8',{ body:'## Що нового\n- Новий майбутній пошук.' });
  const installed = release('0.1.6',{ body:'## Що нового\n- Поточні зміни.',assets:[] });
  const wrongAndroid = { tag_name:'v0.1.6',body:'## Що нового\n- Зміни телефону.' };
  const details = selectDesktopUpdateDetails([next,wrongAndroid,installed],'0.1.6');
  assert.deepEqual(details.latest.notes,['Новий майбутній пошук.']);
  assert.deepEqual(details.currentNotes,['Поточні зміни.']);
  const fallback = selectDesktopUpdateDetails([next,wrongAndroid],'0.1.6');
  assert.deepEqual(fallback.currentNotes,bundledDesktopNotes('0.1.6'));
  assert.equal(fallback.currentNotes.length,4);
  assert.ok(fallback.currentNotes.some(note=>note.includes('після підключення джерел')));
  assert.ok(fallback.currentNotes.some(note=>note.includes('що змінилося')));
  assert.deepEqual(bundledDesktopNotes('99.99.99'),[]);
  const draft = release('0.1.6',{ draft:true,body:'- Непублічна зміна.' });
  assert.deepEqual(selectDesktopUpdateDetails([next,draft],'0.1.6').currentNotes,bundledDesktopNotes('0.1.6'));
});

test('one GitHub response supplies dynamic current and available changelogs', async () => {
  const original = globalThis.fetch;
  let calls = 0;
  try {
    globalThis.fetch = async () => {
      calls++;
      return Response.json([release('0.1.10',{body:'- Нові функції.'}),release('0.1.9',{body:'- Уже встановлена зміна.'})]);
    };
    const details = await checkDesktopUpdateDetails('0.1.9');
    assert.equal(calls,1);
    assert.deepEqual(details.latest.notes,['Нові функції.']);
    assert.deepEqual(details.currentNotes,['Уже встановлена зміна.']);
  } finally { globalThis.fetch = original; }
});

test('future version notes survive offline restart only for exact installed version', () => {
  const old = Object.getOwnPropertyDescriptor(globalThis,'localStorage');
  const memory = new Map();
  Object.defineProperty(globalThis,'localStorage',{configurable:true,value:{
    getItem:key=>memory.get(key)??null, setItem:(key,value)=>memory.set(key,value),
  }});
  try {
    rememberDesktopNotes('0.1.20',['Нова зміна.','<script>unsafe</script>']);
    assert.deepEqual(localDesktopNotes('0.1.20'),['Нова зміна.']);
    assert.deepEqual(localDesktopNotes('0.1.21'),[]);
    assert.deepEqual(localDesktopNotes('0.1.6'),bundledDesktopNotes('0.1.6'));
    for(let i=30;i<40;i++) rememberDesktopNotes('0.1.'+i,['Зміна '+i]);
    assert.deepEqual(localDesktopNotes('0.1.20'),[]);
    assert.deepEqual(localDesktopNotes('0.1.39'),['Зміна 39']);
    assert.equal(Object.keys(JSON.parse(memory.get('mp_pc_release_notes_v1'))).length,6);
  } finally {
    if(old) Object.defineProperty(globalThis,'localStorage',old);
    else delete globalThis.localStorage;
  }
});

test('bundled installed notes exactly match the published 0.1.6 user-facing release body', () => {
  const body = readFileSync(new URL('../../release-notes/pc-v0.1.6.md',import.meta.url),'utf8');
  assert.deepEqual(bundledDesktopNotes('0.1.6'),parseDesktopReleaseNotes(body));
});

test('bundled installed notes exactly match the published 0.1.7 user-facing release body', () => {
  const body = readFileSync(new URL('../../release-notes/pc-v0.1.7.md',import.meta.url),'utf8');
  assert.deepEqual(bundledDesktopNotes('0.1.7'),parseDesktopReleaseNotes(body));
});
