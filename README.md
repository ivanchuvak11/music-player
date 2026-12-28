<div align="center">

<img src="desktop/src-tauri/icons/icon.png" alt="Music Player Logo" width="84" />

# Music Player

**Музика без реклами й підписок на Android та Windows — YouTube, SoundCloud, Радіо та офлайн в одному плеєрі.**

<br />

[![Завантажити Android APK](https://img.shields.io/badge/Завантажити_Android_APK-v1.1.4-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/ivanchuvak11/music-player/releases/latest)
&nbsp;
[![Завантажити для Windows](https://img.shields.io/badge/Завантажити_для_Windows-.exe_%2F_.msi-0078D6?style=for-the-badge&logo=windows&logoColor=white)](https://github.com/ivanchuvak11/music-player/releases)

<br />

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Windows](https://img.shields.io/badge/Windows-Tauri%20v2-24C8DB?logo=tauri&logoColor=white)](desktop/README.md)
[![Kotlin](https://img.shields.io/badge/Kotlin%20%2B%20Compose-Media3-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![.NET 8](https://img.shields.io/badge/Backend-.NET%208%20%2B%20PostgreSQL%20%2B%20Redis-512BD4?logo=dotnet&logoColor=white)](https://dotnet.microsoft.com)

</div>

---

## Відео-демо

### Windows PC (Tauri v2)

<div align="center">
  <img src="docs/media/desktop-demo.gif" alt="Music Player Windows Demo" width="760" />
  <br />
  <sub>Головна з YouTube/SoundCloud → Радіо → 5-смуговий еквалайзер → 3D-сцена → Профіль і теми</sub>
  <br />
  <a href="docs/media/desktop-demo.mp4"><strong>▶ Дивитись повне відео Windows PC (MP4)</strong></a>
</div>

<br />

### Android (`v1.1.4`)

<div align="center">
  <img src="docs/media/demo.gif" alt="Music Player Android Demo" width="280" />
  <br />
  <sub>Головна стрічка → Добірки й жанри → Теми з автоконтрастом → Жива HSV-палітра</sub>
  <br />
  <a href="docs/media/demo.mp4"><strong>▶ Дивитись повне відео Android (MP4)</strong></a>
</div>

<br />

<div align="center">

| Головна (Темна) | Добірки та жанри | Бежева (Автоконтраст) | Жива HSV-палітра |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/home.png" alt="Головна — темна тема" width="180" /> | <img src="docs/media/curated.png" alt="Добірки та жанри" width="180" /> | <img src="docs/media/beige_home.png" alt="Бежева тема" width="180" /> | <img src="docs/media/palette.png" alt="HSV-палітра" width="180" /> |

</div>

---

## Головні можливості

- **Усі джерела в одному пошуку** — YouTube / YouTube Music, прямий SoundCloud (HLS), українське та світове онлайн-радіо й локальна музика. Пошук `UA / EN` розуміє транслітерацію та помилки розкладки.
- **Справжній офлайн** — завантаження треків в 1 клік із записом ID3v2.3 тегів та обкладинок у MP3 (окремо від тимчасового кешу).
- **Плаваючий «Острівець» і віджети** — керуй треками поверх ігор і додатків на Android та Windows + віджети робочого столу (`2×1`, `4×1`, `4×2`).
- **Звук і тексти** — 5-смуговий еквалайзер, Bass Boost, Loudness Enhancer, синхронізовані тексти (`LRCLIB` + імпорт `.lrc` + авто-калібрування), таймер сну й автопродовження черги.
- **Живі теми** — темна, світла та бежева палітри з автоконтрастом, HSV-пікер і динамічний акцент з обкладинки.
- **Легкий Windows-клієнт** — Tauri v2 + React 19: мінімум RAM/GPU, системний трей, глобальні хоткеї, 3D-сцена, автозавантаження `yt-dlp.exe` і спільний акаунт з Android.

---

## Швидке встановлення

- **Android**: завантаж `music-player-v*.apk` з [GitHub Releases](https://github.com/ivanchuvak11/music-player/releases/latest) *(контрольні суми — у `SHA256SUMS.txt`)*. Надалі оновлення доступні прямо в додатку.
- **Windows**: завантаж `*-setup.exe` (без прав адміністратора) або `portable.zip` з релізів **`pc-v*`** на [GitHub Releases](https://github.com/ivanchuvak11/music-player/releases).

---

<details>
<summary><strong>Для розробників: стек, запуск і документація</strong></summary>

### Стек
- **Android**: Kotlin `1.9.23`, Jetpack Compose (`BOM 2024.05.00`), Media3 `1.3.1`, NewPipeExtractor `v0.26.5`, Room `2.6.1`, Retrofit `2.11.0`, Coil `2.6.0`
- **Desktop**: Tauri `v2` (Rust), React `19.1`, TypeScript `5.8`, Vite `6.3`, `hls.js`
- **Backend**: ASP.NET Core `.NET 8.0`, EF Core `8.0.13`, PostgreSQL `16`, Redis `7` (`256 MB LRU`), JWT + Refresh Token, SSRF-захист

### Швидкий запуск
```powershell
# Backend + PostgreSQL + Redis (http://127.0.0.1:5116/api/health)
Copy-Item .env.example .env
docker compose up -d --build

# Android (JDK 17, SDK 34)
cd android && .\gradlew.bat :app:testDebugUnitTest -PofflineTests=true :app:assembleDebug

# Windows Desktop
cd desktop && npm install && npm run dev
```

### Документація та CI/CD
- [`docs/PROJECT_MAP_UA.md`](docs/PROJECT_MAP_UA.md) — повна карта всіх файлів і модулів
- [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — архітектура та кешування Redis
- [`docs/API.md`](docs/API.md) — специфікація REST API
- [`desktop/README.md`](desktop/README.md) — збірка та реліз Windows-клієнта
- CI/CD: [`.github/workflows/ci.yml`](.github/workflows/ci.yml), [`.github/workflows/android-release.yml`](.github/workflows/android-release.yml), [`.github/workflows/build-desktop-windows.yml`](.github/workflows/build-desktop-windows.yml)

</details>

---

## Команда

**Ivan** (Backend & Data) • **Maksym** (Android Core, Audio Engine & Desktop) • **Bohdan** (Android UI, Design & QA)
