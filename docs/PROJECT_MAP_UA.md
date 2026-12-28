# Повна карта проєкту `music-player-android` (що де лежить і за що відповідає)

Цей документ описує **кожну папку і кожен файл** проєкту простою українською мовою.

---

## 1. Корінь репозиторію

| Файл / папка | Призначення |
|---|---|
| `android/` | Весь Android-додаток (Kotlin + Jetpack Compose + Media3/ExoPlayer) |
| `backend/` | Серверна частина на ASP.NET Core 8 + PostgreSQL + Redis (`MusicPlayer.sln`) |
| `docs/` | Документація проєкту (`ARCHITECTURE.md`, `TEAM_TASKS_GUIDE.md`, `PROJECT_MAP_UA.md`) |
| `.github/workflows/ci.yml` | Автоматичні перевірки (білд і тести backend + unit-тести Android) при кожному push/PR |
| `.github/workflows/android-release.yml` | Автоматична збірка, підпис і публікація Android APK + `SHA256SUMS.txt` при тезі `v*` |
| `docker-compose.yml` | Запуск бекенду, PostgreSQL і Redis (ліміт 256MB LRU) у Docker |
| `.env.example` | Шаблон змінних оточення для запуску сервера (без реальних паролів) |
| `.gitignore` | Ігнорує білди, `.env`, `keystore.properties`, `*.jks`, `*.keystore`, `*.apk` |
| `README.md` | Головний опис проєкту та інструкція запуску |

---

## 2. Android-додаток (`android/app/src/main/java/com/musicplayer/android/`)

### Точка входу та спільні сервіси
| Файл | За що відповідає |
|---|---|
| `MusicPlayerApp.kt` | Клас `Application`: ініціалізує `AppServices`, NewPipe, Coil кеш, очистку кешу оновлень |
| `MainActivity.kt` | Точка входу Activity (109 рядків): запускає Compose-інтерфейс `MusicPlayerAppScreen` і тримає `MainPlayerViewModel` |
| `di/AppServices.kt` | Єдиний контейнер залежностей — створює **один спільний `PlayerController`** на весь додаток (UI + острівець) |
| `core/viewmodel/MainPlayerViewModel.kt` | Головна ViewModel додатку: поєднує плеєр, пошук, історію, завантаження, авторизацію та делегує тексти/плейлисти/синхронізацію менеджерам |

### Менеджери бізнес-логіки (`data/managers/`)
| Файл | За що відповідає |
|---|---|
| `LyricsManager.kt` | Завантаження текстів пісень, ручне зміщення таймінгу, імпорт `.lrc`, авто-калібрування по аудіо |
| `OnlinePlaylistsManager.kt` | Жанри, добірки, рекомендовані YouTube-плейлисти, пошук зовнішніх плейлистів і збереження в бібліотеку |
| `LibrarySyncManager.kt` | Синхронізація плейлистів і улюблених між локальною БД Room і сервером |

### Інтерфейс (`ui/`)
| Файл | За що відповідає |
|---|---|
| `ui/MainScreen.kt` | Головна оболонка додатку: вкладки, навігація, кнопка «Назад», діалоги, міні-плеєр, таймер сну |
| `ui/screens/HomeScreen.kt` | Вкладка **Головна**: тренди, останні прослухані, «Схоже за контекстом», добірки |
| `ui/screens/SearchScreen.kt` | Вкладка **Пошук**: підказки, фільтри (Усі / На пристрої / YouTube / SoundCloud), результати |
| `ui/screens/RadioScreen.kt` | Вкладка **Радіо**: список українських онлайн-радіостанцій і перемикання |
| `ui/screens/LibraryScreen.kt` | Вкладка **Бібліотека**: «На пристрої», «Улюблені», «Плейлісти», мульти-вибір і видалення |
| `ui/screens/ProfileScreen.kt` | Вкладка **Профіль / Налаштування**: акаунт, тема, кеш, острівець, кнопка «Перевірити оновлення» |
| `ui/screens/NowPlayingSheet.kt` | Повноекранний плеєр: обкладинка, прогрес, черга, синхронізований текст пісні |
| `ui/screens/AuthDialog.kt` | Діалог входу та реєстрації акаунту |
| `ui/screens/EqualizerDialog.kt` | Діалог еквалайзера, Bass Boost та гучності |
| `ui/screens/ExternalPlaylistsDialog.kt` | Перегляд та імпорт зовнішніх плейлистів YouTube/SoundCloud |
| `ui/screens/PlaylistDialogs.kt` | Створення плейлиста і додавання треків до плейлиста |
| `ui/screens/SimilarTracksDialog.kt` | Діалог «Схожі треки» (Song Radio) |
| `ui/screens/RadioBar.kt` | Панель керування радіо |

### Компоненти, тема та віджет (`ui/components/`, `ui/theme/`, `ui/widget/`)
| Файл | За що відповідає |
|---|---|
| `ui/components/AppTopBar.kt` | Верхня панель (заголовок, пошук, кнопка профілю) |
| `ui/components/BottomNavBar.kt` | Нижня навігація по вкладках |
| `ui/components/MiniPlayer.kt` | Міні-плеєр над нижньою панеллю зі свайпом перемикання треків |
| `ui/components/TrackItemRow.kt` | Рядок одного треку в списках |
| `ui/components/TrackArtwork.kt` | Відображення обкладинки треку (Coil) |
| `ui/components/FeaturedTrackCard.kt` | Картка треку в горизонтальній стрічці на Головній |
| `ui/components/SimilarTrackCard.kt` | Картка схожого треку |
| `ui/components/LocalPlaylistCard.kt` | Картка локального плейлиста з колажем обкладинок |
| `ui/components/MotionPrimitives.kt` | Спільні анімації UI |
| `ui/components/TimeUtils.kt` | Форматування часу (`03:45`) |
| `ui/theme/AppAppearance.kt` | Налаштування теми й акцентного кольору |
| `ui/theme/ArtworkColorExtractor.kt` | Витягування акцентного кольору з обкладинки |
| `ui/theme/DarkRefTheme.kt` | Палітра кольорів теми з WCAG-контрастом |
| `ui/widget/MusicWidgetProvider.kt` | Віджети на робочий стіл (2×1, 4×1, 4×2) і обробник кнопок |

### Ядро плеєра (`core/audio/`)
| Файл | За що відповідає |
|---|---|
| `MusicPlayerService.kt` | Фоновий `MediaSessionService` + ExoPlayer (відтворення у фоні, шторка, Bluetooth) |
| `PlayerController.kt` / `PlayerControllerImpl.kt` | Інтерфейс і реалізація керування плеєром (play/pause/next/prev/queue/seek) |
| `AudioModel.kt` | Модель `AudioTrack`, стан `PlaybackState`, релевантність пошуку |
| `UnifiedTrack.kt` | Уніфікована модель треку для всіх джерел (Local, YouTube, SoundCloud, Audius, Jamendo) |
| `AudioCacheManager.kt` | Кеш аудіо ExoPlayer (LRU-витіснення, обхід кешу для локальних файлів і радіо) |
| `AudioEffectsManager.kt` | Апаратний еквалайзер, Bass Boost і Loudness Enhancer |
| `PlaybackSettingsStore.kt` | Збереження налаштувань відтворення (нормалізація гучності тощо) |
| `SleepTimer.kt` | Таймер сну (авто-пауза через N хвилин) |
| `AutoplayService.kt` | Автопродовження черги схожими треками |
| `HlsManifestValidator.kt` | Перевірка HLS-плейлистів `.m3u8` (виявлення DRM / битих потоків) |
| `UnplayableTrackRegistry.kt` | Реєстр недоступних/видалених треків, щоб приховувати їх у UI |
| `LocalAudioScanner.kt` | Сканування музичних файлів на телефоні (MediaStore) |
| `AudioArtworkFetcher.kt` | Отримання локальних і вбудованих обкладинок аудіофайлів |
| `RadioCatalog.kt` | Вбудований список українських радіостанцій |

### Спеціалізовані модулі (`core/`)
| Папка / файл | За що відповідає |
|---|---|
| `core/lyrics/LyricsService.kt` | Пошук текстів (локальні `.lrc`, `lrclib.net`, офлайн-кеш) |
| `core/lyrics/LrcParser.kt` | Парсер форматів `.lrc` і визначення активного рядка |
| `core/lyrics/LyricsAlignmentEngine.kt` | Математичне вирівнювання тексту з аудіо-доріжкою |
| `core/lyrics/AndroidAudioEnvelopeReader.kt` | Читання амплітудної огинаючої вокалу для калібрування |
| `core/search/MusicSearchUseCase.kt` | Паралельний пошук по кількох джерелах + офлайн-пошук |
| `core/search/MultiSourceSearch.kt` | Злиття, дедуплікація та сортування результатів |
| `core/search/MultilingualSearchHelper.kt` | Транслітерація (кирилиця/латиниця) та виправлення розкладки |
| `core/search/SearchSuggestionService.kt` | Живі підказки пошуку (Google/YouTube Suggest) |
| `core/search/YouTubeSearchRanking.kt` | Ранжування і доповнення результатів YouTube |
| `core/download/TrackDownloadManager.kt` | Завантаження треків на пристрій, експорт у MediaStore, обкладинки, видалення |
| `core/download/Mp3Id3Tagger.kt` | Запис ID3v2.3 тегів (назва, виконавець, обкладинка APIC) у MP3 |
| `core/online/YouTubeExtractorService.kt` | Клієнтський екстрактор YouTube через NewPipeExtractor |
| `core/online/NewPipeDownloader.kt` | HTTP-клієнт для NewPipeExtractor |
| `core/online/ExternalPlaylistService.kt` | Пошук і завантаження зовнішніх плейлистів YouTube/SoundCloud |
| `core/online/CuratedMusicRepository.kt` | Вбудовані жанри, добірки та групування виконавців |
| `core/online/CategoryModel.kt` | Моделі жанрів, добірок і артистів |
| `core/database/` | Локальна БД Room (`AppDatabase`, таблиці і DAO для кешу, улюблених, плейлистів, історії) |
| `core/network/` | Retrofit API (`MusicApiService`), `NetworkClient`, авто-оновлення JWT (`TokenRefreshAuthenticator`), оновлення APK (`AppUpdateManager`), стан мережі |
| `core/overlay/` | Плаваючий «Острівець» поверх додатків (`OverlayPillService`, `OverlayWindowHost`, `OverlayIslandView`) |
| `core/session/SessionManager.kt` | Збереження токенів, профілю, останнього треку, черги та історії пошуку |

---

## 3. Backend (`backend/MusicPlayer.Api/`)

| Папка / файл | За що відповідає |
|---|---|
| `Program.cs` | Конфігурація сервера, DI, PostgreSQL, Redis, JWT, HttpClient з SSRF-захистом |
| `Controllers/AuthController.cs` | Реєстрація, вхід, оновлення та відкликання JWT/Refresh токенів |
| `Controllers/PlaylistsController.cs` | HTTP-ендпоінти для плейлистів (делегує в `PlaylistService`) |
| `Controllers/FavoritesController.cs` | HTTP-ендпоінти для улюблених треків (делегує в `FavoriteService`) |
| `Controllers/YouTubeController.cs` | Пошук і стрімінг YouTube через бекенд |
| `Controllers/SoundCloudController.cs` | Пошук і стрімінг SoundCloud |
| `Controllers/AudiusController.cs` | Пошук і стрімінг Audius |
| `Controllers/JamendoController.cs` | Пошук і стрімінг Jamendo |
| `Controllers/RadioController.cs` | Пошук радіостанцій (RadioBrowser) |
| `Controllers/CoversController.cs` | Пошук і проксіювання обкладинок (із SSRF-перевіркою) |
| `Controllers/StatsController.cs` | Статистика платформи та адмін-звіти (fail-closed по `Stats:AdminEmails`) |
| `Controllers/UsersController.cs` | Профіль поточного користувача (`/api/users/me`) |
| `Controllers/HealthController.cs` | Перевірка стану сервера (`/health`) |
| `Services/Core/` | `CacheService` (Redis), `JwtService`, `PlaylistService`, `FavoriteService` |
| `Services/Providers/` | Провайдери музики: `YouTubeService`, `YouTubeCookieProvider`, `SoundCloudService`, `SoundCloudTokenProvider`, `AudiusService`, `JamendoService`, `RadioBrowserService`, `CoverService` |
| `Infrastructure/UrlSafetyValidator.cs` | Захист від SSRF та відкритих редиректів на приватні IP |
| `Infrastructure/ApiExceptionHandler.cs` | Глобальна обробка помилок (включаючи `504 Gateway Timeout`) |
| `Infrastructure/StartupSecurity.cs` | Перевірка безпечних секретів при старті |
| `Data/AppDbContext.cs` | Контекст Entity Framework Core для PostgreSQL |
| `Models/` | Сутності БД (`User`, `RefreshToken`, `Playlist`, `PlaylistTrack`, `FavoriteTrack`, `FavoriteRadioStation`) |
| `DTOs/` | Моделі запитів і відповідей API (розкладені по папках `Auth`, `Playlists`, `Favorites`, `YouTube`, `SoundCloud`, `Audius`, `Jamendo`, `Radio`, `Cover`, `Stats`) |
| `Migrations/` | Міграції бази даних PostgreSQL |
| `backend/MusicPlayer.Api.Tests/` | Unit та інтеграційні тести бекенду (`69` офлайн-тестів) |
