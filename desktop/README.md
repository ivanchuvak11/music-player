# Music Player PC (Windows / Tauri v2)

Настільна версія плеєра з мінімальним споживанням RAM/GPU, глобальною клавішею острівця, системним треєм Windows та спільним акаунтом і темами з Android-версією.

---

## Як встановити з GitHub (для друзів, 2 кліки)

1. Відкрийте сторінку релізів: [github.com/ivanchuvak11/music-player/releases](https://github.com/ivanchuvak11/music-player/releases)
2. Знайдіть реліз із тегом **`pc-v...`** і завантажте **`*-setup.exe`**.
3. Запустіть інсталятор (ставиться в папку користувача **без прав адміністратора**).
   - Також доступні **`*.msi`** та **`Music-Player-PC-portable.zip`** (без установки).
   - Для YouTube `yt-dlp.exe` завантажується **автоматично** в `%LOCALAPPDATA%\MusicPlayerPC\bin\` при першому запуску треку (у терміналі нічого ставити не потрібно).

> ПК-релізи публікуються з `make_latest: false`, тому автооновлення Android APK (`releases/latest`) залишається неушкодженим.

---

## Як випустити нову збірку `.exe` на GitHub

Збірка виконується автоматично на хмарному Windows-раннері через [build-desktop-windows.yml](../.github/workflows/build-desktop-windows.yml) (локальний Rust не обов'язковий).

### Варіант A — в 1 клік у браузері
1. GitHub → вкладка **Actions** → **Build Desktop (Windows)** → **Run workflow**.
2. Щоб одразу опублікувати реліз, увімкніть `publish_release` і вкажіть тег (наприклад `pc-v0.1.0`).

### Варіант B — через git-тег
```powershell
git tag pc-v0.1.0
git push origin pc-v0.1.0
```
Через ~4 хвилини у GitHub Releases з'явиться готовий `*-setup.exe`, `.msi` і portable `.zip`.

---

## Локальний запуск для розробки

### Швидкий старт (React + Vite, без Rust)
```powershell
cd desktop
npm install
npm run dev
```
Відкрити `http://127.0.0.1:5173`. Працюють пошук, SoundCloud HLS, YouTube (через локальний `yt-dlp`), Радіо, локальні файли, LRC-тексти та реальний 5-смуговий еквалайзер.

### Локальна збірка нативного `.exe` (Tauri v2)
Один раз встановити Rust та C++ Build Tools:
```powershell
winget install -e --id Rustlang.Rustup
winget install -e --id Microsoft.VisualStudio.2022.BuildTools --override "--quiet --wait --norestart --add Microsoft.VisualStudio.Workload.VCTools --includeRecommended"
```
Після перезапуску термінала:
```powershell
cd desktop
npm run tauri build
```
Готовий інсталятор лежатиме в `desktop/src-tauri/target/release/bundle/nsis/`.
