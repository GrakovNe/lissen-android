# Переход от миниплеера к экрану плеера: вытягивание вверх

Статус: реализовано на ветке `feat/miniplayer-to-player-transition`. Основано на `origin/main` (47933292).

![Переход от миниплеера к плееру](miniplayer-to-player-transition.gif)

## Что сейчас

- Миниплеер — `MiniPlayerComposable` в `bottomBar` `LibraryScreen` (`Surface(shadowElevation = 4.dp)`).
  `SwipeToDismissBox` (горизонтальный свайп = закрыть, `fadeOut(300)`), тап по строке —
  `navController.showPlayer(...)`. Обложка 48 dp, скругление 4 dp, заголовок `bodyMedium`
  SemiBold слева, подзаголовок — текущая глава/эпизод (или автор), кнопка Play/Pause
  34 dp с кольцом прогресса (`LIBRARY` only).
- Плеер — отдельный NavHost-маршрут `PlayerScreen`: `Scaffold` + `TopAppBar` + `bottomBar`
  (`NavigationBarComposable`, 64 dp). Внутри: `TrackDetailsComposable` (обложка
  `heightIn(max = 33% высоты экрана)`, aspect 1, скругление 8 dp, заголовок
  `headlineSmall`, `subtitle`, «Глава X из Y»), `TrackControlComposable` (слайдер + 5 кнопок,
  Play 72 dp), `PlayingQueueComposable`. При сворачивании очереди обложка+управление
  схлопываются `expandVertically/shrinkVertically(tween(400))`.
- Навигация: `AppNavHost` — глобальный `slideInHorizontally({ it }) + fadeIn` /
  `slideOutHorizontally({ -it }) + fadeOut` на всех маршрутах, `tween()` = 300 мс.
  Никаких shared-element переходов в проекте нет.
- Анимационный язык проекта: в основном `tween()` (300 мс), `tween(400)` для очереди,
  `fadeIn/fadeOut(150)` в `AnimatedContent`, единственная пружина —
  `spring(MediumLow)` в `GroupRevealState` (прогресс хранится в одном `Animatable`,
  `reveal()` — кастомный `layout` + `graphicsLayer { alpha }`).
- `PlayerViewModel.book` / `isPlaybackReady` — это `StateFlow` из `MediaRepository`
  (не локальное состояние экрана). Миниплеер показывается только когда книга уже играет,
  поэтому плееру в библиотеке не нужен `openBook` — он показывается сразу, без подготовки.

## Почему не sharedElement и не ModalBottomSheet

- `SharedTransitionLayout` + `sharedElement` между маршрутами: палец не ведёт анимацию
  (переход начинается только после навигации, плеер до этого не рендерится), текст
  не мёрфится по шрифту — только границы, а горизонтальный slide NavHost и predictive
  pop конфликтуют с вертикальным жестом. Помогает только обложке.
- `ModalBottomSheet` (`LissenModalBottomSheet`): состояние бинарное Hidden/Expanded,
  прогресс драга наружу не отдаётся, поэтому обложку нельзя интерполировать от 48 dp —
  шит появится целиком, а контент прыгнет. Это ровно тот «поп», которого нет сейчас
  между двумя экранами, но который нужен убрать.

## Предлагаемая архитектура

Плеер как полноэкранный draggable-sheet **внутри `LibraryScreen`**, где уже живут
миниплеер и `PlayerViewModel`. Один источник правды — `progress: Float` 0..1 в одном
`Animatable` (паттерн `GroupRevealState`), один экземпляр обложки, один
`PlayerViewModel`. NavHost-маршрут `PlayerScreen` остаётся для карточек книг,
deep link'ов, `startInstantly`, `CONTINUE_PLAYBACK` — меняется только источник
открытия из миниплеера на телефоне (`isWideLayout()` — старый путь).

Структура:

- `MiniPlayerExpansionState.kt` — чистая логика: `snapTarget(progress, velocity)`,
  кривые альфа/размеров. Юнит-тесты в стиле `MiniPlayerComposableTest`
  (только чистые функции, без Compose).
- `PlayerSheetComposable.kt` — хост: scrim + колонка, геометрия от `progress`.
  Переиспользует как есть `TrackDetailsComposable`/`TrackControlComposable`/
  `PlayingQueueComposable`/`NavigationBarComposable` (копия контента не нужна;
  `PlayerArtworkAndControls` вынести из `PlayerScreen` в общий файл, если понадобится).
- `MiniPlayerComposable` становится свёрнутым состоянием хоста (progress = 0),
  а не отдельным виджетом в `bottomBar`.

## Морф по элементам

| Элемент | Миниплеер | Плеер | Как трансформируется |
|---|---|---|---|
| Обложка | 48 dp, radius 4 dp, слева | 33% высоты экрана, radius 8 dp, по центру | Одна `AsyncShimmeringImage`, размер и `RoundedCornerShape` — lerp от progress; позиция — кастомный `layout` (прецедент `reveal()`): x от `20 dp` к центру. Скругление lerp 4→8 dp |
| Заголовок | `bodyMedium` (16 sp), слева, maxLines 2 | `headlineSmall` (24 sp), по центру | Один `Text`, `fontSize` lerp 16→24 sp, выравнивание Start→Center на progress 0.45, отступы lerp |
| Подзаголовок | глава/эпизод или автор (`provideMiniPlayerSubtitle`) | `book.subtitle` + «Глава X из Y» (`provideChapterNumberTitle`) | Crossfade: мини гаснет на 0..0.35, плеер загорается на 0.35..1.0. Текст не мёрфится — семантика разная |
| Кнопка Play | 34 dp + кольцо прогресса | `TrackControl` (слайдер + 5 кнопок) | Мини-кнопка scale/alpha 1→0 на 0..0.35; `TrackControlComposable` alpha 0→1 и `offsetY` 12→0 dp на 0.35..0.75. Интерактивность только при progress ≥ 0.9 (прозрачный блокер поверх, иначе слайдер ловит драг) |
| Очередь | нет | `PlayingQueueComposable` | Высота как `reveal()`: клип по `((p − 0.55) / 0.45)`-кривой, alpha та же. Композиция только при p > 0.55 |
| `TopAppBar` / `NavigationBar` | нет | как в `PlayerScreen` | Появляются на 0.7..1.0 (alpha + лёгкий slide), кнопки кликабельны только в раскрытом состоянии (p == 1) |
| Скри́м | нет | нет | `colorScheme.scrim`-подложка alpha 0.4·p, блокирует ввод в библиотеку при любом p > 0 |

Общий запрос обложки — `.size(Size.ORIGINAL)` как в `BookCover` (миниплеер сейчас
без size). Один декод на весь морф; кэш Coil делает это дёшевым. Если окажется
тяжело на слабых устройствах — откат на отдельную мини-копию с crossfade только
обложки (последний резерв, не основной путь).

## Жесты и состояния

- **Драг вверх** из зоны обложки+заголовка (не из кнопки Play): `Animatable`
  ставится напрямую от `dragOffset / (высота экрана − высота миниплеера)`,
  прогресс следует за пальцем. Первый ход отличает вертикаль от горизонтали:
  горизонталь уходит в существующий `SwipeToDismissBox` (закрытие не меняется).
- **Отпускание**: `spring(stiffness = MediumLow, visibilityThreshold = 0.001f)`
  — та же пружина, что у `GroupRevealState`. Snap: p ≥ 0.5 или velocity вверх
  выше `scaledMinimumFlingVelocity` → раскрыть, иначе свернуть. Текущая скорость
  пальца передаётся в `animateTo(initialVelocity = ...)`, перехват драга во время
  анимации отменяет её (урок из `GroupRevealState.expand`: не держать mutator).
- **Тап** (без драга сверх slop) — как сейчас «открыть», но анимированно:
  `animateTo(1f)` той же пружиной. Кнопка Play — без изменений.
- **Свернуть**: драг вниз из шапки (обложка/заголовок + ручка 24 dp сверху),
  тап по скри́му, системная Back (перехватывается в `LibraryScreen` до
  `moveTaskToBack`), кнопка назад в шапке плеера.
- Сворачивание при p < 1 возвращает миниплеер в исходную геометрию без
  пересоздания — `SwipeToDismissBox` и кольцо прогресса на месте.

## Риски и ограничения

- **Два хоста плеера** (sheet + NavHost). Смягчение: sheet не копирует контент,
  а собирает те же composable'ы; `openBook` в sheet не вызывается (см. выше).
  Дивергенция возможна только в шапке/фокусе — держать их в одном файле
  `PlayerArtworkAndControls`.
- **Ширина**: на `isWideLayout()` sheet не используется (там двухпанельный
  `PlayerScreen`); миниплеер там, как и сейчас, навигирует.
- **Производительность**: не анимировать тени/градиенты, только размер, alpha,
  offset и скругление. Очередь и навигацию компоновать по порогам progress.
- **Доступность**: раскрытый sheet — диалог (`semantics { role = Dialog }`),
  фокус уходит на кнопку «назад», `testTag("miniPlayer")` сохраняется,
  добавляются `playerSheet` / `playerSheetCover`. Снижение движения в Android
  в проекте не отслеживается — отдельный follow-up, не блокирует MVP.

## Этапы

1. `MiniPlayerExpansionState` + тесты snap/кривых (без UI).
2. Хост sheet с морфом только обложки+заголовка+подзаголовка; тап раскрывает.
3. `TrackControl` (с блокером до p ≥ 0.9), очередь по порогам, шапка и
   `NavigationBar`; драг вверх/вниз + fling-snap.
4. Back/скри́м/фокус, `testTag`'и, проверка на телефоне и в `isWideLayout`.

Критерий готовности: драг вверх ведёт обложку из 48 dp в 33% высоты без
перерисовки/прыжка, заголовок вырастает из того же текста, а при p == 1
виден ровно тот же плеер, что по маршруту `PlayerScreen`.
