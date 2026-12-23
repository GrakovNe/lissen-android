# Handoff: #595 — главы обрываются раньше конца

Ветка: `fix/595-chapter-end-early`, PR #623 (Refs #595).

## Где остановились

Работа по второму раунду ревью частично сделана, но **не запушена** и **не все тесты прогнаны**.
Последний коммит в ветке: `7829f397` (тесты duration-raised timeline и progress clamp).
В рабочем дереве (не закоммичено):

- `LissenMediaSourceFactory.kt` — исправлена формула пола для `period.durationUs` в
  `DurationRaisedTimeline.getPeriod`: `minDurationUs - period.positionInWindowUs`
  (period у обрезанного клипа в абсолютных координатах, `positionInWindowUs = -clipStart`).
  Без этого глава в середине файла зависала/переходила на 4,03 с вместо 5 с.
- `PlaybackExtractorsFactory.kt` — `Mp3Extractor` теперь оборачивается в
  `SeekAccurateMp3Extractor`.
- `SeekAccurateMp3Extractor.kt` (новый) — обёртка вокруг `Mp3Extractor`: строит индекс
  кадров через peek в `sniff()`, после seek корректирует метки времени сэмплов по
  истинному времени кадра. Корень бага: `XingSeeker` интерполирует время по TOC
  (100 якорей на файл), погрешность перемотки на файлах автора до 16 с (измерено
  скриптом `measure_seek_error.py` по присланным MP3).
- `MidFileChapterAcceptanceTest.kt` (новый) — глава 6–11 с в файле, Xing оценивает
  файл в 10,03 с; переход должен быть на 5 с. Без исправления периода — на 4,03 с.
- `SeekAccurateMp3ExtractorTest.kt` (новый, androidTest) — VBR-фикстура (блоки по 10
  кадров 32/256 kbps), seek на кадр 9200: голый экстрактор сообщает оценку TOC
  (240 370 044 мкс), обёртка — истинное время кадра 9220 (240 848 979 мкс).
  Допуск raw-теста ослаблен до 100 мс (ошибка TOC от цели 48 мс, от истины 479 мс) —
  **этот тест после правки не перепрогнан**, как и остальные после последнего коммита.

## Что подтверждено ранее (не перепроверять)

- Файлы автора: Xing и серверные длительности точны (разница с реальными кадрами —
  1 кадр, 26 мс). На билде глава 15 играет до 3203317 мс при 1x и 4x.
- `DurationRaisedMediaSource` поднимает duration timeline до серверной длительности
  сегмента; `toFileEnd` снимает обрезку file-final клипов по серверному концу;
  прогресс клампится к серверной границе.
- Unit: 1787 тестов зелёные на коммите `7829f397`. AndroidTest на том коммите:
  `LissenMediaSourceFactoryTest` 2/2, `ChapterToFileEndAcceptanceTest` 1/1,
  `UnderstatedXingAcceptanceTest` 1/1.

## Что осталось сделать

1. Прогнать после коммита: `testDebugUnitTest`, `lintKotlin`,
   `MidFileChapterAcceptanceTest`, `SeekAccurateMp3ExtractorTest`,
   `UnderstatedXingAcceptanceTest`, `ChapterToFileEndAcceptanceTest`,
   `LissenMediaSourceFactoryTest`.
2. Если `SeekAccurateMp3ExtractorTest` красный — смотреть `correctSampleTime`:
   коррекция считается от `currentInput.getPosition()` в момент `sampleMetadata`.
3. Обновить описание PR: корень — неточная перемотка по TOC, а не заниженный Xing;
   `DurationRaised` и `toFileEnd` — защитные слои, а не главное исправление.
4. Перезапустить CI (падение было инфраструктурным: таймаут скачивания `gradle/actions`).
