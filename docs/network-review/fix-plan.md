# План исправлений по отчёту `report.md` (пункты 1, 2, 3, 4, 5)

Статус: выполняется. При компактинге контекста — сначала перечитать этот
файл, потом `git status` / `git log --oneline -5`, потом текущий пункт ниже.
Диагностика и обоснование — `docs/network-review/report.md` и `plan.md`.
Исходное исследование — 2026-12-20, сервер ABS 3.0.0, живой прогон read-only.

## Правила для каждого пункта

1. Один пункт — один коммит. Порядок: фикс → тест → ревью (самопроверка
   по diff + прогон тестов) → примечание в журнале → коммит → пуш.
2. Тест должен падать на старом коде и проходить на новом (проверить:
   откатить фикс локально или читать тест, что он бьёт по старому поведению).
3. Полный набор unit-тестов (`:app:testDebugUnitTest`) и `formatKotlin`
   (kotlinter) перед коммитом каждого пункта. Реальные цифры в журнал.
4. Не расширять скоуп пункта. Посторонние правки — в отдельный коммит/пункт.
5. Ветка: `fix/network-report-items`. Основание: `main` @ `f8272b37`.
6. После всех пяти — финальное ревью по всем фиксам, правки если есть,
   пуш, открытие MR, отчёт пользователю. Пункты 6–8 отчёта (аудио-застывшая
   конфигурация? нет — это пункт 4; в таблице были 8 строк) — в работе только
   перечисленные ниже пять; остальные (403→Unauthorized, ретрай через внешний
   хост) не трогаем.

## Пункты в порядке работы

### 1. Закладки через `/api/me` → `/api/me/bookmarks/{libraryItemId}`

- Файлы: `AudiobookshelfApiClient` (новый метод `fetchBookmarksForItem`),
  `AudioBookshelfRepository.fetchBookmarks(libraryItemId)` (сейчас берёт
  `fetchUserState()` и фильтрует), `AudiobookshelfChannel.fetchBookmarks`.
- Риск: сервер отвечает 404 на неизвестный `itemId` (сейчас — пустой список);
  `CachedBookmarkProvider` при ошибке отдаёт локальные закладки, но не чистит
  «сирот». Решение: в канале/репозитории 404 → `Success(emptyList())`.
- Тест: интеграционный на MockWebServer — запрос идёт на
  `/api/me/bookmarks/{id}`, возвращается только список для этого `id`;
  404 → пустой список; 200 без тела фильтрации.
- Проверка на старом коде: тест на путь `/api/me` не выполняется (старый код
  ходит в `/api/me`).

### 2. Поиск: фан-аут по авторам/сериям без исключения найденных

- Файл: `LibraryAudiobookshelfChannel.searchBooks`.
- Фикс: сначала `byTitle`, собрать известные `id`, затем фан-аут только по
  авторам/сериям, чьи книги ещё не в выдаче; `bySeries` — batch только для
  не известных `id`. `PAGE_SEARCH_SIZE` 50 → 20 в `LibraryViewModel`.
- Риск: порядок выдачи и полнота. Сохранить слияние и сортировку как есть;
  тест на дедупликацию и на то, что автор с уже найденной книгой не запрашивается.
- Тест: MockWebServer/фэйк репозитория — запрос `search` возвращает книгу A
  и автора с книгой A и B; ожидаем: `fetchAuthorItems` вызван, но результат
  не содержит дублей; серии с известными id не уходят в batch.

### 3. `personalized` без `Cacheable`

- Файл: `AudiobookshelfApiClient.fetchPersonalizedFeed` — добавить
  `@Tag cacheable: Cacheable = Cacheable()`.
- Тест: интеграционный на MockWebServer по образцу
  `ConditionalCacheIntegrationTest`: первый запрос 200 + ETag, второй
  шлёт `If-None-Match` и при 304 возвращает сохранённый список.
- Проверка на старом коде: второй запрос без `If-None-Match` → тест падает.

### 4. Аудио: застывшая конфигурация `LissenDataSourceFactory`

- Файл: `LissenDataSourceFactory`. `upstreamFactory`/`defaultFactory` строятся
  один раз (`by lazy`) и захватывают SSL bypass, сертификат и заголовки.
- Фикс: ключ кэша фабрики — снимок конфигурации (`getSslBypass`,
  `getClientCertAlias`, заголовки); при смене конфигурации фабрика
  перестраивается. Перестройка только при создании `DataSource`, а не в
  середине воспроизведения (ExoPlayer запрашивает DataSource при старте
  загрузки чанка; смена mid-playback может оборвать воспроизведение — это
  риск, зафиксировать в отчёте).
- Тест: юнит-тест фабрики с фэйковыми `SessionPreferences`/`ConnectionPreferences`:
  после смены `getSslBypass` следующий `createDataSource()` использует
  новый клиент (проверить через захват аргументов `createOkHttpClient` —
  через счётчик вызовов / mockkConstructor на `OkHttpDataSource.Factory`).
  Если захват неудобен — тест на уровень конфигурации (класс `DataSourceConfig`
  равен/не равен), плюс интеграционный прогон существующих тестов.
- Риск: пересоздание `CacheDataSource.Factory` при каждом `createDataSource()`
  — нет, только при смене конфига.

### 5. `/api/authorize` ради версии → `/status`

- Файлы: `ConnectionSettingsViewModel.refreshConnectionInfo`,
  `AudiobookshelfApiClient` (новый `fetchServerStatus` на `GET status`),
  модель `ServerStatusResponse` (только `serverVersion`).
- Фикс: версия — из `/status` (231 байт, без авторизации); имя — из
  `SessionPreferences.getUsername()`. `fetchConnectionInfo` не удалять,
  оставить как есть (используется только здесь — после фикса может стать
  мёртвым: проверить вызовы и удалить, если не осталось).
- Риск: `/status` недоступен при живом `/api` (прокси) — fallback на
  сохранённую версию, не на `/api/authorize`.
- Тест: юнит-тест ViewModel с моками: при успешном `/status` версия обновлена,
  `fetchConnectionInfo` не вызван; при ошибке `/status` — сохранённая версия
  не затирается.

## Журнал выполнения

- 2026-12-20: план создан. Ветка `fix/network-report-items` — следующий шаг.
- Пункт 1: сделан, `aa8fdcdc`. Тесты: `AudioBookshelfRepositoryIntegrationTest`
  (путь `/api/me/bookmarks/{id}`, 404 → пустой список),
  `ConditionalCacheIntegrationTest` переработан. Полный набор: 1744, 0 failures.
- Пункт 2: сделан, `c3a40d13`. Тесты: `LibraryAudiobookshelfChannelTest`
  (batch только для неизвестных id серий; пропуск batch, если все известны).
  Честное ограничение: сами вызовы `fetchAuthorItems` не сокращаются —
  сервер в поиске отдаёт только id/имя автора. Полный набор: 1746, 0 failures.
- Пункт 3: сделан, `abee0550`. Тест в `ConditionalCacheIntegrationTest`:
  200 + ETag, затем `If-None-Match` и 304. Полный набор: 1747, 0 failures.
- Пункт 4: сделан, `97070583`. Тесты в `LissenDataSourceFactoryTest`
  (существующие тесты того же файла восстановлены после случайной
  перезаписи при создании файла). Полный набор: 1749, 0 failures.
- Пункт 5: сделан, `5ce6d1ba`. Тесты: `ConnectionSettingsViewModelTest`
  (версия из `/status`, ошибка не затирает сохранённую),
  `AudioBookshelfRepositoryIntegrationTest` (путь `/status`).
  Полный набор: 1747, 0 failures (минус 2 удалённых теста конвертера).
- Финальное ревью: дифф `main...HEAD` просмотрен по каждому коммиту,
  полный набор: 1747 тестов, 0 failures, `formatKotlin` чистый.
  Окружение: тесты гоняются с `-x easylauncherDebug` — задача падает на
  `ic_launcher_monochrome.webp` (webp-imageio 0.11.0 против JDK 25) и на
  чистом `main` так же; это не связано с правками.
- MR: открыть по https://github.com/GrakovNe/lissen-android/pull/new/fix/network-report-items
  (в окружении нет `gh` и GitHub-токена, создать через API не удалось).
