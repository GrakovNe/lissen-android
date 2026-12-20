# План ревью сетевого слоя Lissen ↔ Audiobookshelf

Статус: выполняется. При компактинге контекста — сначала перечитать этот файл,
потом `git log --oneline -3`, потом список найденных файлов ниже. Отчёт — в конце,
после шагов 3–5. Код не менять до утверждения отчёта пользователем.

## 0. Контекст и ограничения

- Приложение: `app/src/main/kotlin/org/grakovne/lissen/`, Kotlin, Retrofit 3 + OkHttp 5.5.1,
  Moshi, Media3/ExoPlayer, Coil 3, Hilt. Версии — `gradle/libs.versions.toml`.
- Единственный серверный канал — Audiobookshelf (`channel/audiobookshelf/`).
  Есть второй (нереализованный?) `channel/common/ApiClient.kt` — проверить.
- Живой сервер для проверки: https://audiobook.grakovne.org
  (креды — только из сообщения пользователя 2026-12-20, в файлы/репозиторий
  НЕ записывать; пароль не фиксировать в отчёте).
- Живые запросы — только read-only GET. Никаких POST/PUT/DELETE/синхронизации
  прогресса, закладок, плейлистов и смены паролей без отдельного разрешения.
  Исключение: `/login` (получение токена) — необходим для чтения, это штатная
  операция входа, а не мутация данных.
- Агентов/subagent не использовать: исследование делает только основная сессия.
- Каждый кандидат в отчёт проходит критический фильтр (шаг 4): гипотеза →
  проверка в коде клиента, в коде сервера и, где возможно, живым запросом.
  Не подтвердилось — вычеркнуть, не писать «возможно» в итоговой таблице.

## 1. Что исследовать (три направления)

### 1.1 Скорость работы с сервером

- ETag / условные запросы: `ConditionalCache*`, `Cacheable.kt`, `If-None-Match`,
  серверная поддержка (`server/utils`, роуты), что кэшируется, а что нет,
  инвалидация при смене токена/библиотеки.
- Объём: `limit`, `sort`, `filter`, `expand`, `include` — где тянется «всё»,
  где пагинация реальна (PagingSource), а где `limit=-1` / без лимита;
  дублирующие запросы одного и того же (между viewmodel, sync-сервисами,
  фоновыми задачами); N+1 по книгам/авторам/жанрам.
- Прогресс воспроизведения: частота sync, debounce, очередь, что происходит
  офлайн (OfflineSession*), повторные отправки.
- Обложки/постеры: Coil, `image` URL, кэш, ресайз (`w=`/`h=` параметры ABS),
  повторные загрузки.
- Таймауты, ретраи, интерцепторы: что добавляется к каждому запросу,
  блокирующие вызовы на главном потоке.
- Сжатие: gzip/br, `Accept-Encoding` (OkHttp по умолчанию), серверная поддержка.
- HTTP/2, keep-alive, connection pool: настройки OkHttp в `NetworkModule`.

### 1.2 Устаревшее API

- Все роуты из `AudioBookShelfApiService.kt` сверить с роутами сервера:
  `server/controllers/*`, `server/routers/*`, `server/index.js`.
  Особое внимание: `/api/items/:id`, `/api/items/:id/playback`, `/api/me`,
  `/api/libraries/:id/items`, `/api/search`, `user/statistics`, `collections`,
  `playlists`, `podcast`, `api/auth`, `api/login`, OAuth/PKCE, `/api/session`.
- Какие параметры/поля ответа устарели: `include`, `sort`, `filter`,
  `expanded` vs `expand`, `mediaType`, поля в `BookResponse`/`UserResponse`.
- Новые возможности сервера, которые клиент не использует и которые меняют
  объём/скорость: batch-эндпоинты, `expand=...`, `limit` в поиске, `sortBy`,
  `server-settings`, `api/me` vs `api/users/me`, новые поля прогресса.
- Версия сервера на живом хосте: `/api/server` / `/api/status` — сравнить
  с версией из клона.

### 1.3 Проблемы сетевого кода

- Клиент: OkHttp/Retrofit построение в `NetworkModule.kt` и
  `AudiobookshelfApiClient.kt` — пересборка `Retrofit`/`OkHttpClient` при
  каждой смене URL/токена? Утечки (старые клиенты не закрываются, dispatcher,
  connection pool не переиспользуется)? Один клиент на всё или несколько?
- Хранение токена: DataStore/SharedPreferences/Encrypted? Где читается,
  гонки при refresh/логове.
- `SafeApiCall` / `OperationResult`: как обрабатываются HTTP-ошибки, 401,
  таймауты, разбора ответа; глотание исключений; `runCatching` в опасных местах.
- Модели Moshi: `ignoreUnknown`, дефолты, nullable против required;
  конвертеры `*ResponseConverter.kt` — потери полей, NPE-риски.
- Аутентификация: `Authorization: Bearer` vs `x-abs-token`, логин,
  OAuth/PKCE (`common/oauth/*`, `Pkce.kt`), custom headers, client certificate.
- `RouteProbe.kt`, `SchemeResolver.kt`: как выбирается http/https, что
  пробируется, кэшируется ли результат.
- Обновление токена при 401: есть ли refresh, или только релогин?
- Загрузка аудио: Media3 `OkHttpDataSource` — отдельный клиент, заголовки,
  range-запросы, трансформация/ffmpeg; скачивание (`ContentCachingService`).
- Логирование: `logging-interceptor` — на каком уровне, маскируются ли
  Authorization/пароли, включён ли в release.
- Конфиденциальность: пароль в логах, токены в `Log`, plain http допустим?

## 2. Порядок работы

1. Этот план. ✅
2. Скачать исходники Audiobookshelf (последний релиз/master):
   `git clone --depth 1 https://github.com/advplyr/audiobookshelf /tmp/opencode/audiobookshelf`
   Зафиксировать версию/коммит. Если клон не получится — архив релиза.
3. Исследование сам, без агентов:
   a. Прочитать весь сетевой слой клиента по списку файлов ниже.
   b. Прочитать соответствующие роуты/контроллеры сервера.
   c. Живые read-only запросы к https://audiobook.grakovne.org (только GET
      + один `/login`): проверить заголовки, ETag, размеры ответов, поля,
      статус/версию. Сохранить фактические наблюдения, не выдумывать.
   d. Сопоставить: таблица «эндпоинт клиента → эндпоинт сервера → статус».
4. Критический анализ: каждая находка — гипотеза, проверка, вердикт
   (подтверждено / опровергнуто / нельзя проверить). Опровергнутые и
   неподтверждённые — в отчёт не попадают (можно упомянуть в «отброшено»
   только если это важно для доверия).
5. Отчёт: `docs/network-review/report.md`, русский, кратко, хорошая форма.
   Основной артефакт — таблица: проблема | способ исправления | риски | затраты.
   Перед этим таблица проходит самопроверку: убрать нейрослоп
   («революционный», «значительно улучшит», вода, тавтологии),
   каждая строка — конкретный файл/эндпоинт, цифры только измеренные.
   В отчёте также: как приложение авторизуется и получает данные
   (краткое описание), версии сервера, что сделано и что не делалось.
6. Никаких изменений кода на этом этапе. Фиксы — отдельным заданием после
   утверждения пользователем.

## 3. Файлы клиента, подлежащие чтению (полностью)

Сеть и DI:
- `common/NetworkModule.kt`, `common/NetworkService.kt`
- `channel/common/OkHttpClient.kt`, `channel/common/ApiClient.kt`,
  `channel/common/OperationResult.kt`, `channel/common/OperationError.kt`,
  `channel/common/UserAgent.kt`, `channel/common/Pkce.kt`
- `channel/audiobookshelf/common/client/AudiobookshelfApiClient.kt`
- `channel/audiobookshelf/AudiobookshelfHostProvider.kt`,
  `channel/audiobookshelf/AudiobookshelfChannelProvider.kt`,
  `channel/audiobookshelf/common/AudiobookshelfChannel.kt`
- `channel/audiobookshelf/common/RouteProbe.kt`,
  `channel/audiobookshelf/common/SchemeResolver.kt`
- `channel/audiobookshelf/common/api/AudioBookShelfApiService.kt`
- `channel/audiobookshelf/common/api/AudioBookshelfRepository.kt`
- `channel/audiobookshelf/common/api/AudiobookshelfAuthService.kt`
- `channel/audiobookshelf/common/api/AudioBookshelfSyncService.kt`,
  `channel/audiobookshelf/common/api/library/AudioBookshelfLibrarySyncService.kt`,
  `channel/audiobookshelf/common/api/podcast/AudioBookshelfPodcastSyncService.kt`
- `channel/audiobookshelf/common/api/{ConditionalCache,ConditionalCacheInterceptor,Cacheable,EncodeLibraryFilter,RequestHeadersProvider,SafeApiCall}.kt`
- `channel/audiobookshelf/common/oauth/*`
- `channel/audiobookshelf/common/converter/*`, `channel/audiobookshelf/library/*`,
  `channel/audiobookshelf/podcast/*` (модели, конвертеры)
- `domain/connection/*`
- Потребители сети: `viewmodel/*`, `ui/screens/library/paging/*`,
  `playback/service/PlaybackSynchronizationService.kt`,
  `playback/service/OfflineSessionSyncService.kt`,
  `content/cache/persistent/*`
- Хранение сессии/кредов: поиск `DataStore`, `EncryptedSharedPreferences`,
  `token` по всему коду.
- Загрузка аудио: `playback/*` (Media3 DataSource), `ui/components/*Fetcher*.kt`,
  `ImageLoaderEntryPoint.kt`.

## 4. Файлы сервера, подлежащие чтению

- `server/index.js`, `server/routers/*.js` (auth, api, index),
  `server/controllers/*.js` (LibraryController, ItemsController, UserController,
  AuthController, SessionController, PodcastController, SearchController и др.)
- `server/utils/*` — ETag/условные запросы, `server/middleware/*` (auth),
  `server/models/*` — только поля, релевантные клиенту.
- `package.json` — версия.

## 5. Критерии «выжило после критического анализа»

- Найдено в коде клиента (файл:строка) И подтверждено кодом сервера
  (файл:строка) либо живым ответом.
- Исправление не ломает совместимость с более старыми серверами без
  проверки (указать, если требует минимальную версию ABS).
- Затраты оценены в часах/рисках, а не «небольшие».
- В таблице нет строки, которая описывает то, что уже работает правильно.

## 6. Журнал выполнения

- 2026-12-20: план создан. Клон сервера — следующий шаг.
- 2026-12-20: клон Audiobookshelf v3.0.0 (`b92e751`), master. Живой сервер
  вначале оказался на 2.39.0; по просьбе пользователя сервер обновлён до 3.0.0,
  весь живой прогон повторён на 3.0.0 (только GET + `/login` + `/auth/refresh`).
  Результаты в `/tmp/opencode/probe-v3.txt` (не в репозитории).
- 2026-12-20: исследование и критический анализ выполнены. Отчёт:
  `docs/network-review/report.md`. Код не менялся.
