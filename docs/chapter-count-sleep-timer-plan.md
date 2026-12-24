# Таймер по числу глав — план реализации

> **Якорь при компакте контекста:** первым читать этот файл, затем `git log --oneline -5` на ветке
> `feature/chapter-count-sleep-timer`. Не опираться на пересказ из контекста — только на этот документ
> и на код в ветке. Статус, решения и DoD ниже; если реализация расходится с планом — сначала обновить план,
> затем код.
>
> **Статус:** реализовано на ветке (фазы 1–5), ручная приёмка пройдена вручную на `emulator-5554`
> (скриншоты: состояния `Disabled` / `-2` / `-1` с иконкой часов, пресет `3` → «After 3 chapters»,
> вкладка таймера считает суммарный остаток). Гейты: 1816 unit-тестов зелёные, Compose 15/15,
> RealPlayer-acceptance: AutoSkip 6/6 (включая N=2), E2E: PlayerGaps (2 новых) + SettingsGaps (1 новый)
> + регрессии `setThenCancelled` / `setAndCancelRoundTrip` зелёные. После ревью исправлены два дефекта
> перевооружения: открытие шита больше не переэмитит значение слайдера (подавление начального
> `snapTo`), а `adjustTimer` сохраняет целевую главу и перевооружает только на оставшиеся главы.
> Низкие находки ревью: stale-bounds `rememberSaveable` — без эмиссии безвреден, пресеты обновляются
> по мере драга через StateFlow; геометрия включает intro промежуточных глав (как в D2); частичный
> бэкап очищает дефолт — pre-existing паттерн; прочие локали — fallback на en (D7).
> **Эмулятор:** `emulator-5554` (проверено `adb devices`). **Тестовый стенд:** https://audiobook.grakovne.org,
> учётные данные — только из задания/приватно, в репозиторий не коммитить.

## 1. Задача (как сформулировал заказчик)

Слайдер таймера в bottom-sheet «Таймер» (скриншот: глава 1 из 18, заголовок «Когда закончится глава»):

1. Слайд вправо — обычный таймер по времени (минуты). Без изменений.
2. Слайд влево — сейчас только «до конца главы». **Сделать выбор нескольких глав подряд.**
3. На левой половине метки — числа: иконка нотки превращается в `1`, далее `2`, `3`, … до количества
   **оставшихся** глав в книге (включая текущую).
4. На правой половине, когда выбрана левая, первая метка вместо цифры показывает **иконку часов**
   (симметрично тому, что сейчас нотка стоит на левой половине при выборе правой).
   Правило: цифры — у выбранной половины, у невыбранной — иконка.
5. Заголовок при выборе метки левой половины:
   - `1` — «В конце главы» / «В конце выпуска» (подкаст). Текущий текст («Когда закончится глава»)
     **поменять**.
   - `2` — «В конце следующей главы» / «В конце следующего выпуска».
   - `≥3` — «После N глав» / «После N выпусков» (с корректным склонением).
6. Кнопки-пресеты под слайдером:
   - справа или в нуле (таймер выключен) — как сейчас: `✕, 10, 15, 30, 60`.
   - в половине по главам — `✕, 2, 3, 5, 7`.
   - Крестик во всех случаях как сейчас.

## 2. Текущее состояние (проверено по коду, не по памяти)

| Элемент | Факт |
|---|---|
| Модель | `domain/TimerOption.kt`: sealed interface; `DurationTimerOption(duration: Int)`, `data object CurrentEpisodeTimerOption`. |
| Слайдер | `ui/components/slider/SleepTimerSlider.kt`: внутренний диапазон `-1..120`. `-1` → `CurrentEpisodeTimerOption` (метка `Icons.Outlined.MusicNote`), `0` → выключено (`Close`), `>0` → минуты. `labeledIndexes = [-1, 0] + (5..120 step 5)`. |
| Рендер слайдера | `CommonSlider` показывает окно `current ± 6` индексов, перетаскивание — непрерывное по значению (`SliderDrag`/`SliderState`), границы зажимаются в диапазон. `SpeedSliderSegment` рисует метку только для индексов из `labeledIndexes`, `formatIndex` возвращает `Int` или `ImageVector`. |
| Пресеты | `ui/screens/player/composable/TimerComposable.kt`: константа `OptionPresets = [null, 10, 15, 30, 60]`. Подсветка через `isSame`. |
| Заголовок | `SleepTimerSlider.toLabelText`: `-1` → `timer_option_after_current_chapter` / `timer_option_after_current_episode` («Когда закончится глава/выпуск»). |
| Демо-вызов | `updateTimer` в `playback/MediaRepository.kt:220` для `CurrentEpisodeTimerOption` считает задержку через `PlaybackGeometry.remainingInChapter(book, position, speed, autoSkip)`; `adjustTimer` (стр. 581) перевооружает при сике/изменении outro. |
| Геометрия | `PlaybackGeometry.remainingInChapter` = `(chapterEndSeconds(chapter, position) − position) / speed`, где `chapterEndSeconds` — начало outro или реальный конец главы. |
| Истечение | `playback/service/PlaybackTimer.kt`: countdown на задержку; `onPositionDiscontinuity(AUTO_TRANSITION, другой index)` → `expire()` сразу (страховка от отставания countdown). Пауза/возобновление countdown — только для chapter-таймера. `isEpisodeTimerRunning` / `isEpisodeTimerExpiring`. |
| Дефолтный таймер | `DefaultTimerSettingsComposable` переиспользует `TimerComposable`; описание через `timer_option_after_current_*`. Сохранение — `PlaybackPreferences` (`TimerOptionDto(type="episode"|"duration", minutes)`), бэкап — `SettingsBackupManager` (та же DTO). |
| Вызовы `TimerComposable` | `NavigationBarComposable:231` (плеер; там уже считается `remainingChapters`, стр. 71, но в шит не передаётся) и `DefaultTimerSettingsComposable:83` (нет книги). |
| Тесты | Unit: `PlaybackTimerTest`, `MediaRepositoryTest` (сценарии episode-таймера), `PlaybackGeometryTest`, `PlaybackPreferences*Test`, `SettingsBackupManagerTest`, `SliderStateTest`. AndroidTest: `SleepTimerSettings*Test`, `RealPlayerTest`/`AutoSkip*AcceptanceTest` (зовут `startTimer(..., CurrentEpisodeTimerOption)`). E2E: `minifiedTest` (UI Automator, чёрный ящик против минифицированного APK), кейсы 4.3 и 5.10 в `docs/minified-e2e-business-cases.md`. |

## 3. Решения (зафиксированы; спорные помечены `⚠`)

### D1. Модель: `ChaptersTimerOption(chapters: Int)`, `CurrentEpisodeTimerOption` удаляется
- `data class ChaptersTimerOption(val chapters: Int) : TimerOption`, инвариант `chapters >= 1` (`require`).
- Семантика числа: **сколько концов глав пройти от текущей позиции**. `1` = конец текущей главы
  (старое поведение), `2` = конец следующей, `N` = конец главы `currentIndex + N − 1`.
  Все исчерпывающие `when` по `TimerOption` мигрируются (PlaybackTimer, MediaRepository,
  Preferences, SettingsBackupManager, UI, тесты, androidTest-хелперы).
- Сериализация: новая DTO `type="chapters"`, новое поле `count: Int?` (не переиспользовать `minutes`).
  Чтение: `type="episode"` → `ChaptersTimerOption(1)` (обратная совместимость со старыми установками).
  Старое приложение при чтении `"chapters"` вернётся в `null` — приемлемо, БД не трогается.

### D2. Задержка для N глав — `PlaybackGeometry.remainingInChapters`
```
remainingInChapters(book, totalPosition, chapters, speed, autoSkip):
  index = chapterIndex(book, totalPosition); chapter = chapters.getOrNull(index) ?: return null
  effective = min(chapters, book.chapters.size - index)          // не больше оставшихся
  base = (chapterEndSeconds(chapters[index], position) - position).coerceAtLeast(0.0)
  extra = sum over i in 1 until effective: chapterEndSeconds(chapters[index+i], 0.0)
  return (base + extra) / speed
```
- `remainingInChapter` либо удаляется (если все вызовы уходят в новую функцию), либо остаётся тонкой
  обёрткой `remainingInChapters(..., chapters = 1, ...)` — решить при реализации, одно из двух.
- Если `chapters > remaining` при вооружении (сик вперёд) — срабатывание в конце книги, не ошибка.
- `adjustTimer` перевооружает `ChaptersTimerOption` из новой позиции (как сейчас для episode);
  `DurationTimerOption`/`null` — без изменений.

### D3. Истечение в `PlaybackTimer` — счётчик границ
- Состояние: `boundariesPassed: Int`, сбрасывается в `startTimer`.
- `onPositionDiscontinuity`: только `AUTO_TRANSITION` и `newIndex != oldIndex` → `boundariesPassed++`;
  `expire()` только когда `boundariesPassed >= option.chapters`. Граница файла внутри главы
  (тот же index) и seek (другой reason) не считаются; seek перевооружает через `MediaRepository`.
- Countdown на суммарную задержку — авторitative fallback: истечение по countdown раньше N-й границы
  тоже срабатывает (как сейчас: countdown может отставать, но и «опережать» по факту — тоже истечение).
- Пауза/возобновление countdown — для всех `ChaptersTimerOption`, как сейчас для episode.
- `isEpisodeTimerRunning` → `isChaptersTimerRunning`; `isEpisodeTimerExpiring` → `isChaptersTimerExpiring`
  (переименовать везде, включая тесты). `expire()`-флаги и порядок «pause → emit TimerExpired → stopTimer»
  не менять. `startTimer` с `delay <= 0` — как сейчас.

### D4. Слайдер: кодирование и границы
- Внутреннее значение `v`: `v < 0` → `ChaptersTimerOption(-v)`; `v == 0` → выключено; `v > 0` → минуты.
- Диапазон: `-(maxChapters)..120`, `maxChapters = remainingChapters.coerceAtLeast(1)` (включительно текущая).
- `maxChapters` — новый параметр `SleepTimerSlider`/`TimerComposable`, вычисляется вызывающим:
  плеер — из `NavigationBarComposable.remainingChapters`; настройки дефолтного таймера — ⚠ D5.
- Чистая часть (карта `option ↔ v`, границы, `labeledIndexes`, правила иконок) выносится в
  `internal object SleepTimerSliderMapping` без `Context`/`Compose` — для unit-тестов. Текст заголовка
  остаётся через ресурсы.

### D5. ⚠ Дефолтный таймер в настройках (нет книги) — `MAX_DEFAULT_TIMER_CHAPTERS = 10`
- В `DefaultTimerSettingsComposable` книги нет, «оставшиеся главы» неизвестны. Рекомендация: слайдер
  принимает главы `1..10` (константа в `TimerComposable`/навигации), дефолтный таймер при активации
  считается из текущей книги через D2 (с clamp к реальным остающимся). Если сохранённое значение `> 10`,
  слайдер показывает зажатое, но значение не перезаписывается, пока пользователь не дотянет слайдер.
- Альтернатива (отклонить, если пользователь не скажет иное): в настройках оставить только `1`.
  ⚠ Решение принимается по умолчанию; при ручной приёмке проверить, что 10 достаточно / не мешает.

### D6. Метки и иконки слайдера (правило «цифры — выбранная половина»)
Пусть `chapterSelected = current < 0` (по округлённому значению; ноль — не левая половина).

| Условие | Метки левой половины (`v<0`) | Метки правой (`v>0`) |
|---|---|---|
| `chapterSelected` | только **каждую пятую**: `-5 → "5"`, `-10 → "10"` … (как справа) | step 5 цифрами, **кроме первой метки `1` → иконка часов** (`Icons.Outlined.Timer`, уже используется в навигации; не плодить зависимости) |
| не `chapterSelected`, `current > 0` | только `-1 → иконка нотки` (`MusicNote`); остальные `v<0` без меток | step 5 цифрами, как сейчас |
| `current == 0` (правка после ревью) | `-1 → иконка нотки` | step 5 цифрами, **кроме первой метки `1` → иконка часов** (обе иконки одновременно) |

- `labeledIndexes` динамический: `chapterSelected` → кратные `5` из `(-maxChapters..-1)` + `0, 1`
  + `(5..120 step 5)`; при нуле `[-1, 0, 1] + (5..120 step 5)`; иначе `[-1, 0] + (5..120 step 5)`.
  Ноль (`Close`) — всегда.
- `formatIndex` по D4/D6: `v<0 && chapterSelected` → `-v` (Int); `v==1 && (chapterSelected || atZero)`
  → иконка часов; `v==-1 && !chapterSelected` → нотка; `v==0` → `Close`; иначе `v`.
- Изменение `chapterSelected` при перетаскивании через 0 — переключение иконок/цифр без анимаций
  состояния; `CommonSlider`/`SpeedSliderSegment` не меняются (только параметры от `SleepTimerSlider`).
- Сохранение `rememberSaveable` в `SliderState` — без изменений; при смене `maxChapters`
  `LaunchedEffect(internalValue)` уже анимирует к новому значению.

### D7. Заголовки (строки, en + ru)
- `1`: en `At the end of the chapter` / `At the end of the episode`; ru `В конце главы` / `В конце выпуска`.
  (Ключи `timer_option_after_current_chapter/episode` переиспользовать, текст заменить.)
- `2`: новые ключи `timer_option_after_next_chapter/episode`: en `At the end of the next chapter/episode`;
  ru `В конце следующей главы` / `В конце следующего выпуска`.
- `≥3`: новые plurals `timer_option_after_chapters` / `timer_option_after_episodes`:
  en `%d chapter(s)` / `%d episode(s)`; ru `%d глава / %d главы / %d глав` и `%d выпуск / %d выпуска / %d выпусков`
  (one/few/many/other как в `timer_option_after_time`).
- Описание дефолтного таймера в настройках использует тот же форматтер (вынести общий
  `TimerOption`-формат в одну точку, а не дублировать `when` в двух экранах).

### D8. Пресеты под слайдером
- `currentOption is ChaptersTimerOption` → пресеты `[null, ChaptersTimerOption(2), (3), (5), (7)]`;
  иначе `[null, 10, 15, 30, 60]` (минуты). Крестик — всегда первый, иконка `Close`, как сейчас.
- Пресет главы с `count > maxChapters` — **запрещён** (`enabled = false`, подпись остаётся);
  молчаливого clamp'а выбранного значения нет. Подсветка — `isSame` по типу и числу/минутам.
- `onOptionSelected` вызывается сразу (живой режим), как сейчас; смена половины меняет набор пресетов
  синхронно со слайдером.

### D9. Прочее без изменений
`SleepTimerFadeService` (работает по событиям `TimerTick/Expired/Cancelled`), `DefaultTimerActivator`,
`PlaybackService.setTimer`, подпись навигационной вкладки таймера (считает остаток из `TimerTick`),
`CommonSlider`/`SliderState`/`SliderDrag`, диапазон минут `1..120`, шаг меток `5`.
`SleepTimerFadeService`/`PlaybackEventBus` — не трогать.

## 4. Граничные случаи (обязательны к покрытию тестами)

1. `maxChapters = 1` (последняя глава): левая половина — только `1`, пресеты глав все запрещены
   (кроме `✕`), заголовок — D7 для `1`.
2. `N > remaining` при вооружении/сике вперёд — clamp в D2, истечение в конце книги.
3. Сик назад во время главы-таймера — перевооружение с большей задержкой (D2/D3).
4. Пауза в середине: countdown встаёт, границы не «съедаются»; resume продолжает.
5. `AUTO_TRANSITION` в пределах главы (новый файл, тот же index) — не граница.
6. `countdown` истекает раньше N-й границы (лаг плеера) — истечение по countdown.
7. Перетаскивание через `0` в обе стороны — пресеты и иконки переключаются, `✕` не «липает».
8. Сохранённый `ChaptersTimerOption(3)` при открытии шита на книге с `remaining = 2` —
   слайдер зажат на `-2`, заголовок — для `2` (через `internalValue`), значение в ViewModel не трогается
   до касания пользователя.
9. Легаси-JSON `{"type":"episode"}` в SharedPreferences и в бэкапе — читается как `1`.
10. Подкаст: все тексты — «выпуск/выпуска/выпусков», геометрия и счётчик границ те же.

## 5. Фазы реализации

1. **Домен + геометрия** (D1, D2): `TimerOption`, `PlaybackGeometry`. Unit-тесты сначала (red → green).
2. **PlaybackTimer** (D3): счётчик границ, переименования. Unit-тесты на fake countdown.
3. **Хранилище/бэкап/репозиторий** (D1, D2): DTO, `PlaybackPreferences`, `SettingsBackupManager`,
   `MediaRepository.updateTimer/adjustTimer`. Миграция `MediaRepositoryTest`.
4. **UI** (D4–D8): `SleepTimerSliderMapping`, `SleepTimerSlider`, `TimerComposable`,
   `NavigationBarComposable` (передача `remainingChapters`), `DefaultTimerSettingsComposable`,
   строки en+ru. Compose-тесты (androidTest).
5. **E2E** (`minifiedTest`): сценарии п. 6.3.
6. **Ручная приёмка** на `emulator-5554` по чек-листу п. 7, скриншоты/записи — в PR.
7. **Итеративное ревью**: агент-ревьюер по диффу (правила AGENTS.md: гонки/частичные отказы,
   self-review ≠ гарантия), правки, повторный прогон всех гейтов. PR до зелёного CI
   (`app_build` + `instrumented_tests` на self-hosted runner).

## 6. Тест-матрица

### 6.1 Unit (`./gradlew :app:testDebugUnitTest`)
- `SleepTimerSliderMappingTest` (новый): карта `option ↔ v` (включая clamp при `maxChapters`),
  `labeledIndexes` в обоих режимах, правила иконок/цифр D6, границы диапазона.
- `PlaybackGeometryTest`: `remainingInChapters` — `1` (эквивалент старого), `2`, `N` с outro,
  `N > remaining` (clamp), скорость, пустой список глав, позиция в outro.
- `PlaybackTimerTest`: истечение на 1-й границе при `N=1`; **не** истекает на 1-й, истекает на 2-й
  при `N=2`; `N=3` — две промежуточные границы без истечения; файл внутри главы не считается;
  seek-discontinuity не считается и не сбрасывает счётчик; countdown-истечение раньше границы;
  пауза/возобновление для `N>1`; `isChaptersTimerExpiring` для `N>1`.
- `MediaRepositoryTest`: задержка для `N=2` (остаток + полная глава), `N > remaining`, сик перевооружает
  `ChaptersTimerOption`, `refreshTimer` после смены outro.
- `PlaybackPreferences`/`SettingsBackupManager` тесты: запись `{"type":"chapters","count":3}`, чтение
  легаси `{"type":"episode"}` → `1`, round-trip, неизвестный тип → `null`.

### 6.2 Интеграционные / androidTest (`:app:assembleDebugAndroidTest`, затем на эмуляторе)
- Compose `TimerComposableTest` (новый): при `ChaptersTimerOption(2)` — пресеты `2,3,5,7` + `✕`;
  при `DurationTimerOption(15)` — `10,15,30,60`; при `null` — пресеты минут; `count > maxChapters`
  запрещён; заголовок для `1/2/3` (en-тексты; ru проверяется вручную).
- `SleepTimerSettingsScreenTest`: описание дефолтного таймера для `ChaptersTimerOption(1/2/3)`.
- `RealPlayer`-тест (если фикстура имеет короткие главы — проверить при реализации): `N=2` не ставит
  паузу на первой границе, ставит на второй. Если фикстура неподходящая — зафиксировать в PR,
  покрытие остаётся на `PlaybackTimerTest` + ручная приёмка, не выдумывать фикстуру ради теста.

### 6.3 E2E (`minifiedTest`, UI Automator, стенд §0)
- **4.3 (расширить)**: открыть плеер → «Таймер» → перетащить влево в половину глав → заголовок
  «В конце главы» (en: `At the end of the chapter`); тап пресета `3` → заголовок `After 3 chapters`
  (en) и пресет подсвечен; тап `✕` → таймер выключен.
- **Новый кейс**: пресеты глав `2,3,5,7` появляются только в левой половине; в правой — `10,15,30,60`.
  Перетаскивание — свайпом по координатам области слайдера (уточнить селектор/геометрию при реализации;
  если свайп нестабилен — тест фиксирует переход по заголовку, а не по пикселям меток).
- **5.10 (расширить)**: дефолтный таймер → выбрать главу (`1`) → описание на строке; вернуть Disabled.

## 7. Ручная приёмка (эмулятор, стенд, книга с ≥ 7 глав, напр. «Долгая прогулка», 18 глав)

- [ ] Слайд влево: метки `1, 2, 3, …`, дальше — до оставшихся глав; первая правая метка — иконка часов.
- [ ] Заголовки: `1` → «В конце главы»; `2` → «В конце следующей главы»; `3` → «После 3 глав»
      (ru); подкаст — аналогично с «выпуск*».
- [ ] Пресеты слева: `✕, 2, 3, 5, 7`; справа/в нуле: `✕, 10, 15, 30, 60`; крестик всегда.
- [ ] Выбор `2` и переход на следующую главу — **нет** паузы; на следующей — пауза в конце.
- [ ] Выбор `3` — пауза только после третьей главы; остаток в навигации отсчитывает суммарную задержку.
- [ ] Сик вперёд/назад во время главы-таймера — перевооружение, срабатывание по новой позиции.
- [ ] Пауза/продолжение — таймер встаёт и возобновляется.
- [ ] На последней главе: левая половина — только `1`, пресеты глав запрещены.
- [ ] Дефолтный таймер: выбор главы сохраняется и применяется при начале воспроизведения.

## 8. Гейты и DoD

```
./gradlew formatKotlin lintKotlin :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin
./gradlew :app:assembleDebug :minifiedTest:assembleMinified   # как в CI
# instrumented: ./scripts/ci-instrumented-parallel.sh (или через PR CI, self-hosted)
```
DoD: все пункты §5; тесты §6.1–6.3 написаны и зелёные локально (числа в PR: passed/failed/skipped);
ручная приёмка §7 пройдена; ревью-агент не оставил замечаний выше `low` (или они разобраны);
PR открыт, CI зелёный; план обновлён при расхождении с реальностью. Откат — один коммит/ветка,
миграций БД нет, легаси-чтение `episode` сохраняется.

## 9. Риски

- `CommonSlider` окно ±6: при `maxChapters > 6` метки далеко слева не видны, пока не протащишь —
  это свойство текущего UX, не регрессия. Проверить, что протаскивание влево непрерывно до границы.
- Смена `labeledIndexes` при драге — перерисовка сегментов; следить за дёрганьем меток (визуально).
- `rememberSaveable` сохраняет bounds из прошлого `maxChapters` — `LaunchedEffect(internalValue)`
  должен зажать; покрыть тестом/ручно (случай 8 в §4).
- Иконка часов: `Icons.Outlined.Timer` — проверить, что доступна в текущем каталоге material-icons
  (используется в `NavigationBarComposable:10`).
