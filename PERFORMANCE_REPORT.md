# Отчёт по производительности Lissen

- Дата: 2026-12-21. Ветка: `main` @ `4c046c4c`. Код не менялся.
- Устройство: эмулятор `lissen-dev` (Android 37, x86_64, SwiftShader, KVM), debug-сборка `app-debug.apk` (101 МБ).
- Сервер: `https://audiobook.grakovne.org` (Audiobookshelf). Измерения API — прямыми запросами; логин в приложении выполнен через UI. Пароль в отчёт не включён.
- Статус находки везде: «подтверждено измерением» или «выведено из кода».
- Повторяемая база измерений API (время от хоста эмулятора/CI-машины, RTT сервера ~0,3–0,6 с на запрос):

| Эндпоинт | Размер | ETag |
|---|---|---|
| `POST /login` | 193 958 Б | есть |
| `GET /api/me` | 192 017 Б (358 `mediaProgress`, 70 bookmarks) | есть |
| `GET /api/libraries` | 2 091 Б | есть |
| `GET /api/libraries/{id}?include=filterdata` | 9 805 Б | есть |
| `GET /api/libraries/{id}/personalized` | 66 593 Б | есть |
| `GET /api/libraries/{id}/items?limit=20&minified=1` | 49 781 Б | есть |
| `GET /api/libraries/{id}/items?limit=20` (без `minified`) | 49 782 Б | есть |
| `GET /api/libraries/{id}/playlists` | 41 677 Б (1 плейлист, 1 элемент) | есть |
| `GET /api/items/{id}` (аудиокнига, 40 глав) | 57 583 Б | есть |
| `GET /api/items/{id}` (подкаст) | 206 286 Б | есть |
| `GET /api/libraries/{id}/search?q=а&limit=20` | **4 407 107 Б** | есть |
| `GET /api/items/{id}/cover?raw=1` | 34 394 Б, 415×415 | есть |
| `GET /api/items/{id}/cover?width=64` | 2 351 Б, 64×64 | нет |
| `GET /api/items/{id}/cover?width=200` | 12 308 Б, 200×200 | нет |

Все измеренные GET-ы отвечают на `If-None-Match` кодом `304` с пустым телом (проверено для `/api/libraries`, `/items`, `/api/me`).

## Резюме — топ-10

1. **Поиск скачивает мегабайты и десятки запросов на каждый запрос** — ответ сервера 4,4 МБ при `limit=20`, а клиент дополнительно тянет все книги каждого автора из ответа (`LibraryAudiobookshelfChannel.kt:255-310`). Подтверждено измерением.
2. **Открытие книги тянет лишнее**: деталка + прогресс + *все* плейлисты библиотеки (41,7 КБ) без ленивости; для подкастов вместо `/api/me/progress/{id}` тянется весь `/api/me` (192 КБ, 358 прогрессов). Подтверждено измерением.
3. **Обложки всегда в исходном размере**: ни один `ImageRequest` не задаёт `.size()`, `BookCover` явно ставит `Size.ORIGINAL`, а `fetchBookCover` вызывается без `width` — сервер отдаёт raw-файл. 64px-версия в 15 раз меньше. Подтверждено измерением размеров.
4. **Холодный старт тянет весь плеер**: все 11 `RunningComponent` конструктивно создают `@Singleton ExoPlayer` и его окружение до первого кадра. Измерено: cold start 2090 мс на эмуляторе, инициализация ExoPlayer ~1,1 с после старта процесса.
5. **Нет дискового HTTP-кэша; `ConditionalCache` — только память на 32 записи**. Страницы библиотеки вытесняют полезные записи (плейлисты, `/api/me`), хотя сервер отдаёт ETag везде и честно отвечает 304. Подтверждено измерением.
6. **Групповые обложки (серии): безлимитная параллельность + все битмапы в памяти**. `GroupCoverProvider` запускает `async` на каждую книгу серии, `GroupCoverComposer` декодирует все во full-size одновременно. Выведено из кода.
7. **Синхронизация прогресса: 5-секундный тикер у начала/конца + Room-запись на каждую синхронизацию**. При прослушивании «по кругу» это 12 запросов/мин + upsert; офлайн-повтор без WorkManager, только экспоненциальный backoff до 5 мин в живом процессе. Выведено из кода.
8. **Закачка книг строго последовательная, без resume/retry**: один файл за раз, `execute()` без `Range`, буфер 8 КБ, параллельные задачи без лимита. Выведено из кода.
9. **Логин/поиск по host: `fetchAuthMethods`/`SchemeResolver` на каждый символ, без debounce**; блокирующий `execute()` внутри `withContext(IO)` не прерывается отменой корутины. Наблюдалось в logcat при ручном вводе.
10. **`ExternalCoverProvider` блокирует вызывающий поток через `runBlocking`** на промахе кэша: сеть + размытие full-size битмапа в потоке artwork-провайдера. Выведено из кода.

## Находки по разделам

### Память

#### 1. Групповая обложка: N параллельных загрузок и N full-size битмапов
- Серьёзность: **критично** (риск OOM на длинных сериях)
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/cache/temporary/GroupCoverProvider.kt:57-74`; `app/src/main/kotlin/org/grakovne/lissen/content/cache/common/GroupCoverComposer.kt:22-36`; `app/src/main/kotlin/org/grakovne/lissen/ui/screens/library/composables/SeriesComposable.kt:46`; `app/src/main/kotlin/org/grakovne/lissen/content/cache/persistent/api/CachedBookRepository.kt:222` (coverItemIds = все члены серии).
- Что происходит: при появлении серии в библиотеке Coil запрашивает групповую обложку. `cache()` делает `coverItemIds.map { async { mediaProvider.fetchBookCover(it) } }.awaitAll()` без семафора, а `composer.compose()` декодирует *все* файлы через `BitmapFactory.decodeFile` без downsampling и держит все битмапы одновременно, пока рисует кадр `cardSize + step*(n-1)`. Серия на 30 книг = 30 одновременных запросов (каждый — сеть + `withBlur` + копия файла) и 30 битмапов в куче. Сценарий: библиотека с длинными сериями, прокрутка списка авторов/серий.
- Доказательство: фрагменты выше; в коде нет ни `Semaphore`, ни `inSampleSize`, ни усечения списка (усечение до 3 есть только в `ExternalCoverProvider.kt:44`, для media session). Статус: **выведено из кода, не измерено** (на тестовом сервере серии короткие).
- Исправление: брать первые 3–4 обложки (как в ExternalCoverProvider), ограничить параллелизм семафором 3, декодировать с `inSampleSize` до ~256 px. Сложность: низкая.

#### 2. Обложки в исходном размере: сеть, декодирование, memory cache
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/ui/screens/player/composable/TrackDetailsComposable.kt:48-55` (`.size(Size.ORIGINAL)`); остальные `ImageRequest` без `.size()` — `BookComposable.kt:85-91`, `MiniPlayerComposable.kt:163-170`, `AuthorComposable.kt:39-44`, `BookCoverCarousel.kt:104-110`; `app/src/main/kotlin/org/grakovne/lissen/content/LissenMediaProvider.kt:141-147` (`fetchBookCover(bookId)` без `width`); `app/src/main/kotlin/org/grakovne/lissen/channel/audiobookshelf/common/api/AudioBookshelfRepository.kt:316-330` (ветка `width == null` → raw).
- Что происходит: сервер умеет отдавать `?width=N` (измерено: 64 px — 2 351 Б против 34 394 Б raw, 415×415). Клиент никогда не запрашивает уменьшенный вариант и не задаёт Coil размер декодирования, поэтому каждая видимая обложка — это исходный файл с сервера + full-size битмап в Coil memory cache. На этой библиотеке обложки мелкие (34 КБ), на библиотеках с 1500×1500 обложками эффект кратен.
- Статус: **подтверждено измерением** (размеры/габариты с сервера); влияние на memory cache — выведено из кода (Coil 3 без явного size не имеет цели декодирования от layout).
- Исправление: пробросить `width` по месту отображения (64/128/512 px) через `MediaChannel.fetchBookCover`, добавить `.size(...)` в `ImageRequest`. Сложность: низкая/средняя (касается ~8 мест).

#### 3. `withBlur`: full-size битмап + PNG quality 100
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/cache/common/ImageBlur.kt:41,49,68` (`decodeFile` без `inSampleSize`, `createBitmap(size, size, RGB_565)`, `compress(PNG, 100, …)`).
- Что происходит: неквадратная обложка при первом кэшировании декодируется целиком, затем строится квадрат `max(w,h)` и пишется PNG с качеством 100. Это разовый пиковый расход памяти на каждую обложку, плюс крупный файл в `cacheDir`. В сочетании с п. 1 (все обложки серии) пики суммируются.
- Статус: **выведено из кода, не измерено**.
- Исправление: downsample до ~512 px до размытия, PNG quality 90 или WebP. Сложность: низкая.

#### 4. Карты мьютексов кэша обложек никогда не очищаются
- Серьёзность: **мелочь**
- Где: `CachedCoverProvider.kt:27,43` и `GroupCoverProvider.kt:29,36` (`ConcurrentHashMap<String, Mutex>`, `computeIfAbsent`, удаления нет).
- Что происходит: по одному `Mutex` на каждую уникальную книгу/группу за жизнь процесса. Растёт неограниченно, но медленно (килобайты на тысячу книг) и не удерживает битмапы/файлы. Сценарий заметен только при очень длинной сессии.
- Статус: **выведено из кода**.
- Исправление: `remove` после `withLock` или `StripedExecutor`-подобная схема. Сложность: низкая.

#### 5. Синглтон-скоупы без отмены (формально — утечка, фактически — by design)
- Серьёзность: **мелочь**
- Где: `CoroutineScope(SupervisorJob() + …)` без `cancel()` — `AutoSkipService.kt:41`, `PlaybackEnhancerService.kt:38`, `SleepTimerFadeService.kt:34`, `MediaRepository.kt:51`, `MediaLibrarySessionCallback.kt:66`, `OfflineSessionSyncService.kt:40-46`, `ContentAutoCachingService.kt:46-52`, `PlayerWidgetStateService.kt:42-48`, `CachedBookmarkProvider.kt:24`, `ContinuePlaybackShortcut.kt:29`; `MainScope()` в `PlaybackSynchronizationService.kt:43` (отменяется только `cancelChildren()` в `PlaybackService.onDestroy`, сам scope — нет).
- Что происходит: все эти объекты `@Singleton`, а `ExoPlayer` тоже `@Singleton` (`MediaModule.kt:61-63`) и никогда не `release()`-ится (`PlaybackService.onDestroy` только `haltPlayback`). Листенеры регистрируются один раз в `onCreate()` и не дублируются, поэтому утечки в обычном сценарии нет. Риск — только если плеер когда-нибудь начнут пересоздавать: все листенеры/коллекторы будут висеть на старом экземпляре.
- Статус: **выведено из кода**.
- Исправление: не обязательно; при рефакторинге плеера — централизованный shutdown. Сложность: средняя.

#### 6. `PlayerWidgetStateService`: обложка запрашивается на каждое изменение главы
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/widget/PlayerWidgetStateService.kt:50-63,70-91,96-111`.
- Что происходит: `combine(playingBook, isPlaying, currentChapterIndex, lastPlayingItemFlow)` с `provideState()` внутри трансформации; тот вызывает `provideCover()`, который при смене книги ходит в сеть (кэш — одна запись `coverCache`, без инвалидации). Каждый переход главы = пересборка всех трёх виджетов (`updateAppWidgetState` + `widget.update`) даже если виджеты не установлены на рабочем столе — `getGlanceIds` вернёт пустой список, но `provideCover` уже выполнен.
- Статус: **выведено из кода, не измерено**.
- Исправление: вынести `provideCover` из combine-трансформации, кэшировать по книге с проверкой файла, пропускать обновление, если `getGlanceIds` пусто для всех трёх. Сложность: низкая.

### UI и фризы

#### 7. Холодный старт: весь плеер поднимается в `Application.onCreate`
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/LissenApplication.kt:47-55` (`runningComponents.forEach { it.onCreate() }`); 11 компонентов — `playback/*`, `playback/service/*`, `content/cache/persistent/ContentAutoCachingService.kt:54-68`, `widget/PlayerWidgetStateService.kt:50-63`, `shortcuts/ContinuePlaybackShortcut.kt:31-39`, `common/NetworkService.kt:35-37`.
- Что происходит: конструкторы этих синглтонов тянут `@Singleton ExoPlayer` (`MediaModule.kt:63-112`), `MediaSessionConnection` (биндинг `MediaController`), `PlaybackEnhancerService` сразу вешает `LoudnessEnhancer` и запускает три коллектора потоков, `ContentAutoCachingService`/`PlayerWidgetStateService` — свои combine-циклы. Всё это — до первого кадра.
- Доказательство: измерено на эмуляторе: `am start -W` → `TotalTime: 2090` мс (cold), в logcat `ExoPlayerImpl: Init` в 1,1 с после старта процесса; PSS сразу после логина 152 МБ, в библиотеке 210 МБ, RSS ~360 МБ (debug + SwiftShader, на реальном устройстве будет ниже, но порядок работ тот же).
- Статус: **подтверждено измерением** (время/память на эмуляторе).
- Исправление: разделить компоненты на «нужны при старте» (NetworkService) и «плеерные» — создавать `ExoPlayer` лениво при первой команде воспроизведения, а `RunningComponent` плеера запускать из `PlaybackService`, не из `Application`. Сложность: средняя/высокая.

#### 8. Первый кадр: «Skipped 49 frames / Davey 933 мс»
- Серьёзность: **мелочь** (вероятно, артефакт эмулятора)
- Где: logcat первого запуска, `VRI[AppActivity]` / первый `PerformTraversals`.
- Что происходит: при первой композиции на SwiftShader зафиксировано 49 пропущенных кадров и один кадр 933 мс. На debug-сборке и программном GL это ожидаемо; доказать, что это работа приложения, а не эмулятора, нельзя без профилирования на устройстве.
- Статус: **подтверждено измерением, но не атрибутировано** (см. раздел «Что не удалось проверить»).
- Исправление: профилировать `am profile`/Macrobenchmark на реальном устройстве; не трогать вслепую.

#### 9. `LibraryScreen`: позиционные ключи LazyGrid
- Серьёзность: **мелочь**
- Где: `app/src/main/kotlin/org/grakovne/lissen/ui/screens/library/LibraryScreen.kt:592` (`key = { "library_item_${from + it}" }`).
- Что происходит: при перегруппировке/сортировке слоты переиспользуются по позиции, а не по `entry.id`. `remember(coverItemId)` внутри `LibraryItemRowComposable` пересоздаётся корректно (ключ меняется), но состояние слотов/анимации и scroll-позиция группы привязаны к индексу. Сценарий: смена группировки или сортировки в открытом списке.
- Статус: **выведено из кода**.
- Исправление: ключ по стабильному id записи (`Book.id`, `SeriesEntry.id`, …). Сложность: низкая.

#### 10. `LibraryScreen.LaunchedEffect(Unit)`: запрос с пустым `libraryId`
- Серьёзность: **мелочь**
- Где: `LibraryScreen.kt:134-135,280-311` (`currentLibraryId` инициализируется `""`, затем `cachingModelView.fetchLatestUpdate(currentLibraryId)`).
- Что происходит: первый проход делает Room-запрос `MAX(mp.lastUpdate) WHERE libraryId = ''` и сравнивает с `0L`, после чего всё равно идёт `refreshLibraryContent`. Лишняя одна БД-операция и лишний fetch библиотек в ветке `else`.
- Статус: **выведено из кода**.
- Исправление: инициализировать из `settingsViewModel.fetchPreferredLibraryId()` до проверки. Сложность: низкая.

#### 11. `TrackControl`/`MiniPlayer` — поллинг позиции 500 мс (проверено, в целом хорошо)
- Серьёзность: **не находка**
- Где: `MediaRepository.kt:110-116,591-592` (`ProgressPoller`, `PROGRESS_UPDATE_INTERVAL_MS = 500`), `TrackControlComposable.kt:75-79`, `MiniPlayerComposable.kt:245-269` (`PlaybackProgressButton` изолирован).
- Что происходит: позиция обновляется 2 раза в секунду, но StateFlow-потребители изолированы в листовых composable; `PlayerScreen`/`LibraryScreen` позицию напрямую не собирают. Дополнительно проверено: за 20 с idle в плеере — 0 лишних запросов обложек и 0 синхронизаций.

### Сеть

#### 12. Поиск: 4,4 МБ и фан-аут по авторам на каждый запрос
- Серьёзность: **критично**
- Где: `app/src/main/kotlin/org/grakovne/lissen/channel/audiobookshelf/library/LibraryAudiobookshelfChannel.kt:250-310` (`searchBooks`); `app/src/main/kotlin/org/grakovne/lissen/ui/screens/library/paging/LibrarySearchPagingSource.kt:19-38`; debounce 300 мс — `LibraryViewModel.kt:237`.
- Что происходит: `searchBooks` сначала получает от сервера ответ с полными `libraryItems` каждого автора/серии (измерено: запрос `q=а, limit=20` → 4 407 107 Б, 20 книг + 20 авторов + 11 серий), а затем *дополнительно* для каждого автора делает `fetchAuthorItems` (семафор 3), а для серий — батч-запрос. `LibrarySearchPagingSource` возвращает всё это одной страницей без `prevKey/nextKey`. Сценарий: любой ввод в поиске после паузы 300 мс — мегабайты и десятки запросов, JSON-парсинг на фоне прокрутки.
- Статус: **подтверждено измерением** (размер ответа); фан-аут — из кода.
- Исправление: сначала отдавать только секцию `book` (уже ограничена `limit`), авторов/серии подгружать лениво при раскрытии; поднять debounce до 500 мс. Сложность: средняя.

#### 13. Открытие книги: лишние запросы плейлистов и `/api/me`
- Серьёзность: **важно**
- Где: `LibraryAudiobookshelfChannel.kt:362-376` (`fetchBook` = книга + `fetchLibraryItemProgress` + `fetchItemPlaylists`); `PodcastAudiobookshelfChannel.kt:134-163` (`fetchUserInfoResponse()` = `/api/me`, затем локальная фильтрация по `libraryItemId`); `AudiobookshelfChannel.kt:126-162` (`fetchItemPlaylists` тянет все плейлисты; `fetchRecentListenedBooks` — `/api/me` + personalized, последовательно).
- Что происходит: при каждом открытии книги клиент скачивает список *всех* плейлистов библиотеки (измерено 41 677 Б при одном плейлисте) только чтобы отфильтровать те, что содержат эту книгу; подкаст дополнительно скачивает весь `/api/me` (192 017 Б, 358 прогрессов) ради прогресса одного подкаста, хотя в API есть точечный `GET api/me/progress/{itemId}` (`AudiobookshelfApiClient.kt:65-68`, используется только библиотечным каналом). `ConditionalCache` смягчает повторные вызовы, но только пока запись не вытеснилась из 32 записей.
- Статус: **подтверждено измерением** (размеры); цепочка запросов — из кода.
- Исправление: плейлисты — лениво (при открытии деталей книги) и кэшировать на время сессии; подкасты — использовать `fetchLibraryItemProgress` по аналогии с библиотекой. Сложность: низкая/средняя.

#### 14. Нет дискового HTTP-кэша; `ConditionalCache` — 32 записи в памяти
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/channel/common/OkHttpClient.kt:17-42` (нет `.cache()`); `app/src/main/kotlin/org/grakovne/lissen/channel/audiobookshelf/common/api/ConditionalCache.kt:31,59-63` (`LruCache`, `DEFAULT_MAX_ENTRIES = 32`); список `Cacheable` — `AudiobookshelfApiClient.kt`.
- Что происходит: сервер отдаёт `ETag` на всех измеренных эндпоинтах и отвечает `304` на `If-None-Match`, но механизм работает только для помеченных `Cacheable` вызовов и только пока запись в памяти. Прокрутка библиотеки (20 книг/страницу, каждая страница — отдельная запись) быстро вытесняет плейлисты и `/api/me`, и следующий заход качает их целиком. Не помечены `Cacheable`: `fetchLibraryItemProgress`, поиск, `fetchLibraryItemsBatch`, `fetchServerStatus`, обложки.
- Статус: **подтверждено измерением** (ETag/304 с сервера).
- Исправление: добавить `OkHttp Cache` (диск, ~10–20 МБ) для GET-ов, поднять лимит `ConditionalCache` или сделать размерно-осознанным (не хранить страницы как эквивалент маленьких ответов). Сложность: низкая/средняя.

#### 15. `fetchLibraries`/`fetchLibraryItems` с `minified=1` — эффект не подтверждён
- Серьёзность: **мелочь** (информация, а не баг)
- Где: `AudiobookshelfApiClient.kt:95-106`.
- Что происходит: измерено на тестовом сервере: страница 20 книг с `minified=1` — 49 781 Б, без — 49 782 Б. Параметр на этой версии сервера ничего не экономит. Это не дефект клиента, но рассчитывать на него при оценке трафика нельзя.
- Статус: **подтверждено измерением**.

#### 16. OkHttp: таймауты 20/120/120 с, без `callTimeout`
- Серьёзность: **умеренно**
- Где: `OkHttpClient.kt:38-41`.
- Что происходит: POST синхронизации прогресса при «повисшем» сервере может держать корутину до 120 с; `CoalescingRunner` держит `Mutex` на всё время `drain`, поэтому одна висящая синхронизация блокирует последующие. Пул соединений, ретраи (`retryOnConnectionFailure` по умолчанию) и логирование (`Level.NONE`) настроены приемлемо; `OkHttpClient` кэшируется в `AudioBookShelfApiService.kt:120-140` и `LissenDataSourceFactory.kt:47-62` — новых клиентов на каждый вызов нет (это проверено и в порядке).
- Статус: **выведено из кода**.
- Исправление: `callTimeout(30, SECONDS)` для API-клиента, отдельный короткий таймаут для sync-эндпоинтов. Сложность: низкая.

#### 17. `getClients()`: JSON-парсинг prefs на каждый запрос, дублирование, утечка старых клиентов
- Серьёзность: **мелочь**
- Где: `AudioBookShelfApiService.kt:120-167` (`resolveHost()` + `fetchRequestHeaders()` до `synchronized`, затем `createClients` парсит заголовки повторно); `AudiobookshelfHostProvider.kt:81-85` (`probeKey()` → `getLocalUrls()` — Moshi-парсинг на каждый запрос); `ConnectionPreferences.kt:40-58`.
- Что происходит: даже при попадании в `clientCache` каждый `makeRequest` заново парсит JSON пользовательских заголовков и локальных URL в SharedPreferences. При смене конфигурации старый `OkHttpClient` выбрасывается без `shutdown()`. Сеть при этом не трогается, пока решение кэшировано (проверено).
- Статус: **выведено из кода**.
- Исправление: кэшировать распарсенный конфиг в `ConnectionPreferences`/`RequestHeadersProvider` с инвалидацией по слушателю; вызывать `oldClient.dispatcher.executorService.shutdown()` при замене. Сложность: низкая.

#### 18. Логин: `fetchAuthMethods` на каждый символ, без debounce
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/viewmodel/LoginViewModel.kt:54-82` (`updateAuthData` без debounce; отмена предыдущего job); `app/src/main/kotlin/org/grakovne/lissen/channel/audiobookshelf/common/api/AudiobookshelfAuthService.kt:104-150` (`fetchAuthMethods` — `withContext(IO)` + блокирующий `client.newCall(request).execute()`); `SchemeResolver.kt:39-49` (для адресов без схемы — два `RouteProbe.answer`, таймаут до 10 с).
- Что происходит: каждый введённый символ запускает резолвинг + HTTP-запрос `status`. Отмена корутины не прерывает уже ушедший блокирующий `execute()` — запросы накапливаются и логируются (наблюдалось в logcat при ручном вводе: `RouteProbe$answer: Address https://ht is not answering`, `Unable to resolve host "audiobook.grakovne.orggrakovne"` — ввод шёл в поле host, но эффект тот же: запрос на каждый символ). Дополнительно `login` сам по себе тянет 193 958 Б (в ответе — весь профиль пользователя с прогрессом, хотя `LoggedUserResponse` использует только `user.token/accessToken/refreshToken/username`).
- Статус: **подтверждено измерением** (размер логина) + **наблюдено в logcat**.
- Исправление: debounce 500–800 мс, запрос только при «похожем на URL» вводе, перевести `fetchAuthMethods` на suspend-клиент с отменой. Сложность: низкая/средняя.

### CPU, батарея, фон

#### 19. Синхронизация прогресса: тикер 5 с у начала/конца + Room на каждую синхронизацию
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/playback/service/PlaybackSynchronizationService.kt:191-207,422-439` (тикер `chooseSyncInterval`: 45 000 мс в середине, 5 000 мс в первые/последние 90 с; `handleSyncEvent` запускает `runSync()` на каждое событие плеера); `app/src/main/kotlin/org/grakovne/lissen/content/LissenMediaProvider.kt:100-130` (`syncProgress` → `localCacheRepository.syncProgress` → `upsertMediaProgress` на каждую синхронизацию, до отправки на сервер).
- Что происходит: в первые/последние 90 с каждого файла — до 12 сетевых POST/мин плюс 12 Room-upsert/мин; в середине — 1 POST/45 с. Плюс `runSync()` вызывается и по событиям (переход, isPlaying), `CoalescingRunner` сглаживает только pending, но не сами запуски. Офлайн-сессии уезжают только через `OfflineSessionSyncService` с backoff 5 с → 5 мин, без WorkManager: при убийстве процесса очередь не догонится до следующего запуска/ foreground-события.
- Статус: **выведено из кода** (интервалы, счётчики).
- Исправление: единый 30–45 с интервал (убрать 5-секундный режим или сделать его только для UI), писать прогресс в Room не чаще раза в 15–30 с, офлайн-синхронизацию вынести в `WorkManager` с сетевыми ограничениями. Сложность: средняя.

#### 20. `OfflineSessionSyncService`: повтор «пока онлайн», без WorkManager
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/playback/service/OfflineSessionSyncService.kt:48-82,141-148`.
- Что происходит: `retryUntilSettled()` крутится, пока `attemptUpload()` возвращает true, с экспоненциальным backoff до 5 мин; цикл живёт только пока процесс жив и `canUpload` true. При потере сети `collectLatest` отменяет — это корректно, но при `InternalError` (`isTransient`) повтор идёт бесконечно до сетевого события, а не до успеха/постоянной ошибки. Батарея: в фоне, при включённом Wi-Fi, цикл может держать процесс активным часами при постоянно падающем сервере.
- Статус: **выведено из кода**.
- Исправление: лимит попыток (например, 5) + `WorkManager` с `NetworkType.CONNECTED` и backoff; `InternalError` — только с лимитом. Сложность: средняя.

#### 21. Закачка: строго последовательно, без resume и retry
- Серьёзность: **важно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/cache/persistent/ContentCachingManager.kt:186-252` (`cacheBookMedia`: файлы по одному, `client.newCall(request).execute()`, без `Range`, без повторной попытки при IOException/неуспехе); `app/src/main/kotlin/org/grakovne/lissen/common/InputStreamExtension.kt:7-20` (буфер 8 КБ); `ContentCachingService.kt:115-121` (не-sequential задачи запускаются параллельно без лимита).
- Что происходит: книга из 40 файлов скачивается одним потоком; обрыв на файле №30 — вся закачка в `Error`, уже скачанные файлы остаются, но повтор начнётся с первого пропущенного файла только после ручного/авто-повтора, и без докачки внутри файла. Параллельные (не-sequential) задачи не ограничены семафором — пользователь может навалить несколько книг и получить N одновременных загрузок.
- Статус: **выведено из кода, не измерено**.
- Исправление: `Range`-докачка по `.tmp`, повтор с backoff, семафор 2–3 параллельных файлов/задач, буфер 64 КБ. Сложность: средняя.

#### 22. `PlaybackNavigationService`: `File.exists()` на каждом переходе
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/playback/service/PlaybackNavigationService.kt:56-83,89-147` (`isTrackAvailable` → `provideFileUri` → `CachedBookRepository.provideFileUri` + `LocalCacheRepository.kt:36-42` `.exists()`); `findAvailableTrackIndex` сканирует все элементы очереди.
- Что происходит: при каждом `onPositionDiscontinuity`, если текущий трек «недоступен», выполняется линейный скан очереди с синхронной проверкой файлов на диске для каждого клипа. Для книги на 40 глав это до 40+ stat-вызовов в callback-потоке плеера. В норме (доступный трек) проверка — одна, что приемлемо.
- Статус: **выведено из кода**.
- Исправление: кэшировать доступность файла на время подготовки очереди, проверять только соседние элементы. Сложность: низкая.

#### 23. `ContentAutoCachingService`: сетевой запрос на смену главы при `libraryType == null`
- Серьёзность: **мелочь**
- Где: `ContentAutoCachingService.kt:54-68,84-92` (combine по `playingBook/isPlaying/currentChapterIndex`, при `playingItem.libraryType == null` — `fetchLibraries()`).
- Что происходит: если у проигрываемого элемента нет `libraryType`, каждый переход главы вызывает `fetchLibraries()` (смягчено `ConditionalCache`, но на промахе — сеть). В норме `libraryType` проставляется при `fetchBook`, поэтому сценарий редкий.
- Статус: **выведено из кода**.

### База и диск

#### 24. Отсутствующие индексы
- Серьёзность: **мелочь**
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/cache/persistent/entity/CachedBookEntity.kt:47-50` (индексы только `libraryId`, `seriesId`); `dao/CachedBookDao.kt:203-213` (`ORDER BY media_progress.lastUpdate DESC LIMIT 10`), `231-243` (`ORDER BY title ASC`).
- Что происходит: `fetchRecentlyListenedCachedBooks` сортирует все кэшированные книги без индекса по `lastUpdate`; `fetchCachedItems` сортирует по `title` без индекса. Объём — только скачанные книги, поэтому эффект ограничен, но при нескольких сотнях скачанных книг это полный скан+сортировка на каждую страницу.
- Статус: **выведено из кода** (схема `app/schemas/.../26.json` подтверждает отсутствие индексов).
- Исправление: `Index(value=["lastUpdate"])` на `media_progress`, `Index(value=["title"])` на `detailed_books`. Сложность: низкая (миграция).

#### 25. `upsertCachedBook`: O(n·m) и полный reload книги при каждом кэшировании
- Серьёзность: **умеренно**
- Где: `CachedBookDao.kt:33-172` (`fetchCachedBook(book.id)` внутри транзакции, затем `fetchedChapters.any {…}` / `cachedBookChapters.any {…}` / `droppedChapters.any {…}` для каждой главы — строки 100-112).
- Что происходит: при завершении закачки книги с N глав выполняется O(N²) сравнений и полный reload всех relations книги, затем delete+insert всех файлов/глав/жанров/плейлистов. Для подкаста с сотнями эпизодов это заметная пауза в фоне (не на UI-потоке, но блокирует завершение кэширования и держит транзакцию).
- Статус: **выведено из кода**.
- Исправление: перевести три списка в `Set`, использовать `toSet()`; не пересчитывать доступность глав, которых не тронули. Сложность: низкая.

#### 26. `fetchLibraryGrouped`: все члены каждой серии на странице
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/cache/persistent/api/CachedBookRepository.kt:199-215` (`fetchBooksBySeriesIds(ids)` для всех серий страницы, сортировка членов `sortedBy { it.id }`).
- Что происходит: при группировке по сериям клиент запрашивает *все* книги каждой серии на странице (а не метаданные), чтобы построить заголовки. Страница из 20 серий по 20 книг — 400 строк вместо 20. Сортировка по `id`, а не по порядковому номеру серии — дополнительно подозрительно с точки зрения корректности, но здесь речь о трафике БД.
- Статус: **выведено из кода**.
- Исправление: отдельный лёгкий запрос только `id/title/author` первого члена серии; порядок — по `sequence`. Сложность: средняя.

#### 27. Двойной запрос на каждую страницу локальной библиотеки
- Серьёзность: **мелочь**
- Где: `LocalCacheRepository.kt:115-141` (`fetchBooks` + `countBooks`); `LocalCacheRepository.kt:143-207` (`fetchLibrary` для группировок — один запрос, но `fetchBooks` — два).
- Что происходит: каждая страница пагинации делает два SQL-запроса вместо одного с `COUNT(*) OVER()`. Дешево относительно сети, но удваивает работу при прокрутке локальной библиотеки.
- Статус: **выведено из кода**.

### Прочее

#### 28. `ExternalCoverProvider.runBlocking` на промахе кэша
- Серьёзность: **умеренно**
- Где: `app/src/main/kotlin/org/grakovne/lissen/content/ExternalCoverProvider.kt:88-114`.
- Что происходит: `openAssetFile` (синхронный API `FileProvider`) при промахе кэша блокирует вызывающий поток (`runBlocking(Dispatchers.IO)`) на сеть + размытие. Вызывается из media session/ExoPlayer при загрузке artwork и из виджетов. Кэш промахивается один раз на книгу, поэтому фризы редки, но поток плеера на это время стоит.
- Статус: **выведено из кода**.

#### 29. `LissenDataSourceFactory`: проверка конфига на каждый `createDataSource`
- Серьёзность: **мелочь**
- Где: `app/src/main/kotlin/org/grakovne/lissen/playback/service/LissenDataSourceFactory.kt:47-62` (`currentFactories` парсит заголовки prefs на каждый вызов, сравнивает `UpstreamConfig`).
- Что происходит: ExoPlayer вызывает `createDataSource` на каждый файл/перезапуск; при совпадении конфига возвращается кэшированная фабрика (проверено — новых OkHttp-клиентов не создаётся), но парсинг JSON prefs повторяется. Видно в logcat как `RequestHeadersProvider: Request headers: count=1` на каждый резолв файла.
- Статус: **подтверждено измерением** (logcat) + выведено из кода.

#### 30. Нет `WorkManager` вообще; фон — только foreground service и живые корутины
- Серьёзность: **умеренно**
- Где: `app/build.gradle.kts` (нет зависимости `work-runtime`); `ContentCachingService` (foreground service), `OfflineSessionSyncService` (живой singleton-scope).
- Что происходит: закачка и офлайн-синхронизация зависят от того, что процесс жив. `ContentCachingService` корректно останавливается при `onTimeout`/`finish`, `START_STICKY` у `PlaybackService` — допустимо для плеера. Но «доскачать после перезапуска системы» и «дослать офлайн-сессии при появлении сети без запуска приложения» не покрыты.
- Статус: **выведено из кода**.

## Что проверено и оказалось в порядке

- **Room на main thread**: нет `allowMainThreadQueries`; все DAO — `suspend`/Flow; индексы есть на `libraryId`, `seriesId`, `bookId`, `genre`, `playlistId`, `libraryItemId`, `createdAt`. `LocalCacheModule.kt:23-59` — миграции 1→26 зарегистрированы все.
- **Кэширование прогресса/сессий**: `ConditionalCache` реально работает — `SafeApiCall.kt:19-91` обрабатывает `304`, сервер отвечает `304` (измерено). `SessionPreferences` кэширует расшифрованные токены через `CachedValue` (расшифровка один раз, не на каждый запрос).
- **Пагинация**: `LibraryViewModel.kt:65-109` — `Pager` с `cachedIn(viewModelScope)`, `pageSize=20`, `prefetchDistance=20`; `getPager()` возвращает кэшированные flow, а не создаёт новый Pager на рекомпозицию. Поиск — debounce 300 мс + `flatMapLatest`.
- **Плеер**: `MediaModule.kt:53-57` — `SimpleCache` с `LeastRecentlyUsedCacheEvictor` и динамическим лимитом (max 128 МБ, минимум 10 МБ, держать свободно 20 МБ); `LissenDataSourceFactory` — `CacheDataSource` с fallback на локальный файл при сетевой ошибке (с докачкой по offset). `ProgressPoller` останавливается при паузе/ошибке (`MediaRepository.kt:129-133,150-157`).
- **Листенеры**: `PlaybackTimer` снимает свой листенер в `stopTimer()`, `expiryListener` сам снимается; `PlaybackEnhancerService.audioSessionIds()` — `callbackFlow` с `awaitClose { removeListener }`; `MediaLibrarySessionCallback.observeMediaButtons` — коллектор в scope сервиса, отменяется в `onDestroy` сервиса. Дублирования регистрации при пересоздании не найдено.
- **Сеть**: `OkHttpClient` кэшируется (см. п. 16); `RouteProbe` кэширует свой клиент и сериализует пробы через `Mutex`; `AudiobookshelfHostProvider` кэширует решение по `networkGeneration`+маршрутам. `AudioBookshelfRepository.writeBounded` стримит обложки чанками по 64 КБ с проверкой свободного места — ранее существовавшая OOM-проблема (см. `CoverOomReproTest`) закрыта.
- **UI**: `MiniPlayer` и `TrackControl` изолированы по StateFlow-потребителям; `BookComposable`/`MiniPlayerComposable` используют `remember(coverItemId)` для `ImageRequest`; `LibraryScreen` использует `derivedStateOf` для `gridExpansion`/`isPlaceholderRequired`. `LazyVerticalGrid` — `items(..., key=…)` (ключ позиционный, см. п. 9, но key есть).
- **Тесты**: `./gradlew :app:testDebugUnitTest` (выборочно: `playback.service.*`, `ConditionalCache*`, `content.cache.persistent.api.*`) — **297 тестов, 0 failures**. Полный прогон был `UP-TO-DATE` из кэша, поэтому цифры относятся к выборочному `--rerun-tasks`.
- **Секреты в коде**: `LissenApplication.kt:79-86` — базовый логин/пароль ACRA захардкожены в исходниках (не производительность, но отмечено при чтении). Не трогал.

## Что не удалось проверить

- **Профилирование на реальном устройстве** (Macrobenchmark, Perfetto, `am profile`): только эмулятор с SwiftShader и debug-сборкой — времена первого кадра (Davey 933 мс, «Skipped 49 frames») и PSS 210 МБ не переносятся на релиз. Проверить вручную: `./gradlew :app:assembleRelease`, запуск `androidx.benchmark` или ручной запуск с `adb shell am start -W` и `simpleperf`.
- **Поведение при плохой сети/офлайне и батарея**: нет эмуляции нестабильного соединения (можно через `adb emu network` / airplane-mode + `dumpsys battery`). Проверить: прослушивание при включении/выключении сети, счётчик POST-синхронизаций в logcat (`Trying to sync`), расход батареи за час воспроизведения.
- **Длинные серии/большие обложки**: на тестовом сервере 136 книг, обложки 415×415, серии короткие — OOM-сценарии п. 1 и 2 оценены из кода. Проверить: библиотека с серией 30+ книг и обложками 1500×1500, `adb shell dumpsys meminfo` во время прокрутки.
- **Скролл большой библиотеки (1000+ книг)**: на тестовом сервере 136 книг; плавность прокрутки и prefetch групп (200 мс dwell, семафор 3) не измерялись количественно. Проверить: `gfxinfo framestats` при прокрутке.
- **Закачка большой книги с обрывом сети**: последовательность, отсутствие resume и retry проверены только чтением кода. Проверить: закачка книги 40 файлов с обрывом Wi-Fi на середине, время полного цикла.
- **Инструментированные тесты** (`androidTest`) не запускались: они требуют Hilt-тестового окружения и живого сервера; запускались только unit-тесты. Проверить: `./gradlew :app:connectedDebugAndroidTest` на этом же эмуляторе.
