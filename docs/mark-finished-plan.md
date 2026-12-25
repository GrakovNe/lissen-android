# Mark as finished (#226)

Ручная отметка «Mark as finished» для книг (`LibraryType.LIBRARY`), только в
`PlayerSettingsComposable`. Состояние — `playingBook.progress.isFinished`,
во время запроса ряд отключается через `isMarkingFinished`.

## Поведение Audiobookshelf

- `PATCH /api/me/progress/{itemId}` с `{isFinished: true}` не меняет
  `currentTime`. С `{isFinished: false}` сервер сбрасывает `currentTime` в 0
  и игнорирует `currentTime` из того же запроса; следующий PATCH только с
  `currentTime` применяется.
- Изменение `currentTime` у законченной книги снимает отметку, если до конца
  далеко; меньше порога (по умолчанию 10 с) сервер ставит отметку сам.
- Session-sync сам метит/снимает finished по позиции, поэтому при пометке
  плеер ставится на паузу, а позиция паркуется в `SyncState`.

## Решения

- Local-first: локальная строка `media_progress` пишется сразу
  (`CachedBookRepository.setFinished`), экспорт на сервер — best-effort.
  Пометка сохраняет позицию; снятие сохраняет текущую позицию плеера.
- Отложенный экспорт: поле `media_progress.pendingFinished` (nullable,
  миграция 26→27). `setFinished` ставит `pendingFinished = finished`,
  успех экспорта очищает его атомарно (`UPDATE ... WHERE pendingFinished = :expected`).
  Ошибка оставляет поле.
- Экспорт `true`: один PATCH `{isFinished: true}`. Экспорт `false`: PATCH
  `{isFinished: false}`, затем PATCH `{currentTime: сохранённая позиция}`,
  если позиция не 0 и до конца не меньше 10 с. Поле очищается только после
  успеха всех нужных запросов.
- Повтор только в `LissenMediaProvider.fetchBook` после успешного ответа
  сервера и только для `LIBRARY`: нет прогресса на сервере — экспортировать;
  сервер новее локальной отметки по `lastUpdate` — очистить поле и принять
  серверное состояние. `mergeLocalItemProgress` сети не ходит;
  `withLatestProgress` и `fetchBookFromServer` повтор не делают.
- `CachedBookRepository.syncProgress` очищает `pendingFinished = true`
  (книгу слушают дальше), `pendingFinished = false` сохраняет. Все записи
  `MediaProgressEntity` (включая `upsertCachedBook`) сохраняют существующее
  `pendingFinished`, кроме `syncProgress` и `setFinished`.
- Позиция при `finished = true` — из более свежего по `lastUpdate`
  источника: строка в БД или `item.progress`. После обычного sync
  `isFinished` в `playingBook.progress` пересчитывается тем же правилом,
  что и в `CachedBookRepository.syncProgress` (позиция ≥ длительность − 1 с).
- `MediaRepository.markFinished` выполняется в скоупе репозитория
  (отмена вызывающего не отменяет операцию), параллельные вызовы
  отклоняются атомарным флагом; парк и прогресс применяются только если
  книга не сменилась.
- `trimProgress` не выбрасывает `progress` у finished-книг.
- Подкасты вне задачи: UI и репозиторий гейтятся по `LIBRARY`.
